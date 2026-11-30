#!/usr/bin/env bash
# docs/14 §3.3 (v1.2), D-red-3: prove the spacing gate is active *and* able to fail, in one
# transcript, so the exit codes sit next to each other instead of on trust.
#
# Run 0 is not a detekt run: `tools/check-dimens-vs-criteria.py` compares the three containers with
# the `§3.2` table in `docs/14`, which is D-red-8 and needs no compiler. Then seven detekt runs:
#   1  clean tree                                     -> exit 0
#   2  a stray `padding(10.dp)` in :designsystem      -> exit≠0, AoyuonLiteralDp
#   3  probe removed                                  -> exit 0
#   4  `44.dp` smuggled into AoyuonDimens.Size        -> exit≠0, DIMENS_VS_CRITERIA mismatch
#   5  Dimens.kt restored                             -> exit 0
#   6  `height(AoyuonDimens.Spacing.md)` — a gap in a size slot -> exit≠0, AoyuonDimensNamespace
#   7  probe removed                                  -> exit 0, SPACING_GATE_GREEN_RESTORED
#
# A failed green phase stops the transcript with SPACING_GATE_ABORTED <where>: once the tree cannot
# be shown green, the red phases below it would report the environment (a package server answering
# 429), not the rule, and seven probes times three retries is longer than the job's timeout.
#
# Phase 6 is the v1.2 addition (D-red-7). Without it the sets could still be crossed: 24 is a legal
# spacing and a legal radius, so only the call site tells them apart.
set -uo pipefail

probe=designsystem/src/main/java/io/aoyuon/dsh/designsystem/SpacingGateProbe.kt
dimens=designsystem/src/main/java/io/aoyuon/dsh/designsystem/Dimens.kt
fail=0

cleanup() {
    rm -f "$probe"
    git checkout -- "$dimens" 2>/dev/null || true
}
trap cleanup EXIT

run_detekt() {
    bash tools/retry-on-429.sh gradle --no-daemon --console=plain \
        :designsystem:detekt :ui:detekt 2>&1
}

expect_green() {
    local label=$1 out code
    out=$(run_detekt)
    code=$?
    printf '%s\n' "$out" | tail -8
    echo "$label exit=$code"
    if [ "$code" -ne 0 ]; then
        echo "SPACING_GATE_BROKEN $label expected a green run and did not get one"
        fail=1
    fi
}

expect_red_on() {
    local label=$1 rule=$2 out code
    out=$(run_detekt)
    code=$?
    printf '%s\n' "$out" | grep -E "$rule|spacing bypasses|literal dp found|dimens drifted" | head -4
    echo "$label exit=$code rule=$rule"
    if [ "$code" -eq 0 ] || ! printf '%s\n' "$out" | grep -q "$rule"; then
        echo "SPACING_GATE_BROKEN $label did not turn the gate red on $rule"
        fail=1
    fi
}

die_if_baseline_broken() {
    # A green restore is the premise of every red phase after it: if the tree cannot be shown green,
    # a red run proves nothing about the rule and everything about the environment (a package server
    # returning 429, a missing SDK). Running the remaining probes would only repeat that failure and
    # burn the job timeout, so the transcript stops here and says why.
    if [ "$fail" -ne 0 ]; then
        echo "SPACING_GATE_ABORTED $1"
        exit 1
    fi
}

echo "=== 0/7 the token table against docs/14 §3.2, before any gradle ==="
# D-red-8 needs no compiler: it compares three sets of integers. Running it first means a drifted
# table is known in a second, instead of after a nine-minute build, and it cannot be skipped by a
# package server answering 429 (run 46428854761 published 82 lines with zero SPACING_GATE markers
# because the gate sat behind a failing build).
#
# CRITERIA_FILE is set by CI to the copy fetched from the `m3-criteria` branch: the copy committed
# on a code branch drifts (the one on m3-device was still v1.1, 357 lines, and has no such table at
# all), and comparing against a stale table is the same two-copies failure the script exists to end.
criteria="${CRITERIA_FILE:-docs/14-M3判据.md}"
python3 tools/check-dimens-vs-criteria.py --criteria "$criteria"
code=$?
echo "SPACING_GATE_CRITERIA exit=$code criteria=$criteria"
if [ "$code" -ne 0 ]; then
    echo "SPACING_GATE_ABORTED token-table"
    exit 1
fi

echo "=== 1/7 clean tree, expected green ==="
expect_green SPACING_GATE_BASELINE
die_if_baseline_broken baseline

echo "=== 2/7 inject a literal dp, expected red on AoyuonLiteralDp ==="
cat >"$probe" <<'KT'
package io.aoyuon.dsh.designsystem

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun spacingGateProbe(modifier: Modifier): Modifier = modifier.padding(10.dp)
KT
expect_red_on SPACING_GATE_PROVEN_RED AoyuonLiteralDp
rm -f "$probe"

echo "=== 3/7 probe removed, expected green ==="
expect_green SPACING_GATE_RESTORED
die_if_baseline_broken probe-not-removed

echo "=== 4/7 a value the table does not have, expected red on check-dimens-vs-criteria ==="
# `docs/14` v1.7 D-red-8: a green run does not prove the checker can fail. 44 is a real design number
# that the table rejects (44 is an iOS touch constant), and it goes into Size rather than Spacing so
# that only the checker can notice it: AoyuonLiteralDp does not fire inside Dimens.kt, and the rule
# that used to hold a second copy of the table is retired in v1.6. That is what makes this red
# attributable to the checker and to nothing else.
python3 - "$dimens" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
needle = "    object Size {\n"
assert needle in text, "AoyuonDimens.Size not found"
open(path, "w").write(text.replace(needle, needle + "        val drifted = 44.dp\n", 1))
PY
python3 tools/check-dimens-vs-criteria.py --criteria "$criteria"
code=$?
echo "SPACING_GATE_DIMENS_PROVEN_RED exit=$code criteria=$criteria"
if [ "$code" -eq 0 ]; then
    echo "SPACING_GATE_BROKEN SPACING_GATE_DIMENS_PROVEN_RED the checker stayed green on a drifted value"
    fail=1
fi
git checkout -- "$dimens"

echo "=== 5/7 Dimens restored, expected green ==="
python3 tools/check-dimens-vs-criteria.py --criteria "$criteria"
code=$?
echo "SPACING_GATE_DIMENS_RESTORED exit=$code"
if [ "$code" -ne 0 ]; then
    echo "SPACING_GATE_BROKEN SPACING_GATE_DIMENS_RESTORED the checker did not come back green"
    fail=1
fi
die_if_baseline_broken dimens-not-restored

echo "=== 6/7 a spacing token in a size slot, expected red on AoyuonDimensNamespace ==="
cat >"$probe" <<'KT'
package io.aoyuon.dsh.designsystem

import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier

internal fun spacingGateProbe(modifier: Modifier): Modifier =
    modifier.height(AoyuonDimens.Spacing.md)
KT
expect_red_on SPACING_GATE_NAMESPACE_PROVEN_RED AoyuonDimensNamespace
rm -f "$probe"

echo "=== 7/7 probe removed, expected green ==="
expect_green SPACING_GATE_GREEN_RESTORED
die_if_baseline_broken final-restore

exit "$fail"
