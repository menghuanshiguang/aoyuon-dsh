#!/usr/bin/env python3
"""把一份真 artifact 变成 docs/12 的固定回归用例（合成的哈希只用于测检查器）。

用法:
    python3 tools/acceptance/make_fixtures.py <artifact 目录> <输出目录>

生成:
    ok/       全部绘制 + 正确 assistantTextSha256       期望 PASS
    three/    只留最后 attempt 的首张、倒数第二张、末张   期望 A-red-5
    tamper/   ok 但把一张的哈希改错                       期望 A-red-3
    length/   ok 但把一张的 assistantCharacters 减 1       期望 A-red-4
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import digest_core  # noqa: E402

LINE = re.compile(r"(AoyuonLive\(\s*\d+\)):\s*DRAW (\{.*\})")
FIELD = "assistantTextSha256"


def rewrite(source_log, rows, out_dir, keep_indices=None, keep_attempt=None, tamper=False, shorten=False):
    order, pieces, ended_at, turn = digest_core.build_timeline(rows)
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "turn.ndjson").write_text(
        "\n".join(json.dumps(row, ensure_ascii=False) for row in rows) + "\n", encoding="utf-8")
    kept = 0
    lines = []
    for line in source_log.read_text(encoding="utf-8", errors="replace").splitlines():
        match = LINE.search(line)
        if not match:
            lines.append(line)
            continue
        draw = json.loads(match.group(2))
        if keep_indices is not None and (draw.get("attemptId") != keep_attempt
                                         or draw.get("index") not in keep_indices):
            continue
        text = digest_core.screen_text(order, pieces, draw["attemptId"], draw["index"])
        draw[FIELD] = digest_core.sha256_hex(text)
        draw["assistantCharacters"] = len(text)
        if shorten and kept == 0:
            # 造 A-red-4 而不是 A-red-2：取 index-1 那个**真实前缀**的长度，
            # 长度本身是合法前缀（A-red-2 不响），但与本帧 index 矛盾（A-red-4 响）
            prev = digest_core.screen_text(order, pieces, draw["attemptId"], max(0, draw["index"] - 1))
            draw["assistantCharacters"] = len(prev)
        if tamper and kept == 0:
            draw[FIELD] = "0" * 64
        kept += 1
        lines.append(f"{match.group(1)}: DRAW {json.dumps(draw, ensure_ascii=False)}")
    (out_dir / "android.log").write_text("\n".join(lines) + "\n", encoding="utf-8")
    return kept


def main(argv):
    if len(argv) != 3:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    artifact = Path(argv[1])
    target = Path(argv[2])
    rows = digest_core.load_rows(artifact / "turn.ndjson")
    log = artifact / "android.log"

    draws = digest_core.load_draws(log)
    last_attempt = draws[-1]["attemptId"] if draws else None
    same = [d for d in draws if d["attemptId"] == last_attempt]
    if len(same) >= 3:
        keep = {same[0]["index"], same[-2]["index"], same[-1]["index"]}
    else:
        keep = {d["index"] for d in same}

    print("ok     ", rewrite(log, rows, target / "ok"), "draws")
    print("three  ", rewrite(log, rows, target / "three", keep_indices=keep,
                            keep_attempt=last_attempt), "draws")
    print("tamper ", rewrite(log, rows, target / "tamper", tamper=True), "draws")
    print("length ", rewrite(log, rows, target / "length", shorten=True), "draws")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
