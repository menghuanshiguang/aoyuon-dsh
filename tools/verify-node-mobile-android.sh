#!/usr/bin/env bash
set -euo pipefail

package=io.aoyuon.dsh.engine
apk=engine-local/build/outputs/apk/debug/engine-local-debug.apk
log=engine-local/build/node-smoke.log
abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
case "$abi" in
    x86_64) node_arch=x64 ;;
    arm64-v8a) node_arch=arm64 ;;
    *) printf 'Unsupported Android ABI: %s\n' "$abi" >&2; exit 1 ;;
esac
printf 'Device ABI: %s\n' "$abi"
version=$(node -p 'require("./protocol.json").dshVersion')
expected_hash=$(node -p 'require("./protocol.json").descriptorHash')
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
grep -Eq "process\.versions\.node=(2[0-9]|[3-9][0-9]|[1-9][0-9]{2,})\.[0-9]+\.[0-9]+ platform=android arch=$node_arch$" "$log"
grep -q 'node exit=0' "$log"

adb shell am force-stop "$package"
adb logcat -c
adb shell am start -W -n "$package/.EngineActivity" --ez dsh true
dsh_log=engine-local/build/dsh-engine.log
for ((attempt = 0; attempt < 120; attempt++)); do
    adb logcat -d -v brief -s AoyuonEngine:I AndroidRuntime:E > "$dsh_log"
    if grep -Eq 'DSH WebSocket upgrade accepted|DSH bootstrap failed|Node startup failed' "$dsh_log"; then break; fi
    sleep 1
done
cat "$dsh_log"
grep -Eq "DSH Android binding arch=$node_arch backend=nodeabi abi=node-v[0-9]+ source=optional-package$" "$dsh_log"
grep -Fq "DSH profile entry executed version=$version" "$dsh_log"
grep -Fq "DSH health HTTP 200 descriptorHash=$expected_hash" "$dsh_log"
grep -Fq 'DSH WebSocket upgrade accepted /api/remote.mux' "$dsh_log"
