"""Verify one live Android trace without treating snapshot text as a live delta."""

from pathlib import Path
import hashlib
import json
import math
import re
import sys


MARKER = re.compile(r"AOYUON_M1_FIXTURE=[0-9a-f]{24}")
PIPELINE = ["session/create", "session/selectModel", "session/prompt accepted", "session/follow snapshot"]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def wire_items(rows):
    """Yield the follow-stream item of every wire row, rejecting any other outer frame."""
    for row in rows:
        if row["kind"] != "wire":
            continue
        frame = json.loads(row["wire"])
        require(frame["type"] == "item", "Unexpected outer mux frame")
        yield row, frame["streamId"], frame["value"]


def item_events(item):
    """The durable events one follow item carries: snapshot records, or the single event."""
    if item["type"] == "snapshot":
        return [record["event"] for record in item["records"]]
    if item["type"] == "event":
        return [item["event"]]
    return []


def replayed_text(stream):
    """The assistant prefix a reconnect snapshot already carried for its active attempt."""
    text = []
    for record in stream or []:
        value = record if isinstance(record, dict) else {}
        if value.get("type") == "chunk":
            chunk = value.get("chunk") or {}
            if chunk.get("type") == "text-delta":
                text.append(chunk.get("text") or "")
        elif value.get("type") == "text-chunks":
            text.extend(value.get("texts") or [])
    return "".join(text)


def verify(directory):
    rows = [json.loads(line) for line in (directory / "turn.ndjson").read_text().splitlines() if line]
    stages = [row for row in rows if row["kind"] == "stage"]
    require([row["operation"] for row in stages] == PIPELINE, "Missing actual unary calls or follow opening")
    session = stages[0]["sessionId"]
    tagged = [row["sessionId"] for row in rows if row.get("sessionId")]
    require(all(value == session for value in tagged), "Multiple sessions in one trace")

    # First pass: the trace's single turn, so the snapshot's activeAttempt can be checked against
    # it before any baseline or replayed prefix is accepted.
    turn = None
    for _, _, item in wire_items(rows):
        for event in item_events(item):
            if event["type"] == "turn/start":
                require(turn is None, "Trace contains multiple turns")
                turn = event["data"]["turn"]
    require(turn is not None, "Follow did not produce one identifiable turn")

    baseline = {}
    starts = {}
    durable = []
    deltas = {}
    delta_text = {}
    attempt_by_step = {}
    order = []
    stream_ids = set()

    def remember(attempt):
        if attempt not in order:
            order.append(attempt)

    for row, stream_id, item in wire_items(rows):
        stream_ids.add(stream_id)
        opening = None
        if item["type"] == "snapshot":
            require(item["header"]["id"] == session, "Snapshot belongs to a different session")
            opening = item.get("assistantStream", {}).get("activeAttempt")
        elif item["type"] == "assistant-stream":
            assistant = item["frame"]
            attempt = assistant["attemptId"]
            if assistant["type"] == "start":
                require(assistant["turn"] == turn, "Assistant attempt belongs to a different turn")
                starts[attempt] = row["atNanos"]
                remember(attempt)
                step = assistant.get("step")
                if step is not None:
                    attempt_by_step.setdefault(step, attempt)
            if assistant["type"] == "chunk" and assistant["chunk"]["type"] == "text-delta":
                key = (attempt, assistant["index"])
                require(attempt in starts, "Text delta from an attempt that never started")
                require(key not in deltas, "Repeated text delta")
                require(assistant["index"] >= baseline.get(attempt, 0), "A live delta lies before the replay cut")
                require(bool(assistant["chunk"]["text"]), "Empty text delta")
                deltas[key] = row["atNanos"]
                delta_text[key] = assistant["chunk"]["text"]
            continue
        if opening is not None and opening.get("turn") is not None and opening["turn"] == turn:
            # The drawn-text equation below only holds when nothing was replayed as prose, so a
            # resumed session is refused instead of being measured with the wrong rule.
            require(not replayed_text(opening.get("stream")),
                    "Opening snapshot carries assistant text: not a fresh session, equation does not apply")
            # Not a received start: the snapshot receipt is only a conservative lower bound.
            starts.setdefault(opening["attemptId"], row["atNanos"])
            baseline[opening["attemptId"]] = opening["nextIndex"]
            remember(opening["attemptId"])
            step = opening.get("step")
            if step is not None:
                attempt_by_step.setdefault(step, opening["attemptId"])
        for event in item_events(item):
            if event["type"] in {"turn/start", "assistant/message", "tool/call", "tool/result", "turn/end"}:
                require(event["data"]["turn"] == turn, "Durable event belongs to a different turn")
                durable.append((event, row["atNanos"]))

    require(len(stream_ids) == 1, "Follow did not produce one identifiable turn")
    seqs = [event["seq"] for event, _ in durable]
    require(seqs == sorted(set(seqs)), "Incorrect durable event ordering")
    require(durable[0][0]["type"] == "turn/start", "Missing turn start")
    ending, ended_at = durable[-1]
    require(ending["type"] == "turn/end" and ending["data"]["reason"]["kind"] == "completed", "Turn did not complete")
    require(any(event["type"] == "assistant/message" and
                event["data"]["message"]["source"].get("provider") == "deepseek-official" and
                event["data"]["message"]["source"].get("model") == "deepseek-flash" for event, _ in durable),
            "Missing committed model identity")
    calls = set()
    marker = None
    for event, _ in durable:
        data = event["data"]
        if event["type"] == "tool/call" and data["name"] == "read":
            if json.loads(data["arguments"]).get("file_path") == "aoyuon-m1-fixture.txt":
                calls.add(data["callId"])
        if event["type"] == "tool/result" and data["message"]["toolCallId"] in calls and not data["message"].get("isError"):
            found = MARKER.search("".join(block.get("text", "") for block in data["message"]["content"]))
            if found:
                marker = found.group()
    require(marker is not None and len(deltas) >= 2, "Missing actual file read or distinct live model deltas")

    # The streamed deltas must be exactly the text of the message that step committed: two field
    # observations that were never tied together before, so "two small deltas plus any other final
    # message" used to pass. A reconnected attempt already replayed a prefix from the snapshot.
    def streamed(attempt):
        return "".join(delta_text[(attempt, index)] for index in sorted(i for a, i in delta_text if a == attempt))

    for event, _ in durable:
        if event["type"] != "assistant/message":
            continue
        attempt = attempt_by_step.get(event["data"].get("step"))
        if attempt is None:
            continue
        text = "".join(block.get("text", "") for block in event["data"]["message"]["content"])
        seen = streamed(attempt)
        require(text[:len(seen)] == seen, "Committed message does not start with its streamed text")
        require(text == seen, "Committed message contains text that never streamed")

    def up_to(attempt, index):
        return sum(len(delta_text[(a, i)]) for a, i in delta_text if a == attempt and i <= index)

    def committed_text(attempt, index=None):
        """Assistant text on screen once this attempt reaches index, or its full stream."""
        limit = float("inf") if index is None else index
        total = 0
        for earlier in order:
            total += up_to(earlier, limit if earlier == attempt else float("inf"))
            if earlier == attempt:
                break
        return total

    # Every drawn length must be a real prefix of the stream: the UI may record one chunk late,
    # but no number that no prefix of the deltas produces is allowed. The digest then pins the
    # characters behind that number, which a length alone cannot do.
    def stream_text(attempt, index):
        """Assistant text on screen: earlier attempts whole, then this attempt through index."""
        text = ""
        for earlier in order:
            limit = index if earlier == attempt else float("inf")
            text += "".join(delta_text[(earlier, i)] for i in sorted(j for a, j in delta_text if a == earlier)
                            if i <= limit)
            if earlier == attempt:
                break
        return text

    prefixes = {}
    digests = {}
    for attempt in order:
        for index in sorted(i for a, i in delta_text if a == attempt):
            prefixes.setdefault(attempt, {})[committed_text(attempt, index)] = index
            digests.setdefault(attempt, {})[index] = hashlib.sha256(
                stream_text(attempt, index).encode("utf-8")).hexdigest()

    reps = [row for row in rows if row["kind"] == "replay"]
    require(len(reps) == 1, "Replay did not clear and rebuild the preview exactly once")
    replay = reps[0]
    log = (directory / "android.log").read_text().splitlines()
    counted = []
    painted = {}
    after_end = 0
    for line in log:
        match = re.search(r"\bAoyuonLive\([^)]*\): DRAW (\{.*\})$", line)
        if not match:
            continue
        draw = json.loads(match.group(1))
        require(draw["sessionId"] == session and draw["turn"] == turn, "Draw belongs to a different session or turn")
        require(draw["generation"] == replay["generation"], "Draw belongs to a different replay generation")
        require(draw["appliedAtNanos"] >= replay["requestedAtNanos"], "Replay applied before it was requested")
        require(draw["atNanos"] > draw["appliedAtNanos"], "Draw precedes the rebuild it claims to follow")
        attempt = draw["attemptId"]
        require(attempt in starts, "Draw from an attempt that never started")
        require(starts[attempt] <= draw["atNanos"], "Draw precedes its attempt start")
        require(draw["index"] >= baseline.get(attempt, 0), "Draw renders replayed history, not a live increment")
        require((attempt, draw["index"]) in deltas, "Draw has no matching received live delta")
        received = deltas[(attempt, draw["index"])]
        require(starts[attempt] <= received <= draw["atNanos"], "Delta or draw falls outside its attempt window")
        require(draw["liveDeltas"] >= 1, "Draw reports no live delta")
        require(draw["characters"] >= draw["assistantCharacters"], "Draw reports more prose than it drew")
        recorded = prefixes.get(attempt, {}).get(draw["assistantCharacters"])
        require(recorded is not None, "Draw assistantCharacters is not a real prefix of its streamed text")
        require(recorded >= draw["index"], "Draw assistantCharacters comes from an earlier chunk than its index")
        require(bool(draw.get("assistantTextSha256")), "Draw carries no assistantTextSha256")
        require(draw["assistantTextSha256"] == digests[attempt][recorded],
                "Draw assistantTextSha256 does not match the streamed text at its length")
        painted.setdefault(attempt, []).append(draw)
        if draw["atNanos"] >= ended_at:
            # The UI thread may lag the turn/end frame: record it, never let it void a good run.
            after_end += 1
            continue
        counted.append(draw)
    require(counted or after_end == 0, "Every draw happened after turn/end")
    require(len(counted) >= 2, "Fewer than two counted live draws in one attempt")
    attempts = {}
    for draw in counted:
        attempts.setdefault(draw["attemptId"], []).append(draw)
    qualifying = []
    for attempt, items in attempts.items():
        items.sort(key=lambda draw: draw["atNanos"])
        require(all(a["index"] <= b["index"] for a, b in zip(items, items[1:])), "Draws reorder a chunk")
        require(all(a["index"] < b["index"] for a, b in zip(items, items[1:])),
                "Two draws repeat one chunk index (the engine resent a delta, or the view drew it twice)")
        require(all(a["assistantCharacters"] < b["assistantCharacters"] for a, b in zip(items, items[1:])),
                "Assistant text did not grow between draws")
        if len(items) >= 2:
            # The wire and the log are two different clock domains, so only the end state is
            # comparable: the attempt's last drawing must show its whole streamed text. That
            # drawing is often painted after turn/end, which F9 records without counting.
            last = max(painted[attempt], key=lambda draw: draw["atNanos"])
            require(last["assistantCharacters"] == committed_text(attempt),
                    "Last draw of an attempt does not match its streamed text length")
            qualifying.append(attempt)
    require(qualifying, "Fewer than two counted live draws in one attempt")
    # A density floor is a policy, not a proof: a hashed snapshot says nothing about how dense the
    # streaming was, so a handful of frames covering a long stream is refused by count alone.
    # Per attempt, at least 15% of its deltas must have been painted, and never fewer than two.
    for attempt in order:
        total = sum(1 for a, _ in delta_text if a == attempt)
        if total == 0:
            continue
        # min(total, ...) keeps a one-delta attempt from needing two paints it can never produce.
        needed = min(total, max(2, math.ceil(total * 0.15)))
        got = len(attempts.get(attempt, []))
        require(got >= needed, f"Only {got} counted draws for {total} deltas in attempt {attempt} "
                               f"(floor {needed})")
    require(any(f"COMPLETE sessionId={session} turn={turn} textDeltas={len(deltas)}" in line for line in log),
            "Android completion log does not agree with raw frames")
    print(f"sessionId={session} turn={turn} liveTextDeltas={len(deltas)} "
          f"drawsBeforeEnd={len(counted)} drawsAfterEnd={after_end} attempts={len(attempts)}")
    for event, _ in durable:
        if event["type"] != "assistant/message":
            print(json.dumps(event, ensure_ascii=False))
    for draw in counted:
        print("DRAW " + json.dumps(draw, ensure_ascii=False))
    print("Android live model/tool/UI evidence verified")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Usage: python3 tools/verify-android-live-evidence.py EVIDENCE_DIRECTORY")
    try:
        verify(Path(sys.argv[1]))
    except (OSError, ValueError, KeyError, IndexError, TypeError) as error:
        raise SystemExit(f"Live evidence verification failed: {error}") from None
