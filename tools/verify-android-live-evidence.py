"""Verify one live Android trace without treating snapshot text as a live delta."""

from pathlib import Path
import json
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


def verify(directory):
    rows = [json.loads(line) for line in (directory / "turn.ndjson").read_text().splitlines() if line]
    stages = [row for row in rows if row["kind"] == "stage"]
    require([row["operation"] for row in stages] == PIPELINE, "Missing actual unary calls or follow opening")
    session = stages[0]["sessionId"]
    tagged = [row["sessionId"] for row in rows if row.get("sessionId")]
    require(all(value == session for value in tagged), "Multiple sessions in one trace")

    # First pass: the trace's single turn, so the snapshot's activeAttempt turn can be checked
    # against it before any baseline is accepted.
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
    stream_ids = set()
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
            if assistant["type"] == "chunk" and assistant["chunk"]["type"] == "text-delta":
                key = (attempt, assistant["index"])
                require(attempt in starts, "Text delta from an attempt that never started")
                require(key not in deltas, "Repeated text delta")
                require(assistant["index"] >= baseline.get(attempt, 0), "A live delta lies before the replay cut")
                require(bool(assistant["chunk"]["text"]), "Empty text delta")
                deltas[key] = row["atNanos"]
            continue
        if opening is not None and opening.get("turn") is not None and opening["turn"] == turn:
            # Not a received start: the snapshot receipt is only a conservative lower bound.
            starts.setdefault(opening["attemptId"], row["atNanos"])
            baseline[opening["attemptId"]] = opening["nextIndex"]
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
    reps = [row for row in rows if row["kind"] == "replay"]
    require(len(reps) == 1, "Replay did not clear and rebuild the preview exactly once")
    replay = reps[0]
    log = (directory / "android.log").read_text().splitlines()
    counted = []
    after_end = 0
    for line in log:
        match = re.search(r"\bAoyuonLive\([^)]*\): DRAW (\{.*\})$", line)
        if not match:
            continue
        draw = json.loads(match.group(1))
        if draw["sessionId"] != session or draw["turn"] != turn:
            continue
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
        require(all(a["index"] < b["index"] for a, b in zip(items, items[1:])), "Draws repeat or reorder one chunk")
        require(all(a["assistantCharacters"] < b["assistantCharacters"] for a, b in zip(items, items[1:])),
                "Assistant text did not grow between draws")
        if len(items) >= 2:
            qualifying.append(attempt)
    require(qualifying, "Fewer than two counted live draws in one attempt")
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
