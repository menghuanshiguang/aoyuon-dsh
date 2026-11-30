#!/usr/bin/env python3
"""Verify that the :ui session page really read its rows from the local engine through :domain.

Every value is parsed out of a file the emulator job produced; none is asserted from a template.
A green verdict needs all of:

  marker    one ``AoyuonUi: UI_DOMAIN`` line with the source, row count, created id and contract
  traces    the ``AoyuonUiDomain: DOMAIN`` lines the catalog emitted from inside :domain
  source    that marker names io.aoyuon.dsh.domain.EngineSessionCatalog
  contract  the marker's hash equals protocol.json's descriptorHash (the engine's own answer)
  onscreen  the same session id and title appear in the uiautomator hierarchy
  screen    the screenshot decodes, fills a phone-sized frame and is not one flat colour
  anchored  that id is in the engine's own state, or session/list returned it

The counter-proof runs this with --expect red so a swapped-in fixture catalog must be caught.
"""

import argparse
import json
import re
import struct
import sys
import zlib
from pathlib import Path

MARKER = re.compile(
    r"AoyuonUi[^:\n]*:\s*UI_DOMAIN source=(?P<source>\S+) rows=(?P<rows>\d+) "
    r"listed=(?P<listed>\d+) created=(?P<created>\S+) contract=(?P<contract>\S+)"
)
TRACE = r"AoyuonUiDomain[^:\n]*:\s*DOMAIN {0}"
IDENTIFIER = re.compile(r"[A-Za-z0-9_-]{6,64}")
HASH = re.compile("[0-9a-f]{64}")
TITLE = "本机引擎会话"
DOMAIN = "io.aoyuon.dsh.domain.EngineSessionCatalog"


class Red(Exception):
    def __init__(self, code, detail):
        super().__init__(f"{code} {detail}")
        self.code = code
        self.detail = detail


def require(condition, code, detail):
    if not condition:
        raise Red(code, detail)


def decode_png(payload):
    """Minimal decoder for the screenshots screencap writes: 8-bit RGB or RGBA, filters 0-4."""
    require(payload[:8] == b"\x89PNG\r\n\x1a\n", "UI_DOMAIN_SCREEN_BLANK", "no PNG signature")
    position = 8
    header = None
    compressed = bytearray()
    while position + 8 <= len(payload):
        length = struct.unpack(">I", payload[position:position + 4])[0]
        tag = payload[position + 4:position + 8]
        body = payload[position + 8:position + 8 + length]
        position += 12 + length
        if tag == b"IHDR":
            header = struct.unpack(">IIBBBBB", body)
        elif tag == b"IDAT":
            compressed.extend(body)
        elif tag == b"IEND":
            break
    require(header is not None, "UI_DOMAIN_SCREEN_BLANK", "no IHDR chunk")
    width, height, bits, colour, _, _, interlace = header
    require(bits == 8 and colour in (2, 6) and interlace == 0,
            "UI_DOMAIN_SCREEN_BLANK", f"unsupported PNG {bits}bit colour={colour} interlace={interlace}")

    channels = 3 if colour == 2 else 4
    stride = width * channels
    raw = zlib.decompress(bytes(compressed))
    require(len(raw) >= (stride + 1) * height, "UI_DOMAIN_SCREEN_BLANK", "truncated pixel data")

    rows = []
    previous = bytearray(stride)
    offset = 0
    for _ in range(height):
        kind = raw[offset]
        offset += 1
        line = bytearray(raw[offset:offset + stride])
        offset += stride
        if kind == 1:
            for index in range(channels, stride):
                line[index] = (line[index] + line[index - channels]) & 0xFF
        elif kind == 2:
            for index in range(stride):
                line[index] = (line[index] + previous[index]) & 0xFF
        elif kind == 3:
            for index in range(stride):
                left = line[index - channels] if index >= channels else 0
                line[index] = (line[index] + ((left + previous[index]) >> 1)) & 0xFF
        elif kind == 4:
            for index in range(stride):
                left = line[index - channels] if index >= channels else 0
                above = previous[index]
                corner = previous[index - channels] if index >= channels else 0
                estimate = left + above - corner
                da, db, dc = abs(estimate - left), abs(estimate - above), abs(estimate - corner)
                predictor = left if (da <= db and da <= dc) else (above if db <= dc else corner)
                line[index] = (line[index] + predictor) & 0xFF
        elif kind != 0:
            raise Red("UI_DOMAIN_SCREEN_BLANK", f"unknown PNG filter {kind}")
        rows.append(line)
        previous = line
    return width, height, channels, rows


def screen_facts(payload):
    width, height, channels, rows = decode_png(payload)
    require(width >= 400 and height >= 400, "UI_DOMAIN_SCREEN_BLANK", f"tiny frame {width}x{height}")

    def pixel(x, y):
        base = x * channels
        return tuple(rows[y][base:base + channels])

    corner = pixel(0, 0)
    colours = set()
    sampled = 0
    different = 0
    for y in range(0, height, 16):
        for x in range(0, width, 16):
            value = pixel(x, y)
            colours.add(value)
            sampled += 1
            if value != corner:
                different += 1
    share = different / max(sampled, 1)
    # A real Compose page is mostly one background colour, so the bar is "not a single flat frame",
    # not "colourful". Proving the row is on screen is the uiautomator check; this one proves the
    # screen was drawn at phone size instead of a black or uniform frame.
    require(len(colours) >= 2, "UI_DOMAIN_SCREEN_BLANK",
            f"one flat colour across a {width}x{height} frame")
    require(share >= 0.001, "UI_DOMAIN_SCREEN_BLANK",
            f"{share:.4f} of the sampled frame differs from the corner pixel; looks blank")
    return width, height, len(colours), share


def verify(directory, protocol_path):
    facts = {}

    log_path = Path(directory) / "android-ui.log"
    require(log_path.is_file() and log_path.stat().st_size > 0,
            "UI_DOMAIN_LOG_MISSING", f"{log_path} missing or empty")
    log = log_path.read_text(errors="replace")

    matches = list(MARKER.finditer(log))
    require(len(matches) == 1, "UI_DOMAIN_MARKER_MISSING", f"{len(matches)} UI_DOMAIN lines in logcat")
    marker = matches[0].groupdict()
    facts["rows"] = int(marker["rows"])
    facts["listed"] = int(marker["listed"])
    facts["created"] = marker["created"]
    facts["contract"] = marker["contract"]
    facts["source"] = marker["source"]

    # The trace lines come from the catalog's own callback, which only :domain runs.
    for fragment in (
        "call=session/create",
        f"created={facts['created']}",
        "call=session/list",
        f"contract={facts['contract']}",
    ):
        require(re.search(TRACE.format(re.escape(fragment)), log),
                "UI_DOMAIN_TRACE_MISSING", f"missing trace line: DOMAIN {fragment}")
    listed_contains = re.search(
        r"AoyuonUiDomain[^:\n]*:\s*DOMAIN session/list rows=\d+ containsCreated=(\w+)", log
    )
    facts["listed_contains_created"] = bool(listed_contains) and listed_contains.group(1) == "true"

    require(facts["source"] == DOMAIN, "UI_DOMAIN_SOURCE_MISMATCH", f"source={facts['source']}")
    require(bool(IDENTIFIER.fullmatch(facts["created"])), "UI_DOMAIN_VALUE_MISSING",
            f"created={facts['created']!r} is not an identifier")
    require(facts["rows"] >= 1, "UI_DOMAIN_VALUE_MISSING", f"rows={facts['rows']}")

    descriptor = json.loads(Path(protocol_path).read_text())["descriptorHash"]
    require(bool(HASH.fullmatch(facts["contract"])), "UI_DOMAIN_CONTRACT_MISMATCH",
            f"contract={facts['contract']!r} is not a sha256")
    require(facts["contract"] == descriptor, "UI_DOMAIN_CONTRACT_MISMATCH",
            f"contract={facts['contract']} != protocol.json {descriptor}")

    hierarchy_path = Path(directory) / "ui-hierarchy.xml"
    require(hierarchy_path.is_file(), "UI_DOMAIN_NOT_ON_SCREEN", "no ui-hierarchy.xml")
    hierarchy = hierarchy_path.read_text(errors="replace")
    require(facts["created"] in hierarchy, "UI_DOMAIN_NOT_ON_SCREEN",
            f"{facts['created']} is not in the uiautomator hierarchy")
    require(TITLE in hierarchy, "UI_DOMAIN_NOT_ON_SCREEN", f"row title {TITLE!r} is not on screen")

    screenshot = Path(directory) / "ui-screenshot.png"
    require(screenshot.is_file(), "UI_DOMAIN_SCREEN_BLANK", "no screenshot")
    width, height, colours, share = screen_facts(screenshot.read_bytes())
    facts["frame"] = (width, height)
    facts["screen"] = f"{width}x{height} colours={colours} varied={share:.3f}"

    state_path = Path(directory) / "engine-state.txt"
    state = state_path.read_text(errors="replace") if state_path.is_file() else ""
    anchored = facts["listed_contains_created"] or facts["created"] in state
    facts["anchor"] = "session-list" if facts["listed_contains_created"] else "engine-state"
    require(anchored, "UI_DOMAIN_NOT_ANCHORED",
            f"{facts['created']} is neither in session/list nor in files/engine-state")
    facts["engine_state_hit"] = facts["created"] in state
    return facts


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", required=True, help="directory with the captured evidence")
    parser.add_argument("--protocol", default="protocol.json")
    parser.add_argument("--expect", choices=["ok", "red"], default="ok")
    parser.add_argument("--reason", default="", help="the exact red code the counter-proof must produce")
    arguments = parser.parse_args()

    try:
        facts = verify(arguments.dir, arguments.protocol)
    except Red as red:
        print(f"UI_DOMAIN_EVIDENCE red {red.code} {red.detail}")
        if arguments.expect == "red":
            if red.code == arguments.reason:
                print(f"UI_DOMAIN_COUNTER_PROOF ok reason={red.code}")
                return 0
            print(f"UI_DOMAIN_WRONG_RED: expected {arguments.reason} but got {red.code}")
            return 1
        return 1

    print(
        f"UI_DOMAIN_EVIDENCE ok session={facts['created']} rows={facts['rows']} listed={facts['listed']} "
        f"contract={facts['contract']} anchor={facts['anchor']} "
        f"engine_state={facts['engine_state_hit']} screen={facts['screen']}"
    )
    if arguments.expect == "red":
        print("UI_DOMAIN_WRONG_GREEN: the fixture catalog was expected to be caught, it was not")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
