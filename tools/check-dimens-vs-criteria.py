#!/usr/bin/env python3
"""D-red-8 (`docs/14 §3.2`): the criteria table is the only source, and the code must equal it.

Why this is not detekt: until v1.6 the value sets lived as three Kotlin constants inside
`AoyuonDimensValues`, so the rule compared the code with a *copy* of the table. Two copies drift —
and they had already drifted once (document said seven sizes, code and rule both said six, the gate
stayed green). This script reads the table itself, so there is one place a number can come from.

Why this is not "text scraping pretending to be parsing": the format is a contract, not a guess.

  * the section is the first heading matching `3.2`;
  * inside it, the first Markdown table whose header contains a `值集` column;
  * every data row names its bucket in a code span in the first cell, and carries **exactly one**
    code span in the second cell, of the form `{4, 8, 12, 16, 24, 32, 48}`;
  * anything else — a missing file, a missing heading, a missing column, a row without a code span,
    a row with two, a value that is not an integer, a fourth bucket — is `criteria table
    unreadable` and exit 1. It never falls back to "no table, so nothing to check".

Usage:
    check-dimens-vs-criteria.py [--criteria PATH] [--dimens PATH]

Exit: 0 when all three containers equal the table, 1 otherwise.
"""

from __future__ import annotations

import argparse
import re
import sys

BUCKETS = ("Spacing", "Radius", "Size")

HEADING = re.compile(r"^#{2,4}\s*3\.2\b")
CODE_SPAN = re.compile(r"`([^`]*)`")
BRACED = re.compile(r"^\{\s*(\d+(?:\s*,\s*\d+)*)\s*\}$")


def unreadable(reason: str) -> "NoReturn":  # type: ignore[name-defined]
    print(f"DIMENS_VS_CRITERIA unreadable: {reason}")
    raise SystemExit(1)


def read_criteria(path: str) -> dict[str, set[int]]:
    try:
        with open(path, encoding="utf-8") as handle:
            lines = handle.read().splitlines()
    except OSError as error:
        unreadable(f"cannot read {path}: {error}")

    start = next((i for i, line in enumerate(lines) if HEADING.match(line)), None)
    if start is None:
        unreadable(f"no §3.2 heading in {path}")

    header = None
    for i in range(start, min(start + 80, len(lines))):
        if lines[i].lstrip().startswith("|") and "值集" in lines[i]:
            header = i
            break
    if header is None:
        unreadable(f"no table with a 值集 column under §3.2 in {path}")

    table: dict[str, set[int]] = {}
    for line in lines[header + 2:]:
        if not line.lstrip().startswith("|"):
            break
        cells = [cell.strip() for cell in line.strip().strip("|").split("|")]
        if len(cells) < 2:
            unreadable(f"a table row has {len(cells)} column(s): {line!r}")

        names = CODE_SPAN.findall(cells[0])
        if len(names) != 1:
            unreadable(f"bucket cell must carry exactly one code span: {cells[0]!r}")
        bucket = names[0].strip()
        if bucket not in BUCKETS:
            unreadable(f"unknown bucket {bucket!r}; the script knows {list(BUCKETS)}")

        spans = CODE_SPAN.findall(cells[1])
        if len(spans) != 1:
            unreadable(
                f"{bucket} value cell must carry exactly one code span, found {len(spans)}: "
                f"{cells[1]!r}"
            )
        matched = BRACED.match(spans[0].strip())
        if not matched:
            unreadable(f"{bucket} value cell is not a braced integer set: {spans[0]!r}")
        values = {int(part) for part in matched.group(1).split(",")}
        if not values:
            unreadable(f"{bucket} value set is empty")
        if bucket in table:
            unreadable(f"bucket {bucket} appears twice in the table")
        table[bucket] = values

    missing = [bucket for bucket in BUCKETS if bucket not in table]
    if missing:
        unreadable(f"the table has no row for {missing}")
    return table


def object_body(text: str, name: str) -> str | None:
    match = re.search(r"object\s+" + name + r"\s*\{", text)
    if match is None:
        return None
    depth = 1
    i = match.end()
    while i < len(text) and depth:
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
        i += 1
    if depth:
        return None
    return text[match.end():i - 1]


def read_code(path: str) -> dict[str, set[int]]:
    try:
        with open(path, encoding="utf-8") as handle:
            text = handle.read()
    except OSError as error:
        unreadable(f"cannot read {path}: {error}")

    found: dict[str, set[int]] = {}
    for bucket in BUCKETS:
        body = object_body(text, bucket)
        if body is None:
            unreadable(f"no `object {bucket}` in {path}")
        values = {
            int(float(number))
            for number in re.findall(r"=\s*(\d+(?:\.\d+)?)\.dp\b", body)
        }
        found[bucket] = values
    return found


def describe(values: set[int]) -> str:
    return "[" + ", ".join(str(value) for value in sorted(values)) + "]"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--criteria", default="docs/14-M3判据.md")
    parser.add_argument(
        "--dimens",
        default="designsystem/src/main/java/io/aoyuon/dsh/designsystem/Dimens.kt",
    )
    args = parser.parse_args()

    criteria = read_criteria(args.criteria)
    code = read_code(args.dimens)

    drifted = False
    for bucket in BUCKETS:
        only_doc = criteria[bucket] - code[bucket]
        only_code = code[bucket] - criteria[bucket]
        if only_doc or only_code:
            drifted = True
            detail = []
            if only_doc:
                detail.append(f"in the table but not in code {describe(only_doc)}")
            if only_code:
                detail.append(f"in code but not in the table {describe(only_code)}")
            print(
                f"DIMENS_VS_CRITERIA mismatch {bucket}: "
                f"table={describe(criteria[bucket])} code={describe(code[bucket])} "
                f"—— {'; '.join(detail)}"
            )

    if drifted:
        return 1

    print(
        "DIMENS_VS_CRITERIA "
        + " ".join(f"{bucket.lower()}={describe(criteria[bucket])}" for bucket in BUCKETS)
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
