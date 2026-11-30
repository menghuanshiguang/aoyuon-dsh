package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.ConnectionWire.requestArgs
import io.aoyuon.dsh.protocol.SessionCreateContract
import io.aoyuon.dsh.protocol.SessionFollowContract
import io.aoyuon.dsh.protocol.SessionPromptContract
import io.aoyuon.dsh.protocol.SessionSelectModelContract
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

interface LiveConversationObserver {
    fun onStage(sessionId: String, operation: String)
    fun onFrame(sessionId: String, receivedNanos: Long, wire: String)
    fun onText(delta: LiveTextDelta)
}

data class LiveTextDelta(
    val sessionId: String,
    val turn: Int,
    val attemptId: String,
    val index: Int,
    val text: String,
)

data class LiveConversationResult(val sessionId: String, val turn: Int, val textDeltas: Int)

internal class LiveConversation(
    private val transport: LocalSessionTransport,
    private val observer: LiveConversationObserver,
) {
    fun run(): LiveConversationResult {
        val created = transport.call(SessionCreateContract.descriptor, requestArgs(Json.encodeToJsonElement(
            SessionCreateContract.RequestValue.Serializer,
            SessionCreateContract.RequestValue(agentPreset = "aoyuon-m1-read"),
        )))
        val id = created.sessionId
        observer.onStage(id, "session/create")

        val selection = transport.call(SessionSelectModelContract.descriptor, requestArgs(Json.encodeToJsonElement(
            SessionSelectModelContract.RequestValue.Serializer,
            SessionSelectModelContract.RequestValue(
                provider = PROVIDER, model = MODEL, reasoningEffort = "off", sessionId = id,
            ),
        ))).selected
        if (selection.provider != PROVIDER || selection.model != MODEL) throw IOException("Unexpected model selection")
        observer.onStage(id, "session/selectModel")

        val receipt = transport.call(SessionPromptContract.descriptor, requestArgs(Json.encodeToJsonElement(
            SessionPromptContract.RequestValue.Serializer,
            SessionPromptContract.RequestValue(
                content = listOf(SessionPromptContract.RequestValueContentItem.AsText(
                    SessionPromptContract.RequestValueContentItemAsTextValue(text = PROMPT, type = "text"),
                )),
                mode = SessionPromptContract.RequestValueMode.QUEUE,
                requestId = UUID.randomUUID().toString(),
                sessionId = id,
            ),
        )))
        if (!receipt.accepted) throw IOException("Prompt was not accepted")
        observer.onStage(id, "session/prompt accepted")

        val follow = SessionFollowContract.RequestValue(
            address = SessionFollowContract.RequestValueAddress.AsSession(
                SessionFollowContract.RequestValueAddressAsSessionValue(kind = "session", sessionId = id),
            ),
            assistantStream = true,
        )
        val stream = transport.follow(SessionFollowContract.descriptor, requestArgs(Json.encodeToJsonElement(
            SessionFollowContract.RequestValue.Serializer, follow,
        )))
        try {
            val (openingPacket, snapshot) = transport.next(stream, deadline(10))
            if (snapshot.string("type") != "snapshot" || snapshot.obj("header")?.string("id") != id) {
                throw IOException("Missing opening snapshot for the created session")
            }
            observer.onStage(id, "session/follow snapshot")
            val evidence = TurnEvidence(id, observer)
            evidence.openSnapshot(openingPacket, snapshot)
            val until = deadline(120)
            while (true) {
                val (packet, item) = transport.next(stream, until)
                evidence.accept(packet, item)?.let { return it }
            }
        } finally {
            transport.cancel(stream)
        }
    }

    private fun deadline(seconds: Long) = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)

    companion object {
        const val PROVIDER = "deepseek-official"
        const val MODEL = "deepseek-flash"
        const val FILE = "aoyuon-m1-fixture.txt"
        private const val PROMPT = "First output one short visible sentence explaining that you will read a test file. " +
            "Then call the read tool once with file_path '$FILE'; do not use a shell or edit any files. " +
            "After the tool returns, quote the exact line from the file and explain in two sentences what you verified."
    }
}

internal class TurnEvidence(private val session: String, private val observer: LiveConversationObserver) {
    private var turn: Int? = null
    private val attempts = mutableSetOf<String>()
    private val readCalls = mutableSetOf<String>()
    private var lastSeq = -1
    private var textDeltas = 0
    private var readWorked = false
    private var actualModel = false

    /** Account for the gap between prompt admission and the first follow response, without replaying text as live. */
    fun openSnapshot(packet: MuxPacket, snapshot: JsonObject) {
        var recorded = false
        fun recordOpening() {
            if (!recorded) record(packet)
            recorded = true
        }
        val records = snapshot["records"] as? JsonArray ?: throw IOException("Missing Session snapshot records")
        for (entry in records) {
            val event = (entry as? JsonObject)?.obj("event") ?: throw IOException("Invalid Session snapshot record")
            when (event.string("type")) {
                "turn/start", "assistant/message", "tool/call", "tool/result", "turn/end" -> recordOpening()
            }
            if (event.string("type") == "turn/end") throw IOException("Turn already ended before live follow")
            event(packet, event, originLive = false)
        }
        snapshot.obj("assistantStream")?.obj("activeAttempt")?.let { attempt ->
            val id = attempt.string("attemptId")
            if (id != null && attempt.int("turn") == turn) {
                attempts += id
                recordOpening()
            }
        }
    }

    fun accept(packet: MuxPacket, item: JsonObject): LiveConversationResult? {
        when (item.string("type")) {
            "event" -> return event(packet, item.obj("event") ?: throw IOException("Missing Session event"))
            "assistant-stream" -> assistant(packet, item.obj("frame") ?: throw IOException("Missing live assistant frame"))
        }
        return null
    }

    private fun event(packet: MuxPacket, event: JsonObject, originLive: Boolean = true): LiveConversationResult? {
        fun recordEvent() { if (originLive) record(packet) }
        val seq = event.int("seq") ?: throw IOException("Session event has no sequence")
        if (seq <= lastSeq) throw IOException("Session event sequence went backwards")
        lastSeq = seq
        val type = event.string("type")
        val data = event.obj("data") ?: return null
        if (type == "turn/start") {
            if (turn != null) throw IOException("Unexpected second turn")
            turn = data.int("turn") ?: throw IOException("Missing turn number")
            recordEvent()
            return null
        }
        val active = turn ?: return null
        if (active != data.int("turn")) return null
        when (type) {
            "assistant/message" -> {
                val src = data.obj("message")?.obj("source")
                actualModel = actualModel || (src != null && src.string("provider") == LiveConversation.PROVIDER &&
                    src.string("model") == LiveConversation.MODEL)
                recordEvent()
            }
            "tool/call" -> {
                if (data.string("name") == "read") {
                    val args = data.string("arguments")?.let { Json.parseToJsonElement(it) as? JsonObject }
                    if (args?.string("file_path") == LiveConversation.FILE) {
                        data.string("callId")?.let(readCalls::add)
                    }
                }
                recordEvent()
            }
            "tool/result" -> {
                val message = data.obj("message")
                val callId = message?.string("toolCallId")
                if (message != null && callId != null && callId in readCalls && message["isError"] != JsonPrimitive(true)) {
                    val contents = message["content"] as? JsonArray
                    readWorked = readWorked || contents.orEmpty().any { block ->
                        (block as? JsonObject)?.string("text")?.contains(FIXTURE_MARKER) == true
                    }
                }
                recordEvent()
            }
            "turn/end" -> {
                recordEvent()
                val reason = data.obj("reason")
                if (reason?.string("kind") != "completed") {
                    val code = reason?.obj("error")?.string("code")
                        ?.takeIf { Regex("[A-Za-z0-9_/-]{1,80}").matches(it) }
                    throw IOException(if (code == null) "Turn did not complete" else "Turn failed: $code")
                }
                if (!actualModel || !readWorked || textDeltas < 2) throw IOException("Incomplete live model/tool evidence")
                return LiveConversationResult(session, active, textDeltas)
            }
        }
        return null
    }

    private fun assistant(packet: MuxPacket, frame: JsonObject) {
        val active = turn ?: return
        val id = frame.string("attemptId") ?: return
        if (frame.string("type") == "start" && frame.int("turn") == active) {
            attempts += id
            record(packet)
            return
        }
        if (id !in attempts || frame.string("type") != "chunk") return
        val chunk = frame.obj("chunk") ?: return
        if (chunk.string("type") != "text-delta") return
        val text = chunk.string("text")?.takeIf(String::isNotEmpty) ?: return
        val index = frame.int("index") ?: throw IOException("Missing assistant chunk index")
        record(packet)
        textDeltas++
        observer.onText(LiveTextDelta(session, active, id, index, text))
    }

    private fun record(packet: MuxPacket) = observer.onFrame(session, packet.receivedNanos, packet.text)

    private companion object {
        val FIXTURE_MARKER = Regex("AOYUON_M1_FIXTURE=[0-9a-f]{24}")
    }
}

private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
