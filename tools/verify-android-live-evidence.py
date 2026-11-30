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
    baseline = None
    attempts = set()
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
        if item["type"] == "snapshot":
            require(item["header"]["id"] == session, "Snapshot belongs to a different session")
            records = [record["event"] for record in item["records"]]
        elif item["type"] == "event":
            records = [item["event"]]
        else:
            require(item["type"] == "assistant-stream", "Unexpected follow item")
            assistant = item["frame"]
            attempt = assistant["attemptId"]
            if assistant["type"] == "start":
                require(assistant["turn"] == turn, "Assistant attempt belongs to a different turn")
                attempts.add(attempt)
            if assistant["type"] == "chunk" and assistant["chunk"]["type"] == "text-delta":
                key = (attempt, assistant["index"])
                require(turn is not None and attempt in attempts and key not in deltas, "Unpaired or repeated text delta")
                require(bool(assistant["chunk"]["text"]), "Empty text delta")
                deltas[key] = row["atNanos"]
            continue
        for event in records:
            if event["type"] == "turn/start":
                require(turn is None, "Trace contains multiple turns")
                turn = event["data"]["turn"]
            if event["type"] in {"turn/start", "assistant/message", "tool/call", "tool/result", "turn/end"}:
                require(event["data"]["turn"] == turn, "Durable event belongs to a different turn")
                durable.append((event, row["atNanos"]))
        if item["type"] == "snapshot":
            active = item.get("assistantStream", {}).get("activeAttempt")
            if active and active["turn"] == turn:
                attempts.add(active["attemptId"])
                baseline = active["nextIndex"]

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
    require(baseline is not None, "Opening snapshot did not replay an assistant attempt")
    require(all(key[1] >= baseline for key in deltas), "A counted live delta lies before the replay cut")
    reps = [row for row in rows if row["kind"] == "replay"]
    require(len(reps) == 1, "Replay did not clear and rebuild the preview exactly once")
    log = (directory / "android.log").read_text().splitlines()
    draws = []
    replayed_at = reps[0]["atNanos"]
    for line in log:
        match = re.search(r"\bAoyuonLive\([^)]*\): DRAW (\{.*\})$", line)
        if not match:
            continue
        draw = json.loads(match.group(1))
        key = (draw["attemptId"], draw["index"])
        if draw["sessionId"] != session or draw["turn"] != turn or key not in deltas:
            continue
        require(draw["atNanos"] >= deltas[key], "Claimed draw precedes its received frame")
        require(draw["atNanos"] > replayed_at, "Draw happened before the preview was rebuilt")
        require(draw["replayedAtNanos"] == replayed_at, "Draw belongs to a different replay generation")
        require(draw["index"] >= baseline, "Draw renders replayed history, not a live increment")
        require(draw["atNanos"] < ended_at, "Draw happened after turn/end")
        draws.append(draw)
    require(len(draws) >= 2, "Fewer than two on-screen live draws before turn completion")
    require(all(a["atNanos"] < b["atNanos"] and a["characters"] < b["characters"]
                for a, b in zip(draws, draws[1:])), "Draws do not show progressive rendering")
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
