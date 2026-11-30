#!/usr/bin/env bash
# Run one command; repeat it while the only failure is a 429 from a package server.
#
# This relaxes no criterion. A real failure still exits non-zero on the last attempt, and every
# attempt runs the exact same command, so the verdict belongs to the command, not to the retry.
# Every retry prints RETRY_ON_429 so a transcript shows whether a green run was clean or retried.
#
# Three attempts, 60 / 120 / 180 s apart. Measured on this repository: Maven Central throttles the
# shared runner IPs in bursts longer than one 60 s pause (run 46428854761 took two 429s, 60 s apart,
# on `kotlin-gradle-plugin:2.3.10`), and the first thing any gradle invocation does is resolve that
# plugin. RETRY_ATTEMPTS lowers the count for a caller that must fail fast — the spacing gate runs
# seven times and aborts on a broken baseline, so it would only delay the same red.
#
# The 429 test is a match on the command's own output, not a verdict on it: it decides whether to
# try again, never whether the tree is good.

set -uo pipefail

if [ "$#" -eq 0 ]; then
    echo "usage: retry-on-429.sh <command> [args...]" >&2
    exit 2
fi

max="${RETRY_ATTEMPTS:-3}"
case "$max" in
    ''|*[!0-9]*|0) echo "RETRY_ATTEMPTS must be a positive integer, got '$max'" >&2; exit 2 ;;
esac

log=$(mktemp)
trap 'rm -f "$log"' EXIT

attempt=0
while :; do
    attempt=$((attempt + 1))
    "$@" >"$log" 2>&1
    code=$?
    cat "$log"
    if [ "$code" -eq 0 ]; then break; fi
    if ! grep -Eq 'status code 429|Too Many Requests' "$log"; then break; fi
    if [ "$attempt" -ge "$max" ]; then
        echo "RETRY_ON_429 attempt=$attempt exit=$code gave up after $max attempt(s)"
        break
    fi
    case "$attempt" in
        1) pause=60 ;;
        2) pause=120 ;;
        *)  pause=180 ;;
    esac
    echo "RETRY_ON_429 attempt=$attempt exit=$code reason=package-server; sleeping ${pause}s then repeating the same command"
    sleep "$pause"
done

exit "$code"
