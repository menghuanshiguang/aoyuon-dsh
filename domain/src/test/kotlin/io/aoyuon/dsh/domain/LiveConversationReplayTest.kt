package io.aoyuon.dsh.domain

import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline replay semantics, no model and no Android: the opening snapshot rebuilds the preview,
 * and only chunks past its baseline index count as live increments.
 */
class LiveConversationReplayTest {
    @Test
    fun replayTextIsNotALiveDelta() {
        val recorder = Recorder()
        val evidence = TurnEvidence("s1", recorder)
        evidence.openSnapshot(packet(), snapshot(baselineText = "Already said. ", nextIndex = 5))

        assertEquals(1, recorder.replays.size)
        val replay = recorder.replays.single()
        assertTrue(replay.entries.any { it is DisplayEntry.AssistantText && it.text == "Already said. " })
        assertEquals(0, recorder.texts.size)

        // Indexes below the baseline were already rebuilt from the snapshot: they are not increments.
        evidence.accept(packet(), frame("chunk", index = 3, text = "dup"))
        evidence.accept(packet(), frame("chunk", index = 4, text = "dup"))
        assertEquals(0, recorder.texts.size)

        evidence.accept(packet(), frame("chunk", index = 5, text = "Hello"))
        evidence.accept(packet(), frame("chunk", index = 6, text = " world"))
        assertEquals(listOf(5, 6), recorder.texts.map { it.index })
        assertEquals("Already said. Hello world",
            (recorder.entries.last() as DisplayEntry.AssistantText).text)
    }

    @Test
    fun completedTurnNeedsRealModelIdentityAndToolResult() {
        val recorder = Recorder()
        val evidence = TurnEvidence("s1", recorder)
        evidence.openSnapshot(packet(), snapshot(baselineText = "", nextIndex = 0))
        evidence.accept(packet(), frame("chunk", index = 0, text = "Reading."))
        evidence.accept(packet(), frame("chunk", index = 1, text = " Done."))
        evidence.accept(packet(), event(2, "tool/call",
            """{"turn":1,"step":1,"callId":"c1","name":"read","arguments":"{\"file_path\":\"aoyuon-m1-fixture.txt\"}"}"""))
        evidence.accept(packet(), event(3, "tool/result",
            """{"turn":1,"step":1,"message":{"role":"tool","toolCallId":"c1","content":[{"type":"text","text":"AOYUON_M1_FIXTURE=0123456789abcdef01234567"}]}}"""))
        evidence.accept(packet(), event(4, "assistant/message",
            """{"turn":1,"step":1,"message":{"role":"assistant","source":{"provider":"deepseek-official","model":"deepseek-flash"},"content":[{"type":"text","text":"Verified."}]},"stream":[]}"""))
        val result = evidence.accept(packet(), event(5, "turn/end", """{"turn":1,"reason":{"kind":"completed"}}"""))

        requireNotNull(result)
        assertEquals(1, result.turn)
        assertEquals(2, result.textDeltas)
        assertTrue(recorder.entries.any { it is DisplayEntry.Tool && it.id == "c1" && it.done && !it.failed })
        assertTrue(recorder.entries.any { it is DisplayEntry.Status && it.id == "turn:end:5" })
    }

    @Test
    fun missingLiveIncrementsFailTheTurn() {
        val recorder = Recorder()
        val evidence = TurnEvidence("s1", recorder)
        evidence.openSnapshot(packet(), snapshot(baselineText = "History. ", nextIndex = 9))
        evidence.accept(packet(), event(2, "tool/call",
            """{"turn":1,"step":1,"callId":"c1","name":"read","arguments":"{\"file_path\":\"aoyuon-m1-fixture.txt\"}"}"""))
        evidence.accept(packet(), event(3, "tool/result",
            """{"turn":1,"step":1,"message":{"role":"tool","toolCallId":"c1","content":[{"type":"text","text":"AOYUON_M1_FIXTURE=0123456789abcdef01234567"}]}}"""))
        evidence.accept(packet(), event(4, "assistant/message",
            """{"turn":1,"step":1,"message":{"role":"assistant","source":{"provider":"deepseek-official","model":"deepseek-flash"},"content":[{"type":"text","text":"Verified."}]},"stream":[]}"""))

        // Only replayed history: no chunk ever arrived past the replay cut.
        assertThrows(IOException::class.java) {
            evidence.accept(packet(), event(5, "turn/end", """{"turn":1,"reason":{"kind":"completed"}}"""))
        }
        assertEquals(0, recorder.texts.size)
    }

    @Test
    fun secondAttemptDoesNotInheritTheFirstOnesText() {
        val recorder = Recorder()
        val evidence = TurnEvidence("s1", recorder)
        evidence.openSnapshot(packet(), snapshot(baselineText = "", nextIndex = 0))
        evidence.accept(packet(), frame("chunk", index = 0, text = "Reading."))
        evidence.accept(packet(), startFrame("a2"))
        evidence.accept(packet(), frame("chunk", index = 0, text = "The line is there.", attemptId = "a2"))

        val texts = recorder.entries.filterIsInstance<DisplayEntry.AssistantText>()
        assertEquals("Reading.", texts.last { it.id == "a1" }.text)
        assertEquals("The line is there.", texts.last { it.id == "a2" }.text)
    }

    @Test
    fun committedMessageFollowsItsOwnStepNotTheLatestAttempt() {
        val recorder = Recorder()
        val evidence = TurnEvidence("s1", recorder)
        evidence.openSnapshot(packet(), snapshot(baselineText = "", nextIndex = 0))
        evidence.accept(packet(), frame("chunk", index = 0, text = "Reading."))
        evidence.accept(packet(), startFrame("a2"))
        evidence.accept(packet(), frame("chunk", index = 0, text = "The line is there.", attemptId = "a2"))
        // Step 1 commits only after step 2 already started: it still belongs to a1, not to a2.
        evidence.accept(packet(), event(2, "assistant/message",
            """{"turn":1,"step":1,"message":{"role":"assistant","source":{"provider":"deepseek-official","model":"deepseek-flash"},"content":[{"type":"text","text":"Reading."}]},"stream":[]}"""))

        val texts = recorder.entries.filterIsInstance<DisplayEntry.AssistantText>()
        assertEquals("Reading.", texts.last { it.id == "a1" }.text)
        assertEquals("The line is there.", texts.last { it.id == "a2" }.text)
    }

    private fun packet() = MuxPacket("{}", System.nanoTime())

    private fun startFrame(attemptId: String, turn: Int = 1): JsonObject =
        Json.parseToJsonElement(
            """{"type":"assistant-stream","frame":{"type":"start","attemptId":"$attemptId",
               "revision":1,"startedAfterSeq":1,"turn":$turn,"step":2}}""",
        ) as JsonObject

    private fun event(seq: Int, type: String, data: String): JsonObject =
        Json.parseToJsonElement(
            """{"type":"event","event":{"type":"$type","seq":$seq,"time":${seq}000,"data":$data}}""",
        ) as JsonObject

    private fun frame(kind: String, index: Int, text: String, attemptId: String = "a1"): JsonObject =
        Json.parseToJsonElement(
            """{"type":"assistant-stream","frame":{"type":"$kind","attemptId":"$attemptId","revision":1,
               "index":$index,"time":1,"chunk":{"type":"text-delta","index":$index,"text":"$text"}}}""",
        ) as JsonObject

    private fun snapshot(baselineText: String, nextIndex: Int): JsonObject {
        val prefix = if (baselineText.isEmpty()) "[]"
        else """[{"type":"text-chunks","index":0,"texts":["$baselineText"]}]"""
        return Json.parseToJsonElement(
            """{"type":"snapshot","header":{"id":"s1"},
               "records":[{"type":"event","event":{"type":"turn/start","seq":1,"time":1000,"data":{"turn":1}}}],
               "assistantStream":{"revision":1,"activeAttempt":{"attemptId":"a1","startedAfterSeq":1,
                 "turn":1,"step":1,"nextIndex":$nextIndex,"stream":$prefix}}}""",
        ) as JsonObject
    }

    private class Recorder : LiveConversationObserver {
        val replays = mutableListOf<DisplayReplay>()
        val entries = mutableListOf<DisplayEntry>()
        val texts = mutableListOf<LiveTextDelta>()

        override fun onStage(sessionId: String, operation: String) = Unit
        override fun onFrame(sessionId: String, receivedNanos: Long, wire: String) = Unit
        override fun onReplay(replay: DisplayReplay) { replays += replay }
        override fun onEntry(entry: DisplayEntry) { entries += entry }
        override fun onText(delta: LiveTextDelta) { texts += delta }
    }
}
