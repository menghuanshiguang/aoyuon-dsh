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
stale_hash=$(node -p 'const h = require("./protocol.json").descriptorHash; (h[0] === "0" ? "1" : "0") + h.slice(1)')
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
adb shell am start -W -n "$package/.EngineActivity" --ez dsh true --ez verifyMismatch true
dsh_log=engine-local/build/dsh-engine.log
for ((attempt = 0; attempt < 120; attempt++)); do
    adb logcat -d -v brief -s AoyuonEngine:I AoyuonClient:I AndroidRuntime:E > "$dsh_log"
    if grep -Eq 'WebSocket upgrade HTTP 101|DSH bootstrap failed|Node startup failed|Local handshake failed' "$dsh_log"; then break; fi
    sleep 1
done
cat "$dsh_log"
grep -Eq "DSH Android binding arch=$node_arch backend=nodeabi abi=node-v[0-9]+ source=optional-package$" "$dsh_log"
grep -Fq "DSH profile entry executed version=$version" "$dsh_log"
grep -Eq "I/AoyuonClient.*Rejected stale contract: health HTTP 200 clientHash=$stale_hash engineHash=$expected_hash$" "$dsh_log"
grep -Eq "I/AoyuonClient.*Matching contract: health HTTP 200 clientHash=$expected_hash engineHash=$expected_hash$" "$dsh_log"
grep -Eq 'I/AoyuonClient.*WebSocket upgrade HTTP 101 /api/remote[.]mux$' "$dsh_log"
