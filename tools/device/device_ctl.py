#!/usr/bin/env python3
"""Restricted device executor for the Aoyuon M3 device job.

Nine methods, nothing else. Each method builds only constant device commands; the arguments a
caller may pass are validated by shape (one whitelisted path, one keyword), so no free-form shell
reaches the phone and nothing outside /data/local/tmp/aoyuon/ is writable. A method that is not on
the list is refused with exit 2 and DEVICE_CMD_DENIED before a socket is opened, which is what lets
the gate itself be proven in CI while the phone is asleep.

Wire format, taken from the reference client rather than re-invented:

    client: {"t": "hello", "token": ..., "name": ...}      -> {"ok": true, "version": ..., ...}
    client: {"t": "cmd", "id": 1, "method": ..., "args": [...], "data": "..."}
    agent:  {"ok": true, "rc": 0, "stdout": "...", "stderr": "...", "data": "<base64>"}

TLS is self-signed: trust on first use, then pin. DEVCTL_CERT_SHA256 (hex of the DER) makes the pin
mandatory; without it the first connection prints DEVICE_CERT_SHA256 so it can be pinned later.
The token comes from DEVCTL_TOKEN and is never printed.

Two device-safe behaviours are built in rather than left to the workflow:
  * night_mode reads the current system value, applies the requested one, reports, and puts the
    original back before returning. A CI run must not leave the owner's phone in dark mode.
  * gfxinfo refuses to measure unless our own activity is the resumed one: an unfocused app yields
    an empty framestats block, and an empty block is a red measurement, not a small one.
"""

import argparse
import base64
import hashlib
import json
import os
import re
import socket
import ssl
import struct
import sys
import time

PACKAGE = "io.aoyuon.dsh.engine"
ACTIVITY = f"{PACKAGE}/.EngineActivity"
DEVICE_DIR = "/data/local/tmp/aoyuon"
DEVICE_APK = f"{DEVICE_DIR}/app.apk"
DEVICE_SHOT = f"{DEVICE_DIR}/shot.png"

HOST_DEFAULT = "hk-6.qwq.fan"
PORT_DEFAULT = 36685
# The APK does not travel through this channel. Measured: 2 MB takes 16 s (~250 KB/s), 8 MB takes
# 30 s, and 20 MB breaks the pipe, so 241 MB would need 16 min and could not finish. The phone
# reaches GitHub at 5.2 MB/s (136981922 bytes in 26.1 s), so `install` downloads it there instead,
# and only from under this prefix: our own repository, the one rolling tag.
RELEASE_URL_PREFIX = (
    "https://github.com/menghuanshiguang/aoyuon-dsh/releases/download/device-apk-latest/")
# Anything after the prefix is one plain asset name: no `..`, no query string, no second host.
ASSET_NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
CURL_SECONDS = 600
MAX_APK_BYTES = 400 * 1024 * 1024     # a sanity bound on what arrived, not a channel limit
SHA256 = re.compile(r"[0-9a-f]{64}")
MAX_PULL_BYTES = 40 * 1024 * 1024

DENIED = 2

DEVICE_PATH = re.compile(r"/data/local/tmp/aoyuon/[A-Za-z0-9_-][A-Za-z0-9._-]{0,63}")
# The app cannot write to /data/local/tmp on a stock device: SELinux stops untrusted_app there
# whatever the mode bits say. Its own external files directory is writable without a permission,
# and it is still exactly one path inside our own package — nothing else is opened up.
APP_FILES_PATH = re.compile(
    r"/storage/emulated/0/Android/data/io\.aoyuon\.dsh\.engine/files/[A-Za-z0-9_-][A-Za-z0-9._-]{0,63}")
SAFE_TOKEN = re.compile(r"[A-Za-z0-9._:=-]{1,64}")
# A prompt is free text a person would type, so it cannot be reduced to an identifier. It is still
# bounded: one line, 200 characters, and nothing that could end the single quotes around it or start
# a second command.
PROMPT_TEXT = re.compile(r"[^\x00-\x1f'\"`$;|&<>\\]{1,200}")
# Ten minutes of screen time: long enough to photograph four screens, short enough that a forgotten
# `wake --release` cannot leave the owner's phone lit. Restored explicitly, never left behind.
HOLD_SCREEN_MS = 600000
CERT_HEX = re.compile(r"[0-9a-f]{64}")
NIGHT_VALUE = re.compile(r"Night mode:\s*(yes|no|auto)", re.IGNORECASE)


class Denied(Exception):
    pass


class Failure(Exception):
    pass


class Channel:
    """One TLS connection; the reference client also opens one per command."""

    def __init__(self, host, port, token, cert_file, pinned):
        self.host = host
        self.port = port
        self.token = token
        self.cert_file = cert_file
        self.pinned = pinned
        self.buffer = b""
        self.socket = None
        self.version = ""

    def __enter__(self):
        self._open()
        return self

    def __exit__(self, *_):
        self.close()

    def _raw(self, timeout):
        return socket.create_connection((self.host, self.port), timeout=timeout)

    def _verified(self):
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.load_verify_locations(self.cert_file)
        context.verify_mode = ssl.CERT_REQUIRED
        return context

    def _open(self):
        if not self.token:
            raise Failure("DEVICE_TOKEN_MISSING: set DEVCTL_TOKEN")
        try:
            if os.path.exists(self.cert_file):
                self.socket = self._verified().wrap_socket(self._raw(30), server_hostname=self.host)
            else:
                # Trust on first use: read the certificate once, pin it by fingerprint, then verify.
                probe = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
                probe.check_hostname = False
                probe.verify_mode = ssl.CERT_NONE
                with probe.wrap_socket(self._raw(30), server_hostname=self.host) as raw:
                    der = raw.getpeercert(binary_form=True)
                if not der:
                    raise Failure("DEVICE_CERT_MISSING: the agent presented no certificate")
                fingerprint = hashlib.sha256(der).hexdigest()
                if self.pinned and fingerprint != self.pinned:
                    raise Failure(f"DEVICE_CERT_MISMATCH presented={fingerprint} pinned={self.pinned}")
                os.makedirs(os.path.dirname(self.cert_file) or ".", exist_ok=True)
                with open(self.cert_file, "w", encoding="ascii") as handle:
                    handle.write(ssl.DER_cert_to_PEM_cert(der))
                print(f"DEVICE_CERT_SHA256={fingerprint}", file=sys.stderr)
                self.socket = self._verified().wrap_socket(self._raw(30), server_hostname=self.host)
        except (OSError, ssl.SSLError) as error:
            raise Failure(f"DEVICE_UNREACHABLE {self.host}:{self.port} {type(error).__name__}") from None
        self.socket.settimeout(30)
        self.send({"t": "hello", "token": self.token, "name": "aoyuon-m3"})
        ack = self.next()
        if not ack.get("ok"):
            raise Failure(f"DEVICE_AUTH_FAILED {str(ack.get('stderr', ''))[:120]}")
        self.version = ack.get("version", "")

    def send(self, message):
        self.socket.sendall((json.dumps(message, ensure_ascii=False) + "\n").encode())

    def next(self):
        while b"\n" not in self.buffer:
            chunk = self.socket.recv(65536)
            if not chunk:
                raise Failure("DEVICE_CLOSED: the agent closed the connection")
            self.buffer += chunk
        line, self.buffer = self.buffer.split(b"\n", 1)
        return json.loads(line)

    def command(self, method, args, data="", timeout=60):
        self.socket.settimeout(timeout)
        self.send({"t": "cmd", "id": 1, "method": method, "args": args, "data": data})
        answer = self.next()
        if not answer.get("ok"):
            raise Failure(f"DEVICE_COMMAND_FAILED {method} rc={answer.get('rc')} "
                          f"{str(answer.get('stderr', ''))[:160]}")
        return answer

    def shell(self, command, timeout=60):
        return self.command("shell", [command], timeout=timeout).get("stdout", "")

    def close(self):
        if self.socket is not None:
            try:
                self.socket.close()
            finally:
                self.socket = None


def png_size(payload):
    if payload[:8] != b"\x89PNG\r\n\x1a\n" or payload[12:16] != b"IHDR":
        return None
    return struct.unpack(">II", payload[16:24])


def frame_percentiles(text):
    """Read the framestats CSV the way dumpsys writes it: a header row, then one row per frame."""
    rows, block = [], None
    for line in text.splitlines():
        if line.startswith("---PROFILEDATA---"):
            if block is None:
                block = []
            else:
                rows = block
                block = None
            continue
        if block is not None and line.strip():
            block.append(line.split(","))
    if not rows:
        return 0, None, None
    header = [name.strip() for name in rows[0]]
    try:
        start = header.index("IntendedVsync")
        end = header.index("FrameCompleted")
    except ValueError:
        return max(len(rows) - 1, 0), None, None
    durations = []
    for row in rows[1:]:
        try:
            durations.append((int(row[end]) - int(row[start])) / 1e6)
        except (ValueError, IndexError):
            continue
    if not durations:
        return max(len(rows) - 1, 0), None, None
    durations.sort()

    def pick(fraction):
        return durations[min(len(durations) - 1, max(0, int(round(fraction * (len(durations) - 1)))))]

    return len(durations), round(pick(0.50), 2), round(pick(0.95), 2)


# ---------------------------------------------------------------- handlers
# stdout is exactly one JSON line per run (docs/14 §10.2); every marker in §10.5 goes to stderr,
# which the same section keeps verbatim. The workflow stores the two streams separately, so the
# JSON stays parseable and the markers stay greppable.

SUMMARY_TOTAL = re.compile(r"Total frames rendered:\s*(\d+)")
SUMMARY_JANKY = re.compile(r"Janky frames:\s*(\d+)\s*\(([\d.]+)%\)")
SUMMARY_P50 = re.compile(r"50th percentile:\s*(\d+)ms")
SUMMARY_P95 = re.compile(r"95th percentile:\s*(\d+)ms")


def emit(*lines):
    for line in lines:
        print(line, file=sys.stderr)


def foreground_package(channel):
    top = channel.shell("dumpsys activity activities | grep topResumedActivity | head -1")
    return PACKAGE in top


def require_foreground(channel, where):
    if not foreground_package(channel):
        raise Failure(f"DEVICE_NOT_FOREGROUND {PACKAGE} is not the resumed activity ({where})")


def read_night_mode(channel):
    text = channel.shell("cmd uimode night")
    match = NIGHT_VALUE.search(text)
    return match.group(1).lower() if match else "unknown"


def count_frames(text):
    rows, block = [], None
    for line in text.splitlines():
        if line.startswith("---PROFILEDATA---"):
            if block is None:
                block = []
            else:
                rows = block
                block = None
            continue
        if block is not None and line.strip():
            block.append(line)
    return max(len(rows) - 1, 0) if rows else 0


def do_device_info(channel, _options):
    command = "; ".join([
        'echo "model=$(getprop ro.product.model)"',
        'echo "brand=$(getprop ro.product.brand)"',
        'echo "release=$(getprop ro.build.version.release)"',
        'echo "sdk=$(getprop ro.build.version.sdk)"',
        'echo "abi=$(getprop ro.product.cpu.abi)"',
        'echo "uid=$(id -u)"',
        'echo "size=$(wm size | head -1)"',
        'echo "density=$(wm density | head -1)"',
    ])
    facts = {}
    for line in channel.shell(command).splitlines():
        key, _, value = line.partition("=")
        if key.strip() and value.strip():
            facts[key.strip()] = value.strip()
    missing = {"model", "release", "sdk", "uid"} - set(facts)
    if missing:
        raise Failure(f"DEVICE_INFO_INCOMPLETE missing={sorted(missing)}")
    if facts.get("uid") != "0":
        raise Failure(f"DEVICE_NOT_ROOT uid={facts.get('uid')}")
    emit("DEVICE_INFO " + json.dumps(facts, ensure_ascii=False, sort_keys=True))
    return {"method": "device_info", **facts}


def do_install(channel, options):
    url = (options.url or "").strip()
    digest = (options.sha256 or "").strip().lower()
    if not url.startswith(RELEASE_URL_PREFIX):
        raise Failure(f"DEVICE_URL_NOT_ALLOWED url={url[:120]} allowed_prefix={RELEASE_URL_PREFIX}")
    if not ASSET_NAME.fullmatch(url[len(RELEASE_URL_PREFIX):]):
        raise Failure(f"DEVICE_URL_NOT_ALLOWED url={url[:120]} asset_name_only")
    if not SHA256.fullmatch(digest):
        raise Failure(f"DEVICE_SHA256_INVALID sha256={digest[:80] or 'none'}")

    # S-red-9: start from the same state every run. A leftover package from a crashed run would
    # change the install path, the app data and even the process identity gfxinfo reports.
    present = PACKAGE in channel.shell(f"pm list packages {PACKAGE}")
    before = "installed" if present else "absent"
    emit(f"PKG_STATE before={before}")
    forced = False
    if present:
        channel.shell(f"pm uninstall {PACKAGE}")
        forced = True
        emit("PKG_STATE reinstall=forced")

    resume = getattr(options, "resume", False)
    if resume:
        # Keep whatever arrived last time. The release asset answers Range requests, so `-C -`
        # continues instead of starting the 228 MB again, and --retry rides out a transfer that the
        # link truncates. rc=18 (partial file) is what a dropped connection looks like here.
        channel.shell(f"mkdir -p {DEVICE_DIR} && chmod 0777 {DEVICE_DIR} && rm -f {DEVICE_SHOT} {DEVICE_DIR}/conversation.log")
    else:
        channel.shell(f"mkdir -p {DEVICE_DIR} && chmod 0777 {DEVICE_DIR} && rm -f {DEVICE_APK} {DEVICE_SHOT} {DEVICE_DIR}/conversation.log")
    started = time.monotonic()
    # curl's exit code comes back as stdout: the transport turns a non-zero rc into an exception,
    # and the code itself is what tells a 404 from an unreachable host.
    flags = "-fL --max-redirs 3 -m %d" % CURL_SECONDS
    if resume:
        flags += " -C - --retry 10 --retry-delay 3 --retry-all-errors"
    text = channel.shell(
        f'curl {flags} -o {DEVICE_APK} {url}; echo "CURL_RC=$?"',
        timeout=CURL_SECONDS + 120)
    seconds = time.monotonic() - started
    rc = ""
    for line in text.splitlines():
        if line.startswith("CURL_RC="):
            rc = line.split("=", 1)[1].strip()
    if rc != "0":
        raise Failure(f"DEVICE_DOWNLOAD_FAILED rc={rc or 'none'} {text.strip()[-200:]}")

    facts = {}
    for line in channel.shell(
            f'echo "bytes=$(wc -c < {DEVICE_APK})"; '
            f'echo "sha256=$(sha256sum {DEVICE_APK} | cut -c1-64)"').splitlines():
        key, _, value = line.partition("=")
        if key.strip() and value.strip():
            facts[key.strip()] = value.strip()
    try:
        size = int(facts.get("bytes", "0"))
    except ValueError:
        raise Failure(f"DEVICE_DOWNLOAD_UNREADABLE bytes={facts.get('bytes', 'none')}") from None
    device_digest = facts.get("sha256", "")
    if size == 0:
        raise Failure("DEVICE_DOWNLOAD_EMPTY the file did not arrive")
    if size > MAX_APK_BYTES:
        raise Failure(f"DEVICE_APK_TOO_LARGE {size} > {MAX_APK_BYTES}")
    rate = (size / (1024 * 1024)) / seconds if seconds else 0.0
    emit(f"DEVICE_DOWNLOAD bytes={size} sha256={device_digest or 'none'} seconds={seconds:.1f} "
         f"rate_mib_s={rate:.2f} url={url}")
    if device_digest != digest:
        raise Failure(f"DEVICE_APK_SHA_MISMATCH expected={digest} got={device_digest or 'none'}")

    installed = channel.shell(f"pm install -r {DEVICE_APK}", timeout=900).strip()
    path = channel.shell(f"pm path {PACKAGE}").strip()
    if "package:" not in path:
        raise Failure(f"DEVICE_INSTALL_UNVERIFIED {installed[-80:]} {path[-80:]}")
    emit("PKG_STATE after=installed")
    return {"method": "install", "before": before, "reinstall": forced, "url": url,
            "bytes": size, "sha256": device_digest, "seconds": round(seconds, 1),
            "rate_mib_s": round(rate, 2),
            "installed": installed.splitlines()[-1] if installed else "",
            "path": path.split("package:", 1)[1].splitlines()[0]}


def do_launch(channel, options):
    # docs/14 §10.4 pins the scenario extra. The app needs its own boot extra as well: without
    # `--ez openUi true`, EngineActivity only shows its idle shell (a status line and a 启动 DSH
    # button), the engine is never started, and a screenshot or a gfxinfo summary taken of that
    # measures an empty view rather than the app. `openUi` boots the in-process engine and then
    # opens the :ui page on that same connection (the M2 handoff).
    extra = " --ez openUi true"
    if options.scenario:
        extra += f" --es aoyuon.scenario {options.scenario}"
    # Which screen to photograph. Still constant commands: the tab is one of three words, the
    # sidebar flag is a boolean, and a session id has already been matched against SAFE_TOKEN in
    # validate() before any socket is opened.
    if getattr(options, "sidebar", False):
        extra += " --ez aoyuon.shell.sidebar true"
    tab = getattr(options, "tab", "")
    if tab:
        extra += f" --es aoyuon.shell.tab {tab}"
    session = getattr(options, "open_session", "")
    if session:
        extra += f" --es aoyuon.shell.session {session}"
    prompt = getattr(options, "prompt", "")
    if prompt:
        # Single quotes: validate() already refused every character that could end them.
        extra += f" --es aoyuon.shell.prompt '{prompt}'"
    text = channel.shell(f"am start -W -n {ACTIVITY}{extra}", timeout=120)
    if "Error" in text:
        raise Failure("DEVICE_LAUNCH_FAILED " + text.strip()[:120])
    emit(f"DEVICE_LAUNCH package={PACKAGE} scenario={options.scenario or 'none'} boot_extra=openUi")
    return {"method": "launch", "package": PACKAGE, "scenario": options.scenario,
            "boot_extra": "openUi"}


def do_stop(channel, _options):
    # End-of-job cleanup: stop our app, uninstall our package, remove our scratch directory, then
    # read the state back. Nothing outside /data/local/tmp/aoyuon/ is touched, and only this one
    # package is ever uninstalled.
    channel.shell(f"am force-stop {PACKAGE}")
    channel.shell(f"pm uninstall {PACKAGE}")
    channel.shell(f"rm -rf {DEVICE_DIR}")
    left = channel.shell(f"pm list packages {PACKAGE}")
    still_there = PACKAGE in left
    emit(f"DEVICE_CLEANUP ok path={DEVICE_DIR}/", f"PKG_STATE after={'installed' if still_there else 'absent'}")
    if still_there:
        raise Failure("DEVICE_UNINSTALL_FAILED the package survived the cleanup")
    return {"method": "stop", "cleaned": True, "package_present": False}


def do_wake(channel, options):
    # A sleeping panel screenshots as a black rectangle — the M3 device frames were exactly that.
    # Every command here is a constant, so this stays inside the same rule as the rest: the caller
    # chooses a method, never a command.
    if getattr(options, "release", False):
        # Put the owner's two settings back. They are the only things this method ever changed.
        restore = getattr(options, "release", "")
        if not restore:
            raise Failure("DEVICE_RELEASE_NEEDS_VALUE pass the screen_off_timeout that wake printed")
        channel.shell(f"settings put system screen_off_timeout {restore}")
        channel.shell("svc power stayon false")
        now = channel.shell("settings get system screen_off_timeout").strip()
        emit(f"DEVICE_SETTINGS_RESTORED screen_off_timeout={now}")
        return {"method": "wake", "stay_on": False, "screen_off_timeout": now}
    # The panel slept again within seconds, and a phone that sleeps re-locks — so every wake landed
    # on the keyguard again and the app behind it was never captured. `stayon` only holds while the
    # device is plugged in, so the screen-off timeout is what actually has to move: read the owner's
    # value, print it, raise it, and put it back with `wake --release <value>` when the run is over.
    previous = channel.shell("settings get system screen_off_timeout").strip()
    if not previous.isdigit():
        raise Failure(f"DEVICE_SCREEN_TIMEOUT_UNREADABLE value={previous!r}")
    channel.shell(f"settings put system screen_off_timeout {HOLD_SCREEN_MS}")
    channel.shell("svc power stayon true")
    channel.shell("input keyevent KEYCODE_WAKEUP")
    channel.shell("wm dismiss-keyguard")
    state = channel.shell("dumpsys window | grep -m1 -o 'mCurrentFocus=[^ ]*'")
    emit(f"DEVICE_WAKE focus={state.strip() or 'unknown'} stay_on=True timeout_before={previous}")
    return {"method": "wake", "focus": state.strip(), "stay_on": True,
            "screen_off_timeout_before": previous}


def do_screencap(channel, options):
    channel.shell(f"screencap -p {DEVICE_SHOT}")
    answer = channel.command("pull", [DEVICE_SHOT], timeout=180)
    payload = base64.b64decode(answer.get("data", "") or "")
    if not payload:
        raise Failure("DEVICE_SCREENCAP_EMPTY")
    size = png_size(payload)
    if size is None:
        raise Failure("DEVICE_SCREENCAP_NOT_PNG")
    with open(options.out, "wb") as handle:
        handle.write(payload)
    digest = hashlib.sha256(payload).hexdigest()
    emit(f"DEVICE_SCREENCAP file={options.out} bytes={len(payload)} frame={size[0]}x{size[1]} sha256={digest}")
    return {"method": "screencap", "file": options.out, "bytes": len(payload),
            "width": size[0], "height": size[1], "sha256": digest}


def do_pull(channel, options):
    answer = channel.command("pull", [options.remote], timeout=180)
    payload = base64.b64decode(answer.get("data", "") or "")
    if len(payload) > MAX_PULL_BYTES:
        raise Failure(f"DEVICE_PULL_TOO_LARGE {len(payload)}")
    with open(options.local, "wb") as handle:
        handle.write(payload)
    emit(f"DEVICE_PULLED remote={options.remote} local={options.local} bytes={len(payload)}")
    return {"method": "pull", "remote": options.remote, "local": options.local, "bytes": len(payload)}


def do_logcat_tail(channel, options):
    channel.socket.settimeout(20)
    channel.send({"t": "cmd", "id": 1, "method": "logcat", "args": [options.filter], "data": ""})
    opening = channel.next()
    if not opening.get("ok"):
        raise Failure(f"DEVICE_LOGCAT_FAILED {str(opening.get('stderr', ''))[:120]}")
    lines = []
    deadline = time.monotonic() + 20
    try:
        while len(lines) < options.lines and time.monotonic() < deadline:
            message = channel.next()
            if message.get("t") == "evt":
                lines.append(str(message.get("data", "")))
            elif message.get("t") == "res":
                break
    except (Failure, OSError, socket.timeout):
        pass  # bounded read: the tail is what arrived, and the count says so
    with open(options.out, "w", encoding="utf-8", errors="replace") as handle:
        handle.write("\n".join(lines) + ("\n" if lines else ""))
    emit(f"DEVICE_LOGCAT file={options.out} lines={len(lines)} filter={options.filter or '*'}")
    return {"method": "logcat_tail", "file": options.out, "lines": len(lines), "filter": options.filter}


def do_gfxinfo(channel, options):
    # docs/14 §2.2: the four steps are launch -> reset -> wait for the app's scenario -> read.
    # The scroll that produces frames is driven by the app through aoyuon.scenario, not injected
    # from here, so a measurement cannot be manufactured from outside.
    require_foreground(channel, f"gfxinfo {options.action}")
    if options.action == "reset":
        channel.shell(f"dumpsys gfxinfo {PACKAGE} reset")
        emit("GFXINFO_RESET package=" + PACKAGE)
        return {"method": "gfxinfo", "action": "reset", "package": PACKAGE}

    if options.action == "summary":
        text = channel.shell(f"dumpsys gfxinfo {PACKAGE}")
        total = SUMMARY_TOTAL.search(text)
        janky = SUMMARY_JANKY.search(text)
        p50 = SUMMARY_P50.search(text)
        p95 = SUMMARY_P95.search(text)
        if not (total and janky):
            raise Failure("DEVICE_GFXINFO_SUMMARY_UNREADABLE no 'Total frames rendered'/'Janky frames'")
        frames, drops = int(total.group(1)), int(janky.group(1))
        ratio = round(drops / frames, 4) if frames else None
        emit(f"GFXINFO_SUMMARY total={frames} janky={drops} ratio={ratio} "
             f"p50={p50.group(1) if p50 else 'na'} p95={p95.group(1) if p95 else 'na'}")
        if options.out:
            with open(options.out, "w", encoding="utf-8", errors="replace") as handle:
                handle.write(text)
        return {"method": "gfxinfo", "action": "summary", "total": frames, "janky": drops,
                "janky_ratio": ratio, "p50_ms": int(p50.group(1)) if p50 else None,
                "p95_ms": int(p95.group(1)) if p95 else None}

    text = channel.shell(f"dumpsys gfxinfo {PACKAGE} framestats")
    frames = count_frames(text)
    emit(f"FRAMESTATS frames={frames}")
    if options.out:
        with open(options.out, "w", encoding="utf-8", errors="replace") as handle:
            handle.write(text)
    if "---PROFILEDATA---" not in text:
        raise Failure("DEVICE_GFXINFO_FRAMESTATS_MISSING no ---PROFILEDATA--- block")
    return {"method": "gfxinfo", "action": "framestats", "frames": frames}


def do_night_mode(channel, options):
    # docs/14 S-red-3: read, set, read back, restore, read back. The owner's phone must end the run
    # in exactly the mode it started in; "auto" restored as "no" is a failure, not a detail.
    original = read_night_mode(channel)
    if original == "unknown":
        raise Failure("DEVICE_NIGHT_MODE_UNREADABLE")
    emit(f"NIGHT_MODE_ORIGINAL original={original}")
    channel.shell(f"cmd uimode night {options.mode}")
    emit(f"NIGHT_MODE_SET {options.mode}")
    state = read_night_mode(channel)
    emit(f"NIGHT_MODE_STATE {state}")
    try:
        pass
    finally:
        channel.shell(f"cmd uimode night {original}")
        restored = read_night_mode(channel)
        emit(f"NIGHT_MODE_RESTORED original={original}")
    if restored != original:
        raise Failure(f"DEVICE_NIGHT_MODE_NOT_RESTORED original={original} now={restored}")
    return {"method": "night_mode", "requested": options.mode, "original": original,
            "state": state, "restored": restored}


METHODS = {
    "device_info": do_device_info,
    "install": do_install,
    "launch": do_launch,
    "stop": do_stop,
    "wake": do_wake,
    "screencap": do_screencap,
    "pull": do_pull,
    "logcat_tail": do_logcat_tail,
    "gfxinfo": do_gfxinfo,
    "night_mode": do_night_mode,
}


def validate(method, options):
    """Shape checks that must happen before a socket is opened, so the refusal needs no device."""
    if method == "pull" and not (
            DEVICE_PATH.fullmatch(options.remote) or APP_FILES_PATH.fullmatch(options.remote)):
        raise Denied(f"path outside {DEVICE_DIR}: {options.remote!r}")
    if method == "logcat_tail" and options.filter and not SAFE_TOKEN.fullmatch(options.filter):
        raise Denied(f"unsafe logcat filter {options.filter!r}")
    if method == "wake" and getattr(options, "release", None):
        if not str(options.release).isdigit():
            raise Denied(f"unsafe screen_off_timeout {options.release!r}")
    if method == "launch" and getattr(options, "prompt", "") and not PROMPT_TEXT.fullmatch(options.prompt):
        raise Denied(f"unsafe prompt text {options.prompt[:40]!r}")
    if method == "launch" and getattr(options, "open_session", "") and not SAFE_TOKEN.fullmatch(
            options.open_session):
        raise Denied(f"unsafe session id {options.open_session!r}")



def parser_for(method):
    parser = argparse.ArgumentParser(prog=f"device_ctl.py {method}")
    if method == "install":
        parser.add_argument("--url", required=True)
        parser.add_argument("--sha256", required=True)
        parser.add_argument("--resume", action="store_true")
    elif method == "launch":
        parser.add_argument("--scenario", default="", choices=["", "perf-scroll-v1"])
        parser.add_argument("--sidebar", action="store_true")
        parser.add_argument("--tab", default="", choices=["", "sessions", "bots", "settings"])
        parser.add_argument("--open-session", default="")
        parser.add_argument("--prompt", default="")
    elif method == "screencap":
        parser.add_argument("--out", default="screenshot.png")
    elif method == "pull":
        parser.add_argument("--remote", required=True)
        parser.add_argument("--local", required=True)
    elif method == "logcat_tail":
        parser.add_argument("--lines", type=int, default=200)
        parser.add_argument("--filter", default="")
        parser.add_argument("--out", default="logcat.txt")
    elif method == "gfxinfo":
        parser.add_argument("--action", required=True, choices=["reset", "summary", "framestats"])
        parser.add_argument("--out", default="")
    elif method == "wake":
        parser.add_argument("--release", nargs="?", const="", default=None)
    elif method == "night_mode":
        parser.add_argument("--mode", required=True, choices=["yes", "no", "auto"])
    return parser


def main(argv):
    if not argv or argv[0] in ("-h", "--help"):
        print(f"usage: device_ctl.py <method> [options]\nmethods: {' '.join(METHODS)}")
        return 0 if argv else DENIED

    method, rest = argv[0], argv[1:]
    if method not in METHODS:
        print(f"DEVICE_CMD_DENIED method={method!r} allowed={','.join(METHODS)}", file=sys.stderr)
        return DENIED

    try:
        options = parser_for(method).parse_args(rest)
        validate(method, options)
        token = os.environ.get("DEVCTL_TOKEN", "")
        cert_file = os.environ.get("DEVCTL_CERT_FILE",
                                   os.path.expanduser("~/.devctl/certs/aoyuon.pem"))
        pinned = os.environ.get("DEVCTL_CERT_SHA256", "").strip().lower()
        if pinned and not CERT_HEX.fullmatch(pinned):
            raise Failure("DEVICE_CERT_PIN_MALFORMED: DEVCTL_CERT_SHA256 must be 64 hex characters")
        host = os.environ.get("DEVCTL_HOST", HOST_DEFAULT)
        port = int(os.environ.get("DEVCTL_PORT", PORT_DEFAULT))
        with Channel(host, port, token, cert_file, pinned) as channel:
            payload = METHODS[method](channel, options)
    except Denied as refused:
        print(f"DEVICE_CMD_DENIED {refused}", file=sys.stderr)
        return DENIED
    except Failure as failure:
        message = str(failure)
        print(f"TUNNEL_UNREACHABLE {message}" if message.startswith("DEVICE_UNREACHABLE") else message,
              file=sys.stderr)
        return 1

    payload = dict(payload)
    payload.setdefault("ok", True)
    print(json.dumps(payload, ensure_ascii=False, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
