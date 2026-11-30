#!/usr/bin/env bash
# Run one executor method and keep its two streams apart.
#
# docs/14 §10.2: stdout is exactly one JSON line, stderr is preserved verbatim, and that is where
# the §10.5 markers live. Both are printed here so the Actions job log shows them without the JSON
# being polluted by marker text; the files next to them are what the evidence branch carries.
#
#   bash tools/device/probe.sh <evidence dir> <name> <method> [method options...]

set -uo pipefail

directory=${1:?usage: probe.sh <evidence dir> <name> <method> [options...]}
name=${2:?usage: probe.sh <evidence dir> <name> <method> [options...]}
method=${3:?usage: probe.sh <evidence dir> <name> <method> [options...]}
shift 3

# $0 is the fallback because BASH_SOURCE is not set in every shell that runs this.
self=${BASH_SOURCE[0]:-$0}
here=$(cd -- "$(dirname -- "$self")" && pwd)
mkdir -p "$directory"

python3 -u "$here/device_ctl.py" "$method" "$@" \
    >"$directory/$name.json" 2>"$directory/$name.markers"
code=$?

[ -s "$directory/$name.markers" ] && cat "$directory/$name.markers"
[ -s "$directory/$name.json" ] && cat "$directory/$name.json"
echo "$name exit=$code"
exit "$code"
