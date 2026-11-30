"""Run the debug Android app against DeepSeek; hand the key over a one-shot adb pipe."""

import hmac
import os
from pathlib import Path
import re
import secrets
import socket
import subprocess
import threading
import time


APP = "io.aoyuon.dsh.engine"
OUT = Path("engine-local/build/live-evidence")
START = time.monotonic


def adb(*args):
    return subprocess.run(["adb", *args], check=True, capture_output=True, timeout=20).stdout


def read_nonce(conn):
    request = bytearray()
    while len(request) < 65:
        got = conn.recv(65 - len(request))
        if not got:
            break
        request.extend(got)
    return bytes(request)


def serve(listener, nonce, key, transferred):
    try:
        while True:
            conn, _ = listener.accept()
            with conn:
                conn.settimeout(2)
                try:
                    if hmac.compare_digest(read_nonce(conn), nonce.encode("ascii") + b"\n"):
                        conn.sendall(key)
                        conn.shutdown(socket.SHUT_WR)
                        transferred.set()
                        return
                except OSError:
                    continue
    except OSError:
        return


def save_clean(name, payload, key, nonce):
    if key in payload or nonce.encode("ascii") in payload:
        raise RuntimeError("Live evidence contains a credential; not saving it")
    (OUT / name).write_bytes(payload)


def run(key):
    nonce = secrets.token_hex(32)
    OUT.mkdir(parents=True, exist_ok=True)
    pid = b""
    log = b""
    forwarded = False
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        listener.listen(4)
        listener.settimeout(240)
        device_port = listener.getsockname()[1]
        address = f"tcp:{device_port}"
        transferred = threading.Event()
        thread = threading.Thread(target=serve, args=(listener, nonce, key, transferred), daemon=True)
        try:
            adb("shell", "am", "force-stop", APP)
            adb("reverse", address, address)
            forwarded = True
            thread.start()
            adb("shell", "am", "start", "-W", "-n", f"{APP}/.EngineActivity", "--ez", "dsh", "true",
                "--ei", "modelPort", str(device_port), "--es", "modelNonce", nonce)
            pid = adb("shell", "pidof", "-s", APP).strip()
            if not pid.isdigit():
                raise RuntimeError("Could not identify the Android engine process")
            deadline = START() + 300
            while START() < deadline:
                log = adb("logcat", "-d", "-v", "brief", "--pid", pid.decode("ascii"), "-s",
                          "AoyuonLive:I", "AoyuonEngine:I", "AoyuonClient:I", "AndroidRuntime:E")
                if re.search(rb"AoyuonLive[^\n]*: COMPLETE |AoyuonLive[^\n]*: FAILED |"
                             rb"DSH bootstrap failed|Node startup failed|Local handshake failed|FATAL EXCEPTION", log):
                    break
                time.sleep(1)
            if not transferred.is_set():
                raise RuntimeError("Model credential was not received by Android")
            if not re.search(rb"AoyuonLive[^\n]*: COMPLETE ", log):
                raise RuntimeError("The live Android conversation did not complete")
        finally:
            try:
                if log:
                    save_clean("android.log", log, key, nonce)
                if pid:
                    try:
                        wire = adb("exec-out", "run-as", APP, "cat", "cache/m1-live-turn.ndjson")
                    except subprocess.CalledProcessError:
                        wire = b""
                    if wire:
                        save_clean("turn.ndjson", wire, key, nonce)
            finally:
                if forwarded:
                    adb("reverse", "--remove", address)
                adb("shell", "am", "force-stop", APP)
    print("Android live conversation exited with evidence")


if __name__ == "__main__":
    key = os.environ.pop("AOYUON_M1_DEEPSEEK_API_KEY", "")
    if not re.fullmatch(r"[!-~]{1,512}", key):
        raise SystemExit("Missing or invalid AOYUON_M1_DEEPSEEK_API_KEY for opt-in live verification")
    try:
        run(key.encode("ascii"))
    except (OSError, subprocess.SubprocessError, RuntimeError) as error:
        # The adb subprocess arguments include the one-time nonce. Do not print them.
        if isinstance(error, RuntimeError):
            raise SystemExit(str(error)) from None
        raise SystemExit(f"Android live verification failed: {type(error).__name__}") from None
