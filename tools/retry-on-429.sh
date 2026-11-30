#!/usr/bin/env bash
# Run one command; repeat it once, only when the first failure was a 429 from a package server.
#
# This relaxes no criterion. A real failure still exits non-zero on both attempts, and the second
# attempt runs the exact same command, so the verdict belongs to the command, not to the retry.
# Every retry prints RETRY_ON_429 so a transcript shows whether a green run was clean or retried.

set -uo pipefail

if [ "$#" -eq 0 ]; then
    echo "usage: retry-on-429.sh <command> [args...]" >&2
    exit 2
fi

log=$(mktemp)
trap 'rm -f "$log"' EXIT

"$@" >"$log" 2>&1
code=$?
cat "$log"

if [ "$code" -ne 0 ] && grep -Eq 'status code 429|Too Many Requests' "$log"; then
    echo "RETRY_ON_429 attempt=1 exit=$code reason=package-server; sleeping 60s then repeating the same command"
    sleep 60
    "$@" >"$log" 2>&1
    code=$?
    cat "$log"
    echo "RETRY_ON_429 attempt=2 exit=$code"
fi

exit "$code"
