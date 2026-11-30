"""Offline self-check for verify-android-live-evidence.py: one passing and four failing traces."""

from pathlib import Path
import json
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import importlib

verifier = importlib.import_module("verify-android-live-evidence")

SESSION = "s1"
MARKER = "AOYUON_M1_FIXTURE=0123456789abcdef01234567"
STAGE = ["session/create", "session/selectModel", "session/prompt accepted", "session/follow snapshot"]


def wire(item, at_nanos):
    return {"kind": "wire", "sessionId": SESSION, "atNanos": at_nanos,
            "wire": json.dumps({"type": "item", "streamId": "S1", "value": item})}


def event(seq, kind, data, at_nanos):
    return wire({"type": "event", "event": {"type": kind, "seq": seq, "time": seq * 1000, "data": data}}, at_nanos)


def chunk(index, text, at_nanos):
    return wire({"type": "assistant-stream", "frame": {"type": "chunk", "attemptId": "a1", "revision": 1,
                                                       "index": index, "time": 1,
                                                       "chunk": {"type": "text-delta", "index": index, "text": text}}},
                at_nanos)


def base_rows(baseline=5, replay_at=10_000):
    snapshot = {"type": "snapshot", "header": {"id": SESSION},
                "records": [{"type": "event", "event": {"type": "turn/start", "seq": 1, "time": 1000,
                                                        "data": {"turn": 1}}}],
                "assistantStream": {"revision": 1, "activeAttempt": {
                    "attemptId": "a1", "startedAfterSeq": 1, "turn": 1, "step": 1, "nextIndex": baseline,
                    "stream": [{"type": "text-chunks", "index": 0, "texts": ["History. "]}]}}}
    rows = [{"kind": "stage", "sessionId": SESSION, "atNanos": 1, "operation": op} for op in STAGE]
    rows.append(wire(snapshot, 2_000))
    rows.append({"kind": "replay", "sessionId": "", "atNanos": replay_at, "rows": "2"})
    rows.append(chunk(baseline, "Reading", 20_000))
    rows.append(chunk(baseline + 1, " the file.", 30_000))
    rows.append(event(2, "tool/call", {"turn": 1, "step": 1, "callId": "c1", "name": "read",
                                      "arguments": '{"file_path":"aoyuon-m1-fixture.txt"}'}, 40_000))
    rows.append(event(3, "tool/result", {"turn": 1, "step": 1, "message": {
        "role": "tool", "toolCallId": "c1",
        "content": [{"type": "text", "text": MARKER}]}}, 50_000))
    rows.append(event(4, "assistant/message", {"turn": 1, "step": 1, "message": {
        "role": "assistant", "source": {"provider": "deepseek-official", "model": "deepseek-flash"},
        "content": [{"type": "text", "text": "Reading the file."}]}, "stream": []}, 60_000))
    rows.append(event(5, "turn/end", {"turn": 1, "reason": {"kind": "completed"}}, 70_000))
    return rows


def draw(index, at_nanos, replay_at, chars):
    payload = {"sessionId": SESSION, "turn": 1, "attemptId": "a1", "index": index, "liveDeltas": index - 4,
               "characters": chars, "replayedAtNanos": replay_at, "atNanos": at_nanos}
    return f"I/AoyuonLive( 101): DRAW {json.dumps(payload)}"


def log_lines(replay_at, draws, complete=True):
    lines = [draw(index, at, replay_at, 20 + 10 * i) for i, (index, at) in enumerate(draws)]
    if complete:
        lines.append("I/AoyuonLive( 101): COMPLETE sessionId=s1 turn=1 textDeltas=2")
    return "\n".join(lines) + "\n"


def write(directory, rows, log):
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "turn.ndjson").write_text("".join(json.dumps(row) + "\n" for row in rows))
    (directory / "android.log").write_text(log)


def expect_pass(root, name, rows, log):
    directory = root / name
    write(directory, rows, log)
    verifier.verify(directory)


def expect_fail(root, name, rows, log, reasons):
    directory = root / name
    write(directory, rows, log)
    try:
        verifier.verify(directory)
    except ValueError as error:
        if not any(reason in str(error) for reason in reasons):
            raise SystemExit(f"{name}: wrong rejection: {error}")
        print(f"{name}: rejected ({error})")
        return
    raise SystemExit(f"{name}: should have been rejected")


def main():
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        expect_pass(root, "pass", base_rows(), log_lines(10_000, [(5, 20_000), (6, 30_000)]))
        print("pass: accepted with two live draws after replay")
        expect_fail(root, "draw-before-replay", base_rows(replay_at=30_000), log_lines(30_000, [(5, 25_000), (6, 35_000)]),
                    ["Draw happened before the preview was rebuilt"])
        expect_fail(root, "draw-after-end", base_rows(), log_lines(10_000, [(5, 20_000), (6, 99_000)]),
                    ["Draw happened after turn/end"])
        expect_fail(root, "snapshot-only", base_rows(baseline=0)[:6], log_lines(10_000, []), ["Turn did not complete", "Missing actual file read"])
        rows = base_rows()
        rows[6] = chunk(4, "History duplicate", 25_000)
        expect_fail(root, "delta-before-cut", rows, log_lines(10_000, [(5, 20_000), (6, 30_000)]),
                    ["before the replay cut"])
    print("Offline live-evidence self-check passed")


if __name__ == "__main__":
    main()
