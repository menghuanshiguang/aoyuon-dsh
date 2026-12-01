package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.ConnectionWire.requestArgs
import io.aoyuon.dsh.protocol.SessionFollowContract
import io.aoyuon.dsh.protocol.SessionPromptContract
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** What one prompt produced: the text the engine streamed back for it. */
data class ConversationReply(
    val sessionId: String,
    val turn: Int,
    val text: String,
    val deltas: Int,
)

/**
 * One prompt round trip on an existing session, for the conversation page.
 *
 * It is deliberately *not* [LiveConversation]: that one is the M1 fixture path — it creates its own
 * session, sends a fixed prompt that calls the read tool, and refuses to finish unless it saw the
 * fixture marker and the model's own name (`Incomplete live model/tool evidence`). A person typing
 * "你好" satisfies none of that, and a page that throws on every ordinary reply would be worse than
 * no page at all.
 *
 * What both paths share is the event vocabulary, which this class maps into the same [DisplayEntry]
 * rows, so the UI renders a turn the same way whichever door it came in by.
 */
internal class PromptTurn(
    private val transport: LocalSessionTransport,
    private val observer: LiveConversationObserver,
    private val sessionId: String,
    private val prompt: String,
) {

    fun run(): ConversationReply {
        val requestId = UUID.randomUUID().toString()
        val receipt = transport.call(
            SessionPromptContract.descriptor,
            requestArgs(
                Json.encodeToJsonElement(
                    SessionPromptContract.RequestValue.Serializer,
                    SessionPromptContract.RequestValue(
                        content = listOf(
                            SessionPromptContract.RequestValueContentItem.AsText(
                                SessionPromptContract.RequestValueContentItemAsTextValue(
                                    text = prompt,
                                    type = "text",
                                ),
                            ),
                        ),
                        mode = SessionPromptContract.RequestValueMode.QUEUE,
                        requestId = requestId,
                        sessionId = sessionId,
                    ),
                ),
            ),
        )
        if (!receipt.accepted) throw IOException("session/prompt was not accepted")
        observer.onStage(sessionId, "session/prompt accepted")
        observer.onEntry(DisplayEntry.User("user:$requestId", System.currentTimeMillis(), prompt))

        val follow = SessionFollowContract.RequestValue(
            address = SessionFollowContract.RequestValueAddress.AsSession(
                SessionFollowContract.RequestValueAddressAsSessionValue(kind = "session", sessionId = sessionId),
            ),
            assistantStream = true,
        )
        val stream = transport.follow(
            SessionFollowContract.descriptor,
            requestArgs(Json.encodeToJsonElement(SessionFollowContract.RequestValue.Serializer, follow)),
        )
        val reply: ConversationReply
        try {
            reply = collect(stream)
        } finally {
            transport.cancel(stream)
        }
        return reply
    }

    private fun collect(stream: String): ConversationReply {
        val text = StringBuilder()
        var deltas = 0
        var turn = 0
        var attempt: String? = null
        var lastSeq = -1
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(TURN_SECONDS)
        while (true) {
            val (_, item) = transport.next(stream, until)
            when (item.string("type")) {
                "event" -> {
                    val event = item.obj("event") ?: continue
                    val seq = event.int("seq") ?: continue
                    if (seq <= lastSeq) continue
                    lastSeq = seq
                    val data = event.obj("data") ?: continue
                    when (event.string("type")) {
                        "turn/start" -> {
                            turn = data.int("turn") ?: turn
                            observer.onEntry(
                                DisplayEntry.Status("turn:$seq", System.currentTimeMillis(), "turn started"),
                            )
                        }
                        "assistant/message" -> {
                            val committed = data.obj("message")?.let(::textOf).orEmpty()
                            if (committed.isNotEmpty()) {
                                val id = attempt ?: "message:$seq"
                                observer.onEntry(
                                    DisplayEntry.AssistantText(
                                        id, System.currentTimeMillis(), committed, live = false,
                                    ),
                                )
                                text.setLength(0)
                                text.append(committed)
                            }
                        }
                        "turn/end" -> {
                            val reason = data.obj("reason")
                            if (reason?.string("kind") != "completed") {
                                val code = reason?.obj("error")?.string("code")
                                throw IOException(
                                    if (code == null) "Turn did not complete" else "Turn failed: $code",
                                )
                            }
                            observer.onEntry(
                                DisplayEntry.Status("turn:end:$seq", System.currentTimeMillis(), "turn completed"),
                            )
                            return ConversationReply(sessionId, turn, text.toString(), deltas)
                        }
                    }
                }
                "assistant-stream" -> {
                    val frame = item.obj("frame") ?: continue
                    val id = frame.string("attemptId") ?: continue
                    when (frame.string("type")) {
                        "start" -> {
                            attempt = id
                            text.setLength(0)
                        }
                        "chunk" -> {
                            val chunk = frame.obj("chunk") ?: continue
                            if (chunk.string("type") != "text-delta") continue
                            val piece = chunk.string("text")?.takeIf(String::isNotEmpty) ?: continue
                            deltas += 1
                            text.append(piece)
                            observer.onEntry(
                                DisplayEntry.AssistantText(id, System.currentTimeMillis(), text.toString(), live = true),
                            )
                            observer.onText(
                                LiveTextDelta(sessionId, turn, id, frame.int("index") ?: deltas, piece),
                            )
                        }
                    }
                }
            }
        }
    }

    private companion object {
        /** One person's message may sit in a queue behind a tool call; 120 s is the M1 budget too. */
        const val TURN_SECONDS = 120L
    }
}

/** Flatten one assistant message into display text, ignoring non-text blocks. */
private fun textOf(message: JsonObject): String {
    val content = message["content"] as? JsonArray ?: return ""
    return content.joinToString("") { block ->
        val value = block as? JsonObject ?: return@joinToString ""
        if (value.string("type") == "text") value.string("text").orEmpty() else ""
    }
}

private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
