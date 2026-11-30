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

    /** Clear the preview and rebuild it from these rows; the UI never reads Session events itself. */
    fun onReplay(replay: DisplayReplay)

    /** Append or replace one row by its stable id. */
    fun onEntry(entry: DisplayEntry)

    /** Live model text received after the replay baseline. */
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
        observer.onEntry(DisplayEntry.User("user:$id", System.currentTimeMillis(), PROMPT))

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
    private val entries = LinkedHashMap<String, DisplayEntry>()
    private val liveText = StringBuilder()
    private val attempts = mutableSetOf<String>()
    private val readCalls = mutableSetOf<String>()
    private val baselineIndex = mutableMapOf<String, Int>()
    private var turn: Int? = null
    private var lastSeq = -1
    private var textDeltas = 0
    private var readWorked = false
    private var actualModel = false
    private val attemptByStep = mutableMapOf<Int, String>()
    private var liveAttempt: String? = null
    private var replaying = false
    private var generation = 0L

    /**
     * Replay semantics: the opening snapshot rebuilds the visible history and then the preview is
     * replaced, so only chunks past [baselineIndex] count as live. Nothing here is a live delta.
     */
    fun openSnapshot(packet: MuxPacket, snapshot: JsonObject) {
        replaying = true
        var recorded = false
        fun recordOpening() {
            if (!recorded) record(packet)
            recorded = true
        }
        val records = snapshot["records"] as? JsonArray ?: throw IOException("Missing Session snapshot records")
        for (entry in records) {
            val event = (entry as? JsonObject)?.obj("event") ?: throw IOException("Invalid Session snapshot record")
            if (event.string("type") == "turn/end") throw IOException("Turn already ended before live follow")
            if (event.string("type") in DURABLE) recordOpening()
            event(packet, event, originLive = false)
        }
        snapshot.obj("assistantStream")?.obj("activeAttempt")?.let { attempt ->
            val id = attempt.string("attemptId")
            val next = attempt.int("nextIndex")
            if (id != null && next != null && attempt.int("turn") == turn) {
                attempts += id
                baselineIndex[id] = next
                liveAttempt = id
                // A subscription that opens mid-step can still attribute that step's committed
                // message, because the attempt itself names its step.
                attempt.int("step")?.let { step -> attemptByStep[step] = id }
                // The accumulated prefix is history, not a live increment; replay it as text.
                val prefix = attempt["stream"] as? JsonArray ?: JsonArray(emptyList())
                liveText.setLength(0)
                for (record in prefix) {
                    val value = record as? JsonObject ?: continue
                    when (value.string("type")) {
                        "chunk" -> {
                            val chunk = value.obj("chunk") ?: continue
                            if (chunk.string("type") == "text-delta") liveText.append(chunk.string("text") ?: "")
                        }
                        "text-chunks" -> (value["texts"] as? JsonArray)?.forEach {
                            liveText.append((it as? JsonPrimitive)?.content ?: "")
                        }
                    }
                }
                recordOpening()
            }
        }
        liveAttempt?.let { id ->
            if (liveText.isNotEmpty()) {
                put(DisplayEntry.AssistantText(id, System.currentTimeMillis(), liveText.toString(), live = true))
            }
        }
        replaying = false
        observer.onReplay(DisplayReplay(++generation, entries.values.toList(), completed = false))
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
        val time = event["time"]?.toString()?.toLongOrNull() ?: System.currentTimeMillis()
        if (type == "turn/start") {
            if (turn != null) throw IOException("Unexpected second turn")
            turn = data.int("turn") ?: throw IOException("Missing turn number")
            putIfLive(originLive, DisplayEntry.Status("turn:$type:$seq", time, "turn started"))
            recordEvent()
            return null
        }
        val active = turn ?: return null
        if (active != data.int("turn")) return null
        when (type) {
            "assistant/message" -> {
                val source = data.obj("message")?.obj("source")
                actualModel = actualModel || (source != null &&
                    source.string("provider") == LiveConversation.PROVIDER &&
                    source.string("model") == LiveConversation.MODEL)
                val text = data.obj("message")?.let(::assistantText).orEmpty()
                // Committed text belongs to the attempt that streamed its step, so a message that
                // arrives after the next step already started still lands on the right row.
                val attempt = data.int("step")?.let { attemptByStep[it] } ?: liveAttempt
                if (attempt != null && text.isNotEmpty()) {
                    put(DisplayEntry.AssistantText(attempt, time, text, live = false))
                }
                putIfLive(originLive, DisplayEntry.Status("message:$seq", time, "assistant replied"))
                recordEvent()
            }
            "tool/call" -> {
                val name = data.string("name").orEmpty()
                val callId = data.string("callId")
                val detail = data.string("arguments")?.let { raw ->
                    (Json.parseToJsonElement(raw) as? JsonObject)?.string("file_path")
                }
                if (name == "read" && detail == LiveConversation.FILE && callId != null) readCalls += callId
                if (callId != null) put(DisplayEntry.Tool(callId, time, name, detail, done = false, failed = false))
                recordEvent()
            }
            "tool/result" -> {
                val message = data.obj("message")
                val callId = message?.string("toolCallId")
                val failed = message?.get("isError") == JsonPrimitive(true)
                if (message != null && callId != null && callId in readCalls && !failed) {
                    val contents = message["content"] as? JsonArray
                    readWorked = readWorked || contents.orEmpty().any { block ->
                        (block as? JsonObject)?.string("text")?.contains(FIXTURE_MARKER) == true
                    }
                }
                if (callId != null) {
                    val previous = entries[callId] as? DisplayEntry.Tool
                    put(DisplayEntry.Tool(callId, time, previous?.name ?: "tool", previous?.detail, done = true, failed = failed))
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
                putIfLive(originLive, DisplayEntry.Status("turn:end:$seq", time, "turn completed"))
                return LiveConversationResult(session, active, textDeltas)
            }
        }
        return null
    }

    private fun assistant(packet: MuxPacket, frame: JsonObject) {
        val active = turn ?: return
        val id = frame.string("attemptId") ?: return
        when (frame.string("type")) {
            "start" -> {
                if (frame.int("turn") != active) return
                // Each attempt streams its own assistant prose. A tool call ends step 1 and starts
                // step 2 as a new attempt, so inheriting the old text would show it twice.
                if (liveAttempt != id) liveText.setLength(0)
                attempts += id
                liveAttempt = id
                frame.int("step")?.let { step -> attemptByStep[step] = id }
                baselineIndex.putIfAbsent(id, 0)
                record(packet)
            }
            "chunk" -> {
                if (id !in attempts) return
                val chunk = frame.obj("chunk") ?: return
                if (chunk.string("type") != "text-delta") return
                val text = chunk.string("text")?.takeIf(String::isNotEmpty) ?: return
                val index = frame.int("index") ?: throw IOException("Missing assistant chunk index")
                // Anything below the replay cut was already rebuilt from the baseline.
                if (index < (baselineIndex[id] ?: 0)) return
                record(packet)
                textDeltas++
                liveText.append(text)
                put(DisplayEntry.AssistantText(id, System.currentTimeMillis(), liveText.toString(), live = true))
                observer.onText(LiveTextDelta(session, active, id, index, text))
            }
            "end" -> {
                val outcome = frame.obj("outcome")
                if (outcome?.string("kind") == "committed") record(packet)
            }
        }
    }

    private fun put(entry: DisplayEntry) {
        entries[entry.id] = entry
        // A replay publishes the whole rebuilt list once instead of row-by-row.
        if (!replaying) observer.onEntry(entry)
    }

    private fun putIfLive(originLive: Boolean, entry: DisplayEntry) {
        if (originLive) put(entry)
    }

    private fun record(packet: MuxPacket) = observer.onFrame(session, packet.receivedNanos, packet.text)

    private companion object {
        val DURABLE = setOf("turn/start", "assistant/message", "tool/call", "tool/result", "turn/end")
        val FIXTURE_MARKER = Regex("AOYUON_M1_FIXTURE=[0-9a-f]{24}")
    }
}

/** Flatten one assistant message into display text, ignoring non-text blocks. */
private fun assistantText(message: JsonObject): String {
    val content = message["content"] as? JsonArray ?: return ""
    return content.joinToString("") { block ->
        val value = block as? JsonObject ?: return@joinToString ""
        if (value.string("type") == "text") value.string("text").orEmpty() else ""
    }
}

private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
