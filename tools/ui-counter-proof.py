#!/usr/bin/env python3
"""Swap the :ui -> :domain call for a fixture catalog, then put the file back.

The fixture keeps the marker's shape, the row shape and even the real descriptor hash, so no log
inspection can tell it apart: only a check that asks the engine whether the id exists can. That is
the point of the counter-proof.

    tools/ui-counter-proof.py inject    # rewrite the anchor line, write the debug fixture
    tools/ui-counter-proof.py restore   # git checkout the activity, delete the fixture
"""

import argparse
import json
import subprocess
import sys
from pathlib import Path

ACTIVITY = Path("ui/src/main/java/io/aoyuon/dsh/ui/SessionActivity.kt")
FIXTURE = Path("ui/src/debug/java/io/aoyuon/dsh/ui/GateCounterProofCatalog.kt")
ANCHOR = "val catalog: SessionCatalog = EngineSessionCatalog(connection, ::trace)"
REPLACEMENT = "val catalog: SessionCatalog = GateCounterProofCatalog"
FAKE_ID = "11111111-1111-4111-8111-111111111111"

FIXTURE_SOURCE = '''package io.aoyuon.dsh.ui

import io.aoyuon.dsh.domain.SessionCatalog
import io.aoyuon.dsh.domain.SessionCatalogReport
import io.aoyuon.dsh.domain.SessionSummary

/**
 * Injected by tools/ui-counter-proof.py for the CI counter-proof. Never committed, never in a real
 * build. It lies in the most convincing way available: a real-looking id and the real hash.
 */
object GateCounterProofCatalog : SessionCatalog {
    override fun load() = SessionCatalogReport(
        source = "io.aoyuon.dsh.ui.GateCounterProofCatalog",
        createdSessionId = "{identifier}",
        listedSessions = 1,
        listedContainsCreated = true,
        contractHash = "{contract}",
        rows = listOf(SessionSummary("engine:{identifier}", "本机引擎会话", "{identifier}")),
    )
}
'''


def descriptor_hash():
    return json.loads(Path("protocol.json").read_text())["descriptorHash"]


def inject():
    source = ACTIVITY.read_text()
    seen = source.count(ANCHOR)
    if seen != 1:
        raise SystemExit(f"ui-counter-proof: expected one anchor line, found {seen}")
    ACTIVITY.write_text(source.replace(ANCHOR, REPLACEMENT))
    FIXTURE.parent.mkdir(parents=True, exist_ok=True)
    # str.format cannot render a Kotlin template: every brace would read as a field. Replace instead.
    rendered = FIXTURE_SOURCE.replace("{identifier}", FAKE_ID).replace("{contract}", descriptor_hash())
    FIXTURE.write_text(rendered)
    print(f"ui-counter-proof: injected {FIXTURE} with id {FAKE_ID}")


def restore():
    subprocess.run(["git", "checkout", "--", str(ACTIVITY)], check=True)
    if FIXTURE.exists():
        FIXTURE.unlink()
    print(f"ui-counter-proof: restored {ACTIVITY} and removed {FIXTURE}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["inject", "restore"])
    arguments = parser.parse_args()
    try:
        inject() if arguments.action == "inject" else restore()
    except subprocess.CalledProcessError as error:
        raise SystemExit(f"ui-counter-proof: {error}") from None
