#!/usr/bin/env python3
"""Verify that the :ui session page really read its rows from the local engine through :domain.

Every value is parsed out of a file the emulator job produced; none is asserted from a template.
A green verdict needs all of:

  marker    one ``AoyuonUi: UI_DOMAIN`` line with the source, row count, created id and contract
  traces    the ``AoyuonUiDomain: DOMAIN`` lines the catalog emitted from inside :domain
  source    that marker names io.aoyuon.dsh.domain.EngineSessionCatalog
  contract  the marker's hash equals protocol.json's descriptorHash (the engine's own answer)
  onscreen  the same session id and title appear in the uiautomator hierarchy
  screen    the screenshot is a real, non-trivial PNG
  anchored  that id is in the engine's own state, or session/list returned it

The counter-proof runs this with --expect red so a swapped-in fixture catalog must be caught.
"""

import argparse
import json
import re
import struct
import sys
from pathlib import Path

MARKER = re.compile(
    r"AoyuonUi[^:\n]*:\s*UI_DOMAIN source=(?P<source>\S+) rows=(?P<rows>\d+) "
    r"listed=(?P<listed>\d+) created=(?P<created>\S+) contract=(?P<contract>\S+)"
)
TRACE = r"AoyuonUiDomain[^:\n]*:\s*DOMAIN {0}"
IDENTIFIER = re.compile(r"[A-Za-z0-9_-]{6,64}")
HASH = re.compile(r"[0-9a-f]{64}")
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


def png_dimensions(payload):
    require(payload[:8] == b"\x89PNG\r\n\x1a\n", "UI_DOMAIN_SCREEN_BLANK", "no PNG signature")
    require(payload[12:16] == b"IHDR", "UI_DOMAIN_SCREEN_BLANK", "no IHDR chunk")
    width, height = struct.unpack(">II", payload[16:24])
    require(width >= 400 and height >= 400, "UI_DOMAIN_SCREEN_BLANK", f"tiny frame {width}x{height}")
    require(len(payload) >= 20_000, "UI_DOMAIN_SCREEN_BLANK", f"only {len(payload)} bytes")
    return width, height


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
    facts["frame"] = png_dimensions(screenshot.read_bytes())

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
        f"engine_state={facts['engine_state_hit']} frame={facts['frame'][0]}x{facts['frame'][1]}"
    )
    if arguments.expect == "red":
        print(f"UI_DOMAIN_WRONG_GREEN: the fixture catalog was expected to be caught, it was not")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
