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


def verify(directory):
    rows = [json.loads(line) for line in (directory / "turn.ndjson").read_text().splitlines() if line]
    stages = [row for row in rows if row["kind"] == "stage"]
    require([row["operation"] for row in stages] == PIPELINE, "Missing actual unary calls or follow opening")
    session = stages[0]["sessionId"]
    tagged = [row["sessionId"] for row in rows if row.get("sessionId")]
    require(all(value == session for value in tagged), "Multiple sessions in one trace")
    turn = None
    baseline = {}
    starts = {}
    durable = []
    deltas = {}
    stream_ids = set()
    for row in rows:
        if row["kind"] != "wire":
            continue
        frame = json.loads(row["wire"])
        require(frame["type"] == "item", "Unexpected outer mux frame")
        stream_ids.add(frame["streamId"])
        item = frame["value"]
        opening = None
        if item["type"] == "snapshot":
            require(item["header"]["id"] == session, "Snapshot belongs to a different session")
            records = [record["event"] for record in item["records"]]
            opening = item.get("assistantStream", {}).get("activeAttempt")
        elif item["type"] == "event":
            records = [item["event"]]
        else:
            require(item["type"] == "assistant-stream", "Unexpected follow item")
            assistant = item["frame"]
            attempt = assistant["attemptId"]
            if assistant["type"] == "start":
                require(assistant["turn"] == turn, "Assistant attempt belongs to a different turn")
                starts[attempt] = row["atNanos"]
            if assistant["type"] == "chunk" and assistant["chunk"]["type"] == "text-delta":
                key = (attempt, assistant["index"])
                require(turn is not None and attempt in starts, "Text delta from an attempt that never started")
                require(key not in deltas, "Repeated text delta")
                require(assistant["index"] >= baseline.get(attempt, 0), "A live delta lies before the replay cut")
                require(bool(assistant["chunk"]["text"]), "Empty text delta")
                deltas[key] = row["atNanos"]
            continue
        if opening is not None and opening.get("turn") is not None:
            # Not a received start: the snapshot receipt is only a conservative lower bound.
            starts.setdefault(opening["attemptId"], row["atNanos"])
            baseline[opening["attemptId"]] = opening["nextIndex"]
        for event in records:
            if event["type"] == "turn/start":
                require(turn is None, "Trace contains multiple turns")
                turn = event["data"]["turn"]
            if event["type"] in {"turn/start", "assistant/message", "tool/call", "tool/result", "turn/end"}:
                require(event["data"]["turn"] == turn, "Durable event belongs to a different turn")
                durable.append((event, row["atNanos"]))

    require(len(stream_ids) == 1 and turn is not None, "Follow did not produce one identifiable turn")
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
    draws = []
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
        require(draw["atNanos"] < ended_at, "Draw happened after turn/end")
        draws.append(draw)
    require(len(draws) >= 2, "Fewer than two on-screen live draws before turn completion")
    require(len({draw["attemptId"] for draw in draws}) == 1, "Draws mix more than one assistant attempt")
    require(all(a["index"] < b["index"] for a, b in zip(draws, draws[1:])), "Draws repeat or reorder one chunk")
    require(all(a["atNanos"] < b["atNanos"] for a, b in zip(draws, draws[1:])), "Draw timestamps do not advance")
    require(all(a["assistantCharacters"] < b["assistantCharacters"] for a, b in zip(draws, draws[1:])),
            "Assistant text did not grow between draws")
    require(any(f"COMPLETE sessionId={session} turn={turn} textDeltas={len(deltas)}" in line for line in log),
            "Android completion log does not agree with raw frames")
    print(f"sessionId={session} turn={turn} liveTextDeltas={len(deltas)} drawsBeforeEnd={len(draws)}")
    for event, _ in durable:
        if event["type"] != "assistant/message":
            print(json.dumps(event, ensure_ascii=False))
    for draw in draws:
        print("DRAW " + json.dumps(draw, ensure_ascii=False))
    print("Android live model/tool/UI evidence verified")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Usage: python3 tools/verify-android-live-evidence.py EVIDENCE_DIRECTORY")
    try:
        verify(Path(sys.argv[1]))
    except (OSError, ValueError, KeyError, IndexError, TypeError) as error:
        raise SystemExit(f"Live evidence verification failed: {error}") from None
