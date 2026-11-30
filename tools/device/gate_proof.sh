#!/usr/bin/env bash
# Prove the allow-list bites, and once more that it does not bite everything.
#
# docs/14 §1.4: one deliberately off-whitelist call must come back `exit=2` with `DEVICE_CMD_DENIED`,
# and the run must carry the transcript. A gate that refuses *everything* would satisfy that, so a
# listed method is called too and has to get past the gate (it then stops on its own arguments or on
# the missing token, both of which are rc=1 and never `DEVICE_CMD_DENIED`).
#
#   bash tools/device/gate_proof.sh [evidence dir]
#
# With a directory, the two transcripts are written there as gate-denied.markers and
# gate-allowed.markers so the evidence branch carries them. Exit 0 only when both halves are right.
#
# The executor is never pointed at a phone here: the refusal happens before a socket is opened, and
# the second call has its token removed so that it too stops before dialling.

set -uo pipefail

directory=${1:-}
# $0 is the fallback because BASH_SOURCE is not set in every shell that runs this.
self=${BASH_SOURCE[0]:-$0}
here=$(cd -- "$(dirname -- "$self")" && pwd)
[ -n "$directory" ] && mkdir -p "$directory"

denied=$(python3 -u "$here/device_ctl.py" shell --command "reboot" 2>&1)
denied_code=$?
# The token is dropped on purpose: with one, this call would dial the phone and stop at auth, and
# the proof must hold without a phone and without a secret.
allowed=$(env -u DEVCTL_TOKEN python3 -u "$here/device_ctl.py" install --url "" --sha256 "" 2>&1)
allowed_code=$?

if [ -n "$directory" ]; then
    printf '%s\n' "$denied" >"$directory/gate-denied.markers"
    printf '%s\n' "$allowed" >"$directory/gate-allowed.markers"
fi

printf '%s\n' "$denied"
printf 'gate-denied exit=%s\n' "$denied_code"
printf '%s\n' "$allowed"
printf 'gate-allowed exit=%s\n' "$allowed_code"

broken=0
if [ "$denied_code" -ne 2 ] || ! printf '%s\n' "$denied" | grep -q 'DEVICE_CMD_DENIED'; then
    echo "DEVICE_GATE_PROOF_BROKEN off-whitelist method rc=$denied_code (expected 2 with DEVICE_CMD_DENIED)"
    broken=1
else
    echo "DEVICE_GATE_PROOF ok method=shell rc=2"
fi

# rc must be 1: either the token is missing or the empty URL is refused, both after the gate and
# before any socket. A 2 here would mean argparse or the gate refused it, either of which is wrong.
if printf '%s\n' "$allowed" | grep -q 'DEVICE_CMD_DENIED' || [ "$allowed_code" -ne 1 ]; then
    echo "DEVICE_GATE_PROOF_BROKEN whitelisted method=install rc=$allowed_code (expected 1, never DEVICE_CMD_DENIED)"
    broken=1
else
    echo "DEVICE_GATE_PROOF ok method=install rc=$allowed_code (past the gate, stopped before dialling)"
fi

exit "$broken"
