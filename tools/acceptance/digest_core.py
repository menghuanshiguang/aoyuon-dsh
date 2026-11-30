"""重建 DRAW 那一刻屏幕上那段正文，并按 docs/12 A.2 取 sha256。

口径（docs/12 冻结的那几条，加上 2026-11-30 从真 artifact 读出来的两条）：
  - 正文 = entries 中所有 AssistantText 文本，按 entries 顺序、**无分隔符**拼接
  - UTF-8 字节取 SHA-256，小写 hex
  - 跨 attempt 包含更早 attempt 的已提交正文
  - 取值时机 = onDraw 那一刻的屏幕内容，**由 DRAW 记录自己的 `index` 决定**
    （`index` = 本 attempt 已经渲染出来的 delta 序号；wire 上的帧会比 UI 跑得快，
     所以按 `atNanos` 截断会算多——2026-11-30 的 ARTIFACT 上按时间截断多算了 24 张）
  - 同一 attempt 内同一个 wire `index` 重复投递只算一次（重发不是新文本）
"""

from __future__ import annotations

import hashlib
import json
import re

DRAW_RE = re.compile(r"AoyuonLive\(\s*\d+\):\s*DRAW (\{.*\})")


def load_rows(path):
    return [json.loads(line) for line in open(path, encoding="utf-8").read().splitlines() if line.strip()]


def load_draws(path):
    draws = []
    for line in open(path, encoding="utf-8", errors="replace").read().splitlines():
        match = DRAW_RE.search(line)
        if match:
            draws.append(json.loads(match.group(1)))
    return draws


def build_timeline(rows):
    """返回 (order, pieces, ended_at, turn)。

    order  : attempt 首次出现的顺序
    pieces : {attempt: [delta 文本, ...]}，按首次到达顺序，重复的 wire index 只收一次
    """
    order = []
    pieces = {}
    seen = {}
    ended_at = None
    turn = None
    for row in rows:
        if row.get("kind") != "wire":
            continue
        value = json.loads(row["wire"])["value"]
        at = row.get("atNanos")
        if value.get("type") == "assistant-stream":
            frame = value.get("frame") or {}
            if frame.get("type") != "chunk":
                continue
            chunk = frame.get("chunk") or {}
            if chunk.get("type") != "text-delta":
                continue
            attempt = frame.get("attemptId")
            index = frame.get("index")
            text = chunk.get("text") or ""
            if attempt not in pieces:
                pieces[attempt] = []
                seen[attempt] = set()
                order.append(attempt)
            if index in seen[attempt]:
                continue
            seen[attempt].add(index)
            pieces[attempt].append(text)
        elif value.get("type") == "snapshot":
            for record in value.get("records") or []:
                event = record.get("event") or {}
                if event.get("type") == "turn/start":
                    turn = (event.get("data") or {}).get("turn")
        elif value.get("type") == "event":
            event = value.get("event") or {}
            if event.get("type") == "turn/start":
                turn = (event.get("data") or {}).get("turn")
            if event.get("type") == "turn/end":
                ended_at = at
    return order, pieces, ended_at, turn


def screen_text(order, pieces, attempt, index):
    """DRAW 那一刻的屏幕正文：更早的 attempt 全量，本 attempt 取前 index 条 delta。"""
    parts = []
    for name in order:
        if name == attempt:
            parts.append("".join(pieces[name][:index]))
            break
        parts.append("".join(pieces[name]))
    return "".join(parts)


def full_text(order, pieces):
    return "".join("".join(pieces[name]) for name in order)


def sha256_hex(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()
