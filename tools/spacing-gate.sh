#!/usr/bin/env bash
# docs/14 §3.3, D-red-3: prove the spacing gate is active *and* able to fail.
#
# Five detekt runs, one transcript, so the two exit codes sit next to each other and nobody has to
# take "the rule is enabled" on trust:
#
#   1  clean tree                                  -> exit 0   SPACING_GATE_BASELINE
#   2  a stray `padding(10.dp)` in :designsystem   -> exit≠0 with AoyuonLiteralDp
#                                                              SPACING_GATE_PROVEN_RED
#   3  probe removed                               -> exit 0   SPACING_GATE_RESTORED
#   4  `10.dp` smuggled into AoyuonDimens.Spacing  -> exit≠0 with AoyuonDimensValues
#                                                              SPACING_GATE_DIMENS_PROVEN_RED
#   5  Dimens.kt restored                          -> exit 0   SPACING_GATE_GREEN_RESTORED
#
# Step 4 matters as much as step 2: a rule that only bans literals cannot notice an eighth spacing
# step added *inside* the token object, which is exactly what D-red-4 exists for.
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

echo "=== 1/5 clean tree, expected green ==="
out=$(run_detekt)
code=$?
printf '%s\n' "$out" | tail -15
echo "SPACING_GATE_BASELINE exit=$code"
if [ "$code" -ne 0 ]; then
    echo "SPACING_GATE_BROKEN the clean tree is not green, so the gate reports something else than a spacing violation"
    fail=1
fi

echo "=== 2/5 inject a stray literal dp, expected red ==="
cat >"$probe" <<'KT'
package io.aoyuon.dsh.designsystem

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun spacingGateProbe(modifier: Modifier): Modifier = modifier.padding(10.dp)
KT
out=$(run_detekt)
code=$?
printf '%s\n' "$out" | grep -E "AoyuonLiteralDp|literal dp found" | head -5
echo "SPACING_GATE_PROVEN_RED exit=$code"
if [ "$code" -eq 0 ] || ! printf '%s\n' "$out" | grep -q "AoyuonLiteralDp"; then
    echo "SPACING_GATE_BROKEN an injected padding(10.dp) did not turn the gate red"
    fail=1
fi
rm -f "$probe"

echo "=== 3/5 probe removed, expected green again ==="
out=$(run_detekt)
code=$?
printf '%s\n' "$out" | tail -5
echo "SPACING_GATE_RESTORED exit=$code"
if [ "$code" -ne 0 ]; then
    echo "SPACING_GATE_BROKEN removing the violation did not restore green"
    fail=1
fi

echo "=== 4/5 add an eighth spacing step inside AoyuonDimens, expected red ==="
python3 - "$dimens" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
needle = "    object Spacing {\n"
assert needle in text, "AoyuonDimens.Spacing not found"
open(path, "w").write(text.replace(needle, needle + "        val drifted = 10.dp\n", 1))
PY
out=$(run_detekt)
code=$?
printf '%s\n' "$out" | grep -E "AoyuonDimensValues|dimens drifted" | head -5
echo "SPACING_GATE_DIMENS_PROVEN_RED exit=$code"
if [ "$code" -eq 0 ] || ! printf '%s\n' "$out" | grep -q "AoyuonDimensValues"; then
    echo "SPACING_GATE_BROKEN an eighth spacing value did not turn the gate red"
    fail=1
fi
git checkout -- "$dimens"

echo "=== 5/5 restored, expected green ==="
out=$(run_detekt)
code=$?
printf '%s\n' "$out" | tail -5
echo "SPACING_GATE_GREEN_RESTORED exit=$code"
if [ "$code" -ne 0 ]; then
    echo "SPACING_GATE_BROKEN the restored tree is not green"
    fail=1
fi

exit "$fail"
