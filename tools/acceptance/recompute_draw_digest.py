#!/usr/bin/env python3
"""验收员独立重算器：从 turn.ndjson 的 delta 重建正文，逐帧比对 DRAW 的 assistantTextSha256。

用法:
    python3 tools/acceptance/recompute_draw_digest.py <artifact 目录> [--floor 10] [--field assistantTextSha256]

判红六条按 docs/12 A.3，理由分开计数（A-red-1..6），任一命中即 exit 1。
"""

from __future__ import annotations

import math
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import digest_core  # noqa: E402

HEX64 = re.compile(r"^[0-9a-f]{64}$")


def main(argv):
    if len(argv) < 2:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    artifact = Path(argv[1])
    field = "assistantTextSha256"
    floor = 15  # 以百分比传入：15 表示 0.15
    args = list(argv[2:])
    while args:
        token = args.pop(0)
        if token == "--field" and args:
            field = args.pop(0)
        elif token == "--floor" and args:
            floor = int(args.pop(0))
        else:
            print(f"未知参数: {token}", file=sys.stderr)
            return 2

    rows = digest_core.load_rows(artifact / "turn.ndjson")
    draws = digest_core.load_draws(artifact / "android.log")
    events, deltas, ended_at, turn = digest_core.build_timeline(rows)
    total_deltas = sum(len(v) for v in deltas.values())
    full_text = digest_core.text_at(events, float("inf"))
    full_digest = digest_core.sha256_hex(full_text)

    red = {f"A-red-{n}": [] for n in range(1, 7)}
    counted = 0
    counted_by_attempt = {}
    for draw in draws:
        key = (draw.get("attemptId"), draw.get("index"))
        recorded = draw.get(field)
        before_end = ended_at is None or draw.get("atNanos") < ended_at
        if before_end:
            counted += 1
            counted_by_attempt[draw.get("attemptId")] = counted_by_attempt.get(draw.get("attemptId"), 0) + 1
        if not isinstance(recorded, str) or not HEX64.match(recorded):
            red["A-red-1"].append(key)
            continue
        if draw.get("index") not in deltas.get(draw.get("attemptId"), {}):
            red["A-red-2"].append(key)
            continue
        text = digest_core.text_at(events, draw.get("atNanos"))
        if len(text) != draw.get("assistantCharacters"):
            red["A-red-4"].append((key, len(text), draw.get("assistantCharacters")))
        if digest_core.sha256_hex(text) != recorded:
            red["A-red-3"].append(key)

    last_field = draws[-1].get(field) if draws else None
    if (isinstance(last_field, str) and HEX64.match(last_field)
            and last_field != full_digest):
        red["A-red-6"].append((draws[-1].get("attemptId"), draws[-1].get("index"),
                               draws[-1].get(field), full_digest))

    # A-red-5：per-attempt 比例下限 floor = max(2, ceil(deltas * ratio))
    ratio = floor / 100.0 if floor > 1 else floor
    floors = {}
    for attempt, per in deltas.items():
        floors[attempt] = max(2, math.ceil(len(per) * ratio))
        got = counted_by_attempt.get(attempt, 0)
        if got < floors[attempt]:
            red["A-red-5"].append((attempt, got, floors[attempt], len(per)))

    print(f"artifact={artifact}")
    print(f"turn={turn} deltas={total_deltas} chars={len(full_text)} draws={len(draws)} counted={counted}")
    print(f"A-red-5 floor = max(2, ceil(deltas*0.15)) per attempt: "
          f"{ {a[-2:]: v for a, v in floors.items()} }  counts: { {a[-2:]: v for a, v in counted_by_attempt.items()} }")
    print(f"full_sha256={full_digest}")
    total_red = 0
    for name in sorted(red):
        items = red[name]
        total_red += len(items)
        print(f"{name}: {len(items)}" + (f"  例: {items[:3]}" if items else ""))
    print()
    print(f"VERDICT {'通过' if total_red == 0 and draws else '不通过'}（命中 {total_red} 条）")
    return 0 if total_red == 0 and draws else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
