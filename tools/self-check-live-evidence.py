"""Offline self-check for verify-android-live-evidence.py: passing and failing traces.

No model, no emulator, no credential: every trace here is synthetic, so this runs in ordinary CI.
"""

from pathlib import Path
import importlib
import json
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
verifier = importlib.import_module("verify-android-live-evidence")

SESSION = "s1"
MARKER = "AOYUON_M1_FIXTURE=0123456789abcdef01234567"
STAGE = ["session/create", "session/selectModel", "session/prompt accepted", "session/follow snapshot"]
REPLAY_REQUESTED = 10_000
REPLAY_APPLIED = 15_000
GENERATION = 1


def wire(item, at_nanos):
    return {"kind": "wire", "sessionId": SESSION, "atNanos": at_nanos,
            "wire": json.dumps({"type": "item", "streamId": "S1", "value": item})}


def event(seq, kind, data, at_nanos):
    return wire({"type": "event", "event": {"type": kind, "seq": seq, "time": seq * 1000, "data": data}}, at_nanos)


def start(attempt, at_nanos, turn=1):
    return wire({"type": "assistant-stream",
                 "frame": {"type": "start", "attemptId": attempt, "revision": 1,
                           "startedAfterSeq": 1, "turn": turn, "step": 1}}, at_nanos)


def chunk(index, text, at_nanos, attempt="a1"):
    return wire({"type": "assistant-stream",
                 "frame": {"type": "chunk", "attemptId": attempt, "revision": 1, "index": index, "time": 1,
                           "chunk": {"type": "text-delta", "index": index, "text": text}}}, at_nanos)


def snapshot(has_active=True, baseline=5, baseline_text="History. ", at_nanos=2_000, active_turn=1):
    payload = {"type": "snapshot", "header": {"id": SESSION},
               "records": [{"type": "event", "event": {"type": "turn/start", "seq": 1, "time": 1000,
                                                       "data": {"turn": 1}}}]}
    if has_active:
        prefix = [{"type": "text-chunks", "index": 0, "texts": [baseline_text]}] if baseline_text else []
        payload["assistantStream"] = {"revision": 1, "activeAttempt": {
            "attemptId": "a1", "startedAfterSeq": 1, "turn": active_turn, "step": 1,
            "nextIndex": baseline, "stream": prefix}}
    return wire(payload, at_nanos)


def tail_events(start_seq=2, at=40_000):
    return [
        event(start_seq, "tool/call", {"turn": 1, "step": 1, "callId": "c1", "name": "read",
                                      "arguments": '{"file_path":"aoyuon-m1-fixture.txt"}'}, at),
        event(start_seq + 1, "tool/result", {"turn": 1, "step": 1, "message": {
            "role": "tool", "toolCallId": "c1", "content": [{"type": "text", "text": MARKER}]}}, at + 10_000),
        event(start_seq + 2, "assistant/message", {"turn": 1, "step": 1, "message": {
            "role": "assistant", "source": {"provider": "deepseek-official", "model": "deepseek-flash"},
            "content": [{"type": "text", "text": "Read it."}]}, "stream": []}, at + 20_000),
        event(start_seq + 3, "turn/end", {"turn": 1, "reason": {"kind": "completed"}}, at + 30_000),
    ]


def stages():
    return [{"kind": "stage", "sessionId": SESSION, "atNanos": 1, "operation": op} for op in STAGE]


def replay_row(generation=GENERATION, at=REPLAY_REQUESTED, applied=REPLAY_APPLIED):
    return {"kind": "replay", "generation": generation, "requestedAtNanos": at, "rows": "2"}


def draw(index, at_nanos, chars, attempt="a1", generation=GENERATION, applied=REPLAY_APPLIED):
    payload = {"sessionId": SESSION, "turn": 1, "attemptId": attempt, "index": index, "liveDeltas": 1,
               "assistantCharacters": chars, "characters": chars + 20, "generation": generation,
               "appliedAtNanos": applied, "atNanos": at_nanos}
    return f"I/AoyuonLive( 101): DRAW {json.dumps(payload)}"


def log_lines(draws, text_deltas=2):
    lines = list(draws)
    if text_deltas is not None:
        lines.append(f"I/AoyuonLive( 101): COMPLETE sessionId=s1 turn=1 textDeltas={text_deltas}")
    return "\n".join(lines) + "\n"


def joined(*groups):
    return [row for group in groups for row in group]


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


def two_attempt_tail():
    """A real tool round: step 1 calls the tool, then a second attempt streams the answer."""
    tail = tail_events()
    return tail[:2] + [start("a2", 52_000), chunk(0, " Done.", 55_000, attempt="a2")] + tail[2:]


def main():
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        two_draws = [draw(5, 20_000, 20), draw(6, 30_000, 30)]

        # 验收员 2026-11-30 的四条对照用例，名字与语义保持一致。
        expect_pass(root, "reference_equal_clock",
                    joined(stages(), [snapshot(), replay_row(),
                                      chunk(5, "Reading", 18_000), chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20, applied=REPLAY_REQUESTED),
                               draw(6, 30_000, 30, applied=REPLAY_REQUESTED)]))
        print("reference_equal_clock: expected=PASS observed=PASS")

        expect_pass(root, "separate_backend_request_and_ui_apply_clocks",
                    joined(stages(), [snapshot(), replay_row(),
                                      chunk(5, "Reading", 18_000), chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20, applied=REPLAY_APPLIED),
                               draw(6, 30_000, 30, applied=REPLAY_APPLIED)]))
        print("separate_backend_request_and_ui_apply_clocks: expected=PASS observed=PASS")

        expect_fail(root, "same_chunk_drawn_twice",
                    joined(stages(), [snapshot(), replay_row(),
                                      chunk(5, "Reading", 18_000), chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20), draw(5, 30_000, 30)]),
                    ["Draws repeat or reorder one chunk"])
        print("same_chunk_drawn_twice: expected=REJECT observed=REJECT")

        expect_pass(root, "pass",
                    joined(stages(), [snapshot(), replay_row(), chunk(5, "Reading", 18_000),
                                      chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines(two_draws))
        print("pass: replay generation and two live draws accepted")

        expect_pass(root, "pass-no-active-attempt",
                    joined(stages(), [snapshot(has_active=False), replay_row(), start("a1", 12_000),
                                      chunk(0, "Reading", 18_000), chunk(1, " the file.", 19_000)], tail_events()),
                    log_lines([draw(0, 20_000, 20), draw(1, 30_000, 30)]))
        print("pass-no-active-attempt / empty_baseline_then_explicit_start: expected=PASS observed=PASS")

        # 总策划 2026-11-30 定的按 attempt 分组判据：一轮里有工具调用时必然出现两个 attempt，
        # 跨 attempt 的各一张不算流式；end 之后的绘制只记录不判失败。
        expect_pass(root, "two_valid_draws_then_real_tool_then_extra_draw",
                    joined(stages(), [snapshot(), replay_row(), chunk(5, "Reading", 18_000),
                                      chunk(6, " the file.", 19_000)], two_attempt_tail()),
                    log_lines([draw(5, 20_000, 20), draw(6, 30_000, 30), draw(0, 56_000, 40, attempt="a2")],
                              text_deltas=3))
        print("two_valid_draws_then_real_tool_then_extra_draw: expected=PASS observed=PASS")

        expect_pass(root, "two_valid_draws_then_extra_post_end_draw",
                    joined(stages(), [snapshot(), replay_row(), chunk(5, "Reading", 18_000),
                                      chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20), draw(6, 30_000, 30), draw(5, 99_000, 60)]))
        print("two_valid_draws_then_extra_post_end_draw: expected=PASS observed=PASS")

        expect_fail(root, "draw-before-replay",
                    joined(stages(), [snapshot(), replay_row(), chunk(5, "Reading", 18_000),
                                      chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 12_000, 20, applied=REPLAY_APPLIED), draw(6, 30_000, 30)]),
                    ["Draw precedes the rebuild it claims to follow"])

        expect_fail(root, "applied-before-requested",
                    joined(stages(), [snapshot(), replay_row(), chunk(5, "Reading", 18_000),
                                      chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20, applied=5_000), draw(6, 30_000, 30)]),
                    ["Replay applied before it was requested"])

        expect_fail(root, "wrong-generation",
                    joined(stages(), [snapshot(), replay_row(), chunk(5, "Reading", 18_000),
                                      chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20, generation=2), draw(6, 30_000, 30)]),
                    ["Draw belongs to a different replay generation"])

        expect_fail(root, "one_draw_per_attempt_cannot_be_combined",
                    joined(stages(), [snapshot(), replay_row(), start("a2", 22_000),
                                      chunk(5, "Reading", 18_000), chunk(6, " the file.", 19_000),
                                      chunk(0, "Other", 25_000, attempt="a2")], tail_events()),
                    log_lines([draw(5, 20_000, 20), draw(0, 26_000, 30, attempt="a2")]),
                    ["Fewer than two counted live draws in one attempt"])
        print("one_draw_per_attempt_cannot_be_combined: expected=REJECT observed=REJECT")

        expect_fail(root, "draw_before_attempt_start",
                    joined(stages(), [snapshot(has_active=False), replay_row(), start("a1", 22_000),
                                      chunk(0, "Reading", 25_000), chunk(1, " the file.", 26_000)], tail_events()),
                    log_lines([draw(0, 21_000, 20), draw(1, 30_000, 30)]),
                    ["Draw precedes its attempt start"])
        print("draw_before_attempt_start: expected=REJECT observed=REJECT")

        expect_fail(root, "same_chunk_twice",
                    joined(stages(), [snapshot(), replay_row(),
                                      chunk(5, "Reading", 18_000), chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20), draw(5, 30_000, 30)]),
                    ["Draws repeat or reorder one chunk"])
        print("same_chunk_twice: expected=REJECT observed=REJECT")

        # 第二张落在 end 之后：合法，只是不计入；计入的那组不足两张才拒。
        expect_fail(root, "draw-after-end",
                    joined(stages(), [snapshot(), replay_row(), chunk(5, "Reading", 18_000),
                                      chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20), draw(6, 99_000, 30)]),
                    ["Fewer than two counted live draws in one attempt"])
        print("draw-after-end: expected=REJECT observed=REJECT (only one draw before end)")

        expect_fail(root, "all-draws-after-end",
                    joined(stages(), [snapshot(), replay_row(), chunk(5, "Reading", 18_000),
                                      chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 80_000, 20), draw(6, 90_000, 30)]),
                    ["Every draw happened after turn/end"])
        print("all-draws-after-end: expected=REJECT observed=REJECT")

        expect_fail(root, "snapshot_active_attempt_of_another_turn",
                    joined(stages(), [snapshot(active_turn=2), replay_row(),
                                      chunk(5, "Reading", 18_000), chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20), draw(6, 30_000, 30)]),
                    ["Text delta from an attempt that never started"])
        print("snapshot_active_attempt_of_another_turn: expected=REJECT observed=REJECT")

        expect_fail(root, "delta-before-cut",
                    joined(stages(), [snapshot(baseline=5), replay_row(), chunk(4, "History duplicate", 18_000),
                                      chunk(5, "Reading", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20)]),
                    ["before the replay cut"])

        expect_fail(root, "tool-row-growth-only",
                    joined(stages(), [snapshot(), replay_row(), chunk(5, "Reading", 18_000),
                                      chunk(6, " the file.", 19_000)], tail_events()),
                    log_lines([draw(5, 20_000, 20), draw(6, 30_000, 20)]),
                    ["Assistant text did not grow between draws"])

        expect_fail(root, "snapshot-only",
                    joined(stages(), [snapshot(), replay_row()]),
                    log_lines([], text_deltas=None),
                    ["Turn did not complete", "Missing actual file read"])
    print("Offline live-evidence self-check passed")


if __name__ == "__main__":
    main()
