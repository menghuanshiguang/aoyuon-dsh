"""Offline self-check for verify-android-live-evidence.py: passing and failing traces.

No model, no emulator, no credential: every trace here is synthetic, so this runs in ordinary CI.
"""

from pathlib import Path
import hashlib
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
A1 = [(0, "Reading"), (1, " the file.")]
A2 = [(0, " Do"), (1, "ne.")]
TURN_ENDED = 70_000


def joined_text(chunks):
    return "".join(text for _, text in chunks)


def up_to(chunks, index):
    return sum(len(text) for at, text in chunks if at <= index)


def screen_text(attempt, index):
    """What :domain reports as AssistantText drawn; the trace has no replayed prose."""
    if attempt == "a1":
        return up_to(A1, index)
    return len(joined_text(A1)) + up_to(A2, index)


def wire(item, at_nanos):
    return {"kind": "wire", "sessionId": SESSION, "atNanos": at_nanos,
            "wire": json.dumps({"type": "item", "streamId": "S1", "value": item})}


def event(seq, kind, data, at_nanos):
    return wire({"type": "event", "event": {"type": kind, "seq": seq, "time": seq * 1000, "data": data}},
                at_nanos)


def start(attempt, at_nanos, turn=1, step=1):
    return wire({"type": "assistant-stream",
                 "frame": {"type": "start", "attemptId": attempt, "revision": 1,
                           "startedAfterSeq": 1, "turn": turn, "step": step}}, at_nanos)


def chunk(index, text, at_nanos, attempt="a1"):
    return wire({"type": "assistant-stream",
                 "frame": {"type": "chunk", "attemptId": attempt, "revision": 1, "index": index, "time": 1,
                           "chunk": {"type": "text-delta", "index": index, "text": text}}}, at_nanos)


def snapshot(has_active=True, baseline=0, baseline_text="", at_nanos=2_000, active_turn=1, step=1):
    payload = {"type": "snapshot", "header": {"id": SESSION},
               "records": [{"type": "event", "event": {"type": "turn/start", "seq": 1, "time": 1000,
                                                       "data": {"turn": 1}}}]}
    if has_active:
        prefix = [{"type": "text-chunks", "index": 0, "texts": [baseline_text]}] if baseline_text else []
        payload["assistantStream"] = {"revision": 1, "activeAttempt": {
            "attemptId": "a1", "startedAfterSeq": 1, "turn": active_turn, "step": step,
            "nextIndex": baseline, "stream": prefix}}
    return wire(payload, at_nanos)


def message(step, text):
    return {"turn": 1, "step": step, "message": {
        "role": "assistant", "source": {"provider": "deepseek-official", "model": "deepseek-flash"},
        "content": [{"type": "text", "text": text}]}, "stream": []}


def stages():
    return [{"kind": "stage", "sessionId": SESSION, "atNanos": 1, "operation": op} for op in STAGE]


def replay_row(generation=GENERATION, at=REPLAY_REQUESTED):
    return {"kind": "replay", "generation": generation, "requestedAtNanos": at, "rows": "2"}


def build(active=True, second=False, step1=None, step2=None, start_at=12_000):
    """The canonical trace: a fresh session, one tool round, optionally a second attempt."""
    rows = [snapshot(has_active=active, baseline=A1[0][0])]
    if not active:
        rows.append(start("a1", start_at))
    rows += [chunk(at, text, 18_000 + position) for position, (at, text) in enumerate(A1)]
    rows.append(event(2, "tool/call", {"turn": 1, "step": 1, "callId": "c1", "name": "read",
                                       "arguments": '{"file_path":"aoyuon-m1-fixture.txt"}'}, 40_000))
    rows.append(event(3, "tool/result", {"turn": 1, "step": 1, "message": {
        "role": "tool", "toolCallId": "c1", "content": [{"type": "text", "text": MARKER}]}}, 50_000))
    if second:
        rows.append(start("a2", 52_000, step=2))
        rows.append(chunk(0, " Do", 55_000, attempt="a2"))
        rows.append(chunk(1, "ne.", 55_500, attempt="a2"))
    rows.append(event(4, "assistant/message", message(1, step1 if step1 is not None else joined_text(A1)), 60_000))
    if second:
        rows.append(event(5, "assistant/message", message(2, step2 if step2 is not None else joined_text(A2)), 61_000))
    rows.append(event(6 if second else 5, "turn/end", {"turn": 1, "reason": {"kind": "completed"}}, TURN_ENDED))
    return rows


def attempt_text(attempt, index):
    """This attempt's own streamed text through index."""
    return "".join(text for at, text in (A1 if attempt == "a1" else A2) if at <= index)


def screen_text_at(attempt, index):
    """Everything the screen shows as prose: earlier attempts whole, then this attempt ahead."""
    if attempt == "a1":
        return attempt_text("a1", index)
    return attempt_text("a1", 10 ** 9) + attempt_text("a2", index)


def sha(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def draw(attempt, index, at_nanos, generation=GENERATION, applied=REPLAY_APPLIED,
         session=SESSION, characters=None, digest=None):
    chars = screen_text(attempt, index) if characters is None else characters
    if digest is None:
        # The length names a real prefix; the digest is that prefix unless a case says otherwise.
        matched = [at for at, _ in (A1 if attempt == "a1" else A2) if screen_text(attempt, at) == chars]
        digest = sha(screen_text_at(attempt, matched[0])) if matched else sha("")
    payload = {"sessionId": session, "turn": 1, "attemptId": attempt, "index": index, "liveDeltas": 1,
               "assistantCharacters": chars, "assistantTextSha256": digest, "characters": chars + 20,
               "generation": generation, "appliedAtNanos": applied, "atNanos": at_nanos}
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


def main():
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        two_draws = [draw("a1", 0, 20_000), draw("a1", 1, 30_000)]

        # 验收员 2026-11-30 的四条对照用例，名字与语义保持一致。
        expect_pass(root, "reference_equal_clock",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000, applied=REPLAY_REQUESTED),
                               draw("a1", 1, 30_000, applied=REPLAY_REQUESTED)]))
        print("reference_equal_clock: expected=PASS observed=PASS")

        expect_pass(root, "separate_backend_request_and_ui_apply_clocks",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000, applied=REPLAY_APPLIED),
                               draw("a1", 1, 30_000, applied=REPLAY_APPLIED)]))
        print("separate_backend_request_and_ui_apply_clocks: expected=PASS observed=PASS")

        expect_fail(root, "same_chunk_drawn_twice",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000), draw("a1", 0, 30_000)]),
                    ["Two draws repeat one chunk index"])
        print("same_chunk_drawn_twice: expected=REJECT observed=REJECT")

        expect_pass(root, "pass", joined(stages(), build(), [replay_row()]), log_lines(two_draws))
        print("pass: replay generation and two live draws accepted")

        expect_pass(root, "pass-no-active-attempt",
                    joined(stages(), build(active=False), [replay_row()]), log_lines(two_draws))
        print("pass-no-active-attempt / empty_baseline_then_explicit_start: expected=PASS observed=PASS")

        # 总策划 2026-11-30 定的按 attempt 分组判据：一轮里有工具调用时必然出现两个 attempt，
        # 跨 attempt 的各一张不算流式；end 之后的绘制只记录不判失败。
        expect_pass(root, "two_valid_draws_then_real_tool_then_extra_draw",
                    joined(stages(), build(second=True), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000), draw("a1", 1, 30_000),
                               draw("a2", 0, 56_000), draw("a2", 1, 57_000)], text_deltas=4))
        print("two_valid_draws_then_real_tool_then_extra_draw: expected=PASS observed=PASS")

        expect_pass(root, "two_valid_draws_then_extra_post_end_draw",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000), draw("a1", 1, 30_000), draw("a1", 1, 99_000)]))
        print("two_valid_draws_then_extra_post_end_draw: expected=PASS observed=PASS")

        # 增量必须与它那一步提交的正文绑死。
        letters = list("abcdefghijklmnopqrst")
        alone = "".join(letters)
        stream = ([snapshot()] + [chunk(at, letter, 18_000 + at) for at, letter in enumerate(letters)]
                  + build(step1=alone)[3:])
        late_draws = [draw("a1", at, 20_000 + at, characters=at + 2, digest=sha(alone[:at + 2]))
                      for at in range(9)]
        late_draws.append(draw("a1", 19, 20_100, characters=20, digest=sha(alone)))
        expect_pass(root, "draw_recorded_one_chunk_late",
                    joined(stages(), stream, [replay_row()]),
                    log_lines(late_draws, text_deltas=20))
        print("draw_recorded_one_chunk_late: expected=PASS observed=PASS")

        expect_fail(root, "too_few_draws_for_the_stream",
                    joined(stages(), stream, [replay_row()]),
                    log_lines([draw("a1", 0, 20_000, characters=2, digest=sha(alone[:2])),
                               draw("a1", 19, 30_000, characters=20, digest=sha(alone))], text_deltas=20),
                    ["counted draws for 20 deltas"])
        print("too_few_draws_for_the_stream: expected=REJECT observed=REJECT")

        expect_pass(root, "streamed_text_matches_committed_message",
                    joined(stages(), build(second=True), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000), draw("a1", 1, 30_000),
                               draw("a2", 0, 56_000), draw("a2", 1, 57_000)], text_deltas=4))
        print("streamed_text_matches_committed_message: expected=PASS observed=PASS")

        expect_fail(root, "message_with_text_that_never_streamed",
                    joined(stages(), build(step1="Read it."), [replay_row()]),
                    log_lines(two_draws),
                    ["Committed message does not start with its streamed text"])
        print("message_with_text_that_never_streamed: expected=REJECT observed=REJECT")

        expect_fail(root, "message_shorter_than_streamed_text",
                    joined(stages(), build(step1="Read"), [replay_row()]),
                    log_lines(two_draws),
                    ["Committed message does not start with its streamed text"])
        print("message_shorter_than_streamed_text: expected=REJECT observed=REJECT")

        expect_fail(root, "draw_characters_not_matching_delta_length",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000), draw("a1", 1, 30_000, characters=10)]),
                    ["is not a real prefix of its streamed text"])
        print("draw_characters_not_matching_delta_length: expected=REJECT observed=REJECT")

        expect_fail(root, "digest_from_different_text_of_same_length",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000),
                               draw("a1", 1, 30_000, digest=sha("Reading the fiLe"))]),
                    ["assistantTextSha256 does not match the streamed text at its length"])
        print("digest_from_different_text_of_same_length: expected=REJECT observed=REJECT")

        expect_fail(root, "foreign_session_draw",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000), draw("a1", 1, 30_000, session="s2")]),
                    ["Draw belongs to a different session or turn"])
        print("foreign_session_draw: expected=REJECT observed=REJECT")

        resumed = build()
        resumed[0] = snapshot(baseline=5, baseline_text="History. ")
        expect_fail(root, "snapshot_with_replayed_text",
                    joined(stages(), resumed, [replay_row()]),
                    log_lines(two_draws),
                    ["not a fresh session, equation does not apply"])
        print("snapshot_with_replayed_text: expected=REJECT observed=REJECT")

        expect_fail(root, "draw-before-replay",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 12_000), draw("a1", 1, 30_000)]),
                    ["Draw precedes the rebuild it claims to follow"])

        expect_fail(root, "applied-before-requested",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000, applied=5_000), draw("a1", 1, 30_000)]),
                    ["Replay applied before it was requested"])

        expect_fail(root, "wrong-generation",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000, generation=2), draw("a1", 1, 30_000)]),
                    ["Draw belongs to a different replay generation"])

        expect_fail(root, "one_draw_per_attempt_cannot_be_combined",
                    joined(stages(), build(second=True), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000), draw("a2", 0, 56_000)], text_deltas=4),
                    ["Fewer than two counted live draws in one attempt"])
        print("one_draw_per_attempt_cannot_be_combined: expected=REJECT observed=REJECT")

        expect_fail(root, "draw_before_attempt_start",
                    joined(stages(), build(active=False, start_at=22_000), [replay_row()]),
                    log_lines([draw("a1", 0, 21_000), draw("a1", 1, 30_000)]),
                    ["Draw precedes its attempt start"])
        print("draw_before_attempt_start: expected=REJECT observed=REJECT")

        expect_fail(root, "same_chunk_twice",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000), draw("a1", 0, 30_000)]),
                    ["Two draws repeat one chunk index"])
        print("same_chunk_twice: expected=REJECT observed=REJECT")

        # 第二张落在 end 之后：合法，只是不计入；计入的那组不足两张才拒。
        expect_fail(root, "draw-after-end",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000), draw("a1", 1, 99_000)]),
                    ["Fewer than two counted live draws in one attempt"])
        print("draw-after-end: expected=REJECT observed=REJECT (only one draw before end)")

        expect_fail(root, "all-draws-after-end",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 80_000), draw("a1", 1, 90_000)]),
                    ["Every draw happened after turn/end"])
        print("all-draws-after-end: expected=REJECT observed=REJECT")

        foreign_turn = build()
        foreign_turn[0] = snapshot(active_turn=2)
        expect_fail(root, "snapshot_active_attempt_of_another_turn",
                    joined(stages(), foreign_turn, [replay_row()]),
                    log_lines(two_draws),
                    ["Text delta from an attempt that never started"])
        print("snapshot_active_attempt_of_another_turn: expected=REJECT observed=REJECT")

        before_cut = [snapshot(baseline=5), chunk(4, "History duplicate", 18_000),
                      chunk(5, "Reading", 19_000)] + build()[3:]
        expect_fail(root, "delta-before-cut",
                    joined(stages(), before_cut, [replay_row()]),
                    log_lines([draw("a1", 5, 20_000, characters=7)]),
                    ["before the replay cut"])

        expect_fail(root, "tool-row-growth-only",
                    joined(stages(), build(), [replay_row()]),
                    log_lines([draw("a1", 0, 20_000, characters=7),
                               draw("a1", 1, 30_000, characters=7)]),
                    ["comes from an earlier chunk than its index"])

        expect_fail(root, "snapshot-only",
                    joined(stages(), [snapshot()], [replay_row()]),
                    log_lines([], text_deltas=None),
                    ["Turn did not complete", "Missing actual file read"])
    print("Offline live-evidence self-check passed")


if __name__ == "__main__":
    main()
