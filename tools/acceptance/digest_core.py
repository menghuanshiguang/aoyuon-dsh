"""重建 DRAW 时刻屏幕上那段正文，并按 docs/12 A.2 取 sha256。

口径（docs/12，冻结）：
  - 正文 = entries 中所有 AssistantText 的文本，按 entries 顺序、**无分隔符**拼接
  - UTF-8 字节取 SHA-256，小写 hex
  - 跨 attempt 包含更早 attempt 的已提交正文
  - 取值时机 = onDraw 那一刻的屏幕内容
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
    """把 wire 行摊成按到达顺序的事件；返回 (events, deltas, ended_at, turn)。"""
    events = []
    deltas = {}
    ended_at = None
    turn = None
    current = None
    step_to_attempt = {}
    for row in rows:
        if row.get("kind") != "wire":
            continue
        value = json.loads(row["wire"])["value"]
        at = row.get("atNanos")
        if value.get("type") == "assistant-stream":
            frame = value.get("frame") or {}
            kind = frame.get("type")
            attempt = frame.get("attemptId")
            if kind == "start":
                current = attempt
                if frame.get("step") is not None:
                    step_to_attempt[frame["step"]] = attempt
                events.append((at, "start", attempt, None))
            elif kind == "chunk":
                chunk = frame.get("chunk") or {}
                if chunk.get("type") != "text-delta":
                    continue
                index = frame.get("index")
                text = chunk.get("text") or ""
                deltas.setdefault(attempt, {})[index] = text
                events.append((at, "chunk", attempt, text))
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
            if event.get("type") == "assistant/message":
                data = event.get("data") or {}
                message = data.get("message") or {}
                body = "".join(block.get("text", "") for block in message.get("content") or [])
                attempt = step_to_attempt.get(data.get("step"), current)
                events.append((at, "commit", attempt, body))
    return events, deltas, ended_at, turn


def text_at(events, upto_nanos, initial=None):
    """重放到 upto_nanos（含）为止，返回按 entries 顺序拼接的正文。"""
    entries = dict(initial or {})
    for at, kind, attempt, text in events:
        if at is None or at > upto_nanos:
            break
        if kind == "chunk":
            entries[attempt] = entries.get(attempt, "") + text
        elif kind == "commit":
            if attempt is not None:
                entries[attempt] = text
    return "".join(entries.values())


def sha256_hex(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()
