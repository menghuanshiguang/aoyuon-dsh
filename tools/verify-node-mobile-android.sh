#!/usr/bin/env bash
set -euo pipefail

package=io.aoyuon.dsh.engine
apk=engine-local/build/outputs/apk/debug/engine-local-debug.apk
log=engine-local/build/node-smoke.log
adb install -r "$apk"
adb shell am force-stop "$package"
adb logcat -c
adb shell am start -W -n "$package/.EngineActivity" --ez smoke true
for ((attempt = 0; attempt < 30; attempt++)); do
    adb logcat -d -v brief -s AoyuonEngine:I AndroidRuntime:E > "$log"
    if grep -q 'node exit=0' "$log"; then break; fi
    sleep 1
done
cat "$log"
grep -Eq 'process\.versions\.node=(2[0-9]|[3-9][0-9]|[1-9][0-9]{2,})\.[0-9]+\.[0-9]+ platform=android arch=x64' "$log"
grep -q 'node exit=0' "$log"
