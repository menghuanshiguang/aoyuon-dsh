#!/usr/bin/env bash
# Drive the debug APK on the emulator and capture the three sources the verifier needs.
#
# Runs on the CI runner next to adb. It starts the engine, opens the :ui page, waits for the
# UI->domain marker instead of sleeping, then keeps the raw logcat, the uiautomator hierarchy,
# the screenshot and the engine's own state listing. Nothing here decides pass or fail beyond
# "did the capture produce anything at all": the verdict belongs to verify-ui-domain-evidence.py.

set -uo pipefail

app=${APP_ID:-io.aoyuon.dsh.engine}
out=${1:?usage: run-ui-domain-emulator.sh <output dir> [label]}
label=${2:-run}

mkdir -p "$out"
log="$out/android-ui.log"
created=""

# The default AVD profile is a small 320x640 frame; a phone-sized one keeps the screenshot honest
# and the same size M3 will target. wm size survives until the emulator is torn down.
adb shell wm size 1080x1920 >/dev/null 2>&1
adb shell wm density 420 >/dev/null 2>&1
adb shell am force-stop "$app" >/dev/null 2>&1
adb logcat -c
adb shell am start -W -n "$app/.EngineActivity" --ez openUi true >"$out/activity-start.txt" 2>&1

# Node boots off the UI thread after the Activity appears, so wait for the marker it produces.
for _ in $(seq 1 180); do
    if adb logcat -d -s AoyuonUi:I 2>/dev/null | grep -q 'UI_DOMAIN '; then break; fi
    sleep 1
done

adb logcat -d -v threadtime \
    -s AoyuonUi:I AoyuonUiDomain:I AoyuonEngine:I AoyuonClient:I AndroidRuntime:E \
    2>/dev/null | tr -d '\r' >"$log"

adb shell uiautomator dump /sdcard/aoyuon-ui.xml >"$out/uiautomator.txt" 2>&1
adb pull /sdcard/aoyuon-ui.xml "$out/ui-hierarchy.xml" >>"$out/uiautomator.txt" 2>&1
adb exec-out screencap -p >"$out/ui-screenshot.png"

created=$(grep -o 'created=[A-Za-z0-9_-]*' "$log" 2>/dev/null | head -1 | cut -d= -f2)
{
    echo "label=$label app=$app created=${created:-none}"
    echo '--- ls -laR files/engine-state'
    adb exec-out run-as "$app" ls -laR files/engine-state 2>&1 | head -300
    if [ -n "$created" ]; then
        echo "--- grep -rl $created files/engine-state"
        adb exec-out run-as "$app" grep -rl "$created" files/engine-state 2>&1 | head -5
    fi
} >"$out/engine-state.txt"

status=0
if ! grep -q 'UI_DOMAIN ' "$log" 2>/dev/null; then
    echo "UI_DOMAIN marker never appeared in logcat"
    status=1
fi
if [ ! -s "$out/ui-hierarchy.xml" ]; then
    echo "uiautomator produced no hierarchy"
    status=1
fi
if [ ! -s "$out/ui-screenshot.png" ]; then
    echo "screencap produced no image"
    status=1
fi
echo "captured label=$label created=${created:-none} log=$(wc -l <"$log" | tr -d ' ')lines"
exit "$status"
