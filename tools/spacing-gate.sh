#!/usr/bin/env bash
# docs/14 §3.3 (v1.2), D-red-3: prove the spacing gate is active *and* able to fail, in one
# transcript, so the exit codes sit next to each other instead of on trust.
#
# Seven detekt runs:
#   1  clean tree                                     -> exit 0
#   2  a stray `padding(10.dp)` in :designsystem      -> exit≠0, AoyuonLiteralDp
#   3  probe removed                                  -> exit 0
#   4  `10.dp` smuggled into AoyuonDimens.Spacing     -> exit≠0, AoyuonDimensValues
#   5  Dimens.kt restored                             -> exit 0
#   6  `height(AoyuonDimens.Spacing.md)` — a gap in a size slot -> exit≠0, AoyuonDimensNamespace
#   7  probe removed                                  -> exit 0, SPACING_GATE_GREEN_RESTORED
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

echo "=== 1/7 clean tree, expected green ==="
expect_green SPACING_GATE_BASELINE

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

echo "=== 4/7 an eighth spacing value inside AoyuonDimens, expected red on AoyuonDimensValues ==="
python3 - "$dimens" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
needle = "    object Spacing {\n"
assert needle in text, "AoyuonDimens.Spacing not found"
open(path, "w").write(text.replace(needle, needle + "        val drifted = 10.dp\n", 1))
PY
expect_red_on SPACING_GATE_DIMENS_PROVEN_RED AoyuonDimensValues
git checkout -- "$dimens"

echo "=== 5/7 Dimens restored, expected green ==="
expect_green SPACING_GATE_DIMENS_RESTORED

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

exit "$fail"
