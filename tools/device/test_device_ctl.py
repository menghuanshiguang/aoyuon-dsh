#!/usr/bin/env python3
"""Gate tests for tools/device/device_ctl.py. None of them needs a phone: refusal comes first."""

import contextlib
import importlib.util
import io
import json
import os
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location(
    "device_ctl", Path(__file__).with_name("device_ctl.py"))
device = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(device)

FRAMESTATS = "\n".join([
    "Applications Graphics Acceleration Info:",
    "---PROFILEDATA---",
    "Flags,IntendedVsync,Vsync,OldestInputEvent,NewestInputEvent,HandleInputStart,"
    "AnimationStart,PerformTraversalsStart,DrawStart,SyncQueued,SyncStart,IssueDrawCommandsStart,"
    "SwapBuffers,FrameCompleted",
    "0,1000000,1000000,0,0,0,0,0,0,0,0,0,0,40000000",
    "0,2000000,2000000,0,0,0,0,0,0,0,0,0,0,46000000",
    "0,3000000,3000000,0,0,0,0,0,0,0,0,0,0,55000000",
    "---PROFILEDATA---",
])


class FakeChannel:
    """Records every command and answers from a table."""

    def __init__(self, answers=None, default="Night mode: auto\n"):
        self.commands = []
        self.answers = answers or {}
        self.default = default
        self.socket = type("Socket", (), {"settimeout": lambda *_: None})()

    def shell(self, command, timeout=60):
        self.commands.append(command)
        for needle, answer in self.answers.items():
            if needle in command:
                return answer
        return self.default

    def command(self, method, args, data="", timeout=60):
        self.commands.append(f"{method} {args}")
        return {"ok": True, "stdout": "", "data": ""}

    def send(self, message):
        self.commands.append(f"send {message.get('method')}")

    def next(self):
        return {"t": "res", "ok": True}


class GateTest(unittest.TestCase):

    def setUp(self):
        for name in ("DEVCTL_TOKEN", "DEVCTL_CERT_SHA256"):
            os.environ.pop(name, None)
        self.errors = []
        self._stderr = device.sys.stderr
        device.sys.stderr = _Collect(self.errors)

    def tearDown(self):
        device.sys.stderr = self._stderr

    def refused(self, argv):
        self.errors.clear()
        code = device.main(argv)
        return code, "".join(self.errors)

    def test_every_off_list_method_is_refused_with_the_documented_code(self):
        for method in ("shell", "push", "adb", "reboot", "shutdown", "pm", "logcat", "run"):
            with self.subTest(method=method):
                code, message = self.refused([method])
                self.assertEqual(code, 2)
                self.assertIn("DEVICE_CMD_DENIED", message)

    def test_no_method_at_all_is_refused(self):
        code, _ = self.refused([])
        self.assertEqual(code, 2)

    def test_the_shell_method_the_agent_really_has_is_not_reachable(self):
        code, message = self.refused(["shell", "--command", "reboot now"])
        self.assertEqual(code, 2)
        self.assertIn("DEVICE_CMD_DENIED method='shell'", message)
        self.assertIn("install", message)

    def test_paths_outside_our_directory_are_refused_before_dialling(self):
        for remote in ("/system/build.prop", "/data/adb/magisk.db", "/data/local/tmp/other/x",
                       "/data/local/tmp/aoyuon/../../system/build.prop", "/data/local/tmp/aoyuon/",
                       "/data/local/tmp/aoyuon/x; reboot"):
            with self.subTest(remote=remote):
                code, message = self.refused(["pull", "--remote", remote, "--local", "/tmp/x"])
                self.assertEqual(code, 2)
                self.assertIn("DEVICE_CMD_DENIED", message)

    def test_a_legitimate_path_gets_past_the_shape_check_and_stops_at_the_token(self):
        code, message = self.refused(
            ["pull", "--remote", "/data/local/tmp/aoyuon/shot.png", "--local", "/tmp/x"])
        self.assertEqual(code, 1)
        self.assertIn("DEVICE_TOKEN_MISSING", message)
        self.assertNotIn("DEVICE_CMD_DENIED", message)

    def test_a_logcat_filter_cannot_carry_a_second_command(self):
        for argument in ("a; reboot", "`reboot`", "a b", "a|sh", "$(reboot)"):
            with self.subTest(filter=argument):
                code, message = self.refused(["logcat_tail", "--filter", argument, "--out", "/tmp/x"])
                self.assertEqual(code, 2)
                self.assertIn("DEVICE_CMD_DENIED", message)

    def test_night_mode_only_takes_the_three_keywords(self):
        with self.assertRaises(SystemExit) as raised:
            device.parser_for("night_mode").parse_args(["--mode", "maybe"])
        self.assertEqual(raised.exception.code, 2)

    def test_a_whitelisted_method_without_a_token_fails_before_dialling(self):
        self.assertEqual(device.main(["device_info"]), 1)


class DeviceBehaviourTest(unittest.TestCase):

    def run_handler(self, method, options, **channel_answers):
        channel = FakeChannel(answers=channel_answers)
        markers = io.StringIO()
        with contextlib.redirect_stderr(markers):
            payload = device.METHODS[method](channel, options)
        return payload, channel, markers.getvalue()

    def test_stop_uninstalls_only_our_package_and_says_so(self):
        payload, channel, markers = self.run_handler("stop", None, **{"pm list packages": ""})
        commands = " | ".join(channel.commands)
        self.assertIn("am force-stop io.aoyuon.dsh.engine", commands)
        self.assertIn("pm uninstall io.aoyuon.dsh.engine", commands)
        self.assertIn("rm -rf /data/local/tmp/aoyuon", commands)
        self.assertNotIn("/data/adb", commands)
        self.assertNotIn("reboot", commands)
        self.assertIn("PKG_STATE after=absent", markers)
        self.assertIn("DEVICE_CLEANUP", markers)
        self.assertFalse(payload["package_present"])

    def test_launch_asks_the_app_to_boot_its_engine(self):
        # An idle shell screenshots the same as a working one; only the boot extra tells them apart.
        payload, channel, markers = self.run_handler(
            "launch", type("Options", (), {"scenario": "perf-scroll-v1"})(),
            **{"am start": "Status: ok"})
        started = next(c for c in channel.commands if c.startswith("am start"))
        self.assertIn("--ez openUi true", started)
        self.assertIn("--es aoyuon.scenario perf-scroll-v1", started)
        self.assertIn("DEVICE_LAUNCH", markers)
        self.assertEqual(payload["boot_extra"], "openUi")

    def test_launch_without_a_scenario_still_boots_the_engine(self):
        _, channel, _ = self.run_handler(
            "launch", type("Options", (), {"scenario": ""})(), **{"am start": "Status: ok"})
        started = next(c for c in channel.commands if c.startswith("am start"))
        self.assertIn("--ez openUi true", started)
        self.assertNotIn("aoyuon.scenario", started)

    def test_a_failed_launch_is_red(self):
        with self.assertRaises(device.Failure) as raised:
            self.run_handler("launch", type("Options", (), {"scenario": ""})(),
                             **{"am start": "Error: Activity not started, unable to resolve Intent"})
        self.assertIn("DEVICE_LAUNCH_FAILED", str(raised.exception))

    def test_stop_fails_if_the_package_survives(self):
        with self.assertRaises(device.Failure) as raised:
            self.run_handler("stop", None, **{"pm list packages": "package:io.aoyuon.dsh.engine"})
        self.assertIn("DEVICE_UNINSTALL_FAILED", str(raised.exception))

    def test_install_forces_a_reinstall_when_a_previous_run_left_the_package(self):
        options = type("Options", (), {"url": RELEASE_URL, "sha256": DIGEST})()
        _, channel, markers = self.run_handler(
            "install", options,
            **{"pm list packages": "package:io.aoyuon.dsh.engine",
               "pm path": "package:/data/app/x/base.apk", "curl -fL": "CURL_RC=0\n",
               "cut -c1-64": f"bytes=1234\nsha256={DIGEST}\n"})
        self.assertIn("PKG_STATE before=installed", markers)
        self.assertIn("PKG_STATE reinstall=forced", markers)
        self.assertIn("pm uninstall io.aoyuon.dsh.engine", " | ".join(channel.commands))

    def test_install_on_a_clean_device_does_not_uninstall_anything(self):
        options = type("Options", (), {"url": RELEASE_URL, "sha256": DIGEST})()
        payload, channel, markers = self.run_handler(
            "install", options, **{"pm list packages": "", "pm path": "package:/data/app/x/base.apk",
                                   "curl -fL": "CURL_RC=0\n",
                                   "cut -c1-64": f"bytes=1234\nsha256={DIGEST}\n"})
        self.assertIn("PKG_STATE before=absent", markers)
        self.assertNotIn("pm uninstall", " | ".join(channel.commands))
        self.assertEqual(payload["before"], "absent")

    def test_night_mode_walks_the_four_steps_and_puts_the_owner_value_back(self):
        payload, channel, markers = self.run_handler(
            "night_mode", type("Options", (), {"mode": "yes"})(),
            **{"cmd uimode night": "Night mode: auto\n"})
        self.assertIn("NIGHT_MODE_ORIGINAL original=auto", markers)
        self.assertIn("NIGHT_MODE_SET yes", markers)
        self.assertIn("NIGHT_MODE_STATE auto", markers)
        self.assertIn("NIGHT_MODE_RESTORED original=auto", markers)
        self.assertIn("cmd uimode night auto", " | ".join(channel.commands))
        self.assertEqual(payload["restored"], "auto")

    def test_night_mode_fails_when_the_restore_does_not_take(self):
        class Stuck(FakeChannel):
            def __init__(self):
                super().__init__()
                self.reads = 0

            def shell(self, command, timeout=60):
                self.commands.append(command)
                if command.strip() == "cmd uimode night":
                    self.reads += 1
                    return "Night mode: auto\n" if self.reads == 1 else "Night mode: yes\n"
                return ""

        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(device.Failure) as raised:
                device.do_night_mode(Stuck(), type("Options", (), {"mode": "no"})())
        self.assertIn("DEVICE_NIGHT_MODE_NOT_RESTORED", str(raised.exception))

    def test_gfxinfo_refuses_to_measure_an_app_that_is_not_in_front(self):
        with self.assertRaises(device.Failure) as raised:
            self.run_handler("gfxinfo", type("Options", (), {"action": "reset", "out": ""})(),
                             **{"topResumedActivity": "topResumedActivity=ActivityRecord com.android.settings"})
        self.assertIn("DEVICE_NOT_FOREGROUND", str(raised.exception))

    def test_gfxinfo_reset_only_resets_and_never_scrolls(self):
        _, channel, markers = self.run_handler(
            "gfxinfo", type("Options", (), {"action": "reset", "out": ""})(),
            **{"topResumedActivity": "topResumedActivity=ActivityRecord io.aoyuon.dsh.engine"})
        commands = " | ".join(channel.commands)
        self.assertIn("dumpsys gfxinfo io.aoyuon.dsh.engine reset", commands)
        self.assertNotIn("input swipe", commands)
        self.assertIn("GFXINFO_RESET", markers)

    def test_gfxinfo_summary_reads_the_four_os_fields(self):
        summary = ("Total frames rendered: 200\nJanky frames: 10 (5.00%)\n"
                   "50th percentile: 5ms\n95th percentile: 12ms\n")
        payload, _, markers = self.run_handler(
            "gfxinfo", type("Options", (), {"action": "summary", "out": ""})(),
            **{"topResumedActivity": "topResumedActivity=ActivityRecord io.aoyuon.dsh.engine",
               "framestats": summary, "gfxinfo io.aoyuon.dsh.engine": summary})
        self.assertEqual(payload["total"], 200)
        self.assertEqual(payload["janky"], 10)
        self.assertEqual(payload["janky_ratio"], 0.05)
        self.assertEqual(payload["p50_ms"], 5)
        self.assertEqual(payload["p95_ms"], 12)
        self.assertIn("GFXINFO_SUMMARY total=200", markers)

    def test_gfxinfo_framestats_counts_frames_and_reports_the_block(self):
        payload, _, markers = self.run_handler(
            "gfxinfo", type("Options", (), {"action": "framestats", "out": "/tmp/framestats.txt"})(),
            **{"topResumedActivity": "topResumedActivity=ActivityRecord io.aoyuon.dsh.engine",
               "framestats": FRAMESTATS})
        self.assertEqual(payload["frames"], 3)
        self.assertIn("FRAMESTATS frames=3", markers)

    def test_gfxinfo_framestats_without_a_block_is_red(self):
        with self.assertRaises(device.Failure) as raised:
            self.run_handler(
                "gfxinfo", type("Options", (), {"action": "framestats", "out": ""})(),
                **{"topResumedActivity": "topResumedActivity=ActivityRecord io.aoyuon.dsh.engine"})
        self.assertIn("DEVICE_GFXINFO_FRAMESTATS_MISSING", str(raised.exception))



RELEASE_URL = ("https://github.com/menghuanshiguang/aoyuon-dsh/releases/download/"
               "device-apk-latest/engine-local-debug.apk")
DIGEST = "a" * 64


class ReleaseDownloadTest(unittest.TestCase):
    """241 MB cannot cross one JSON Lines message (20 MB breaks the pipe), so the phone fetches."""

    def channel(self, curl="CURL_RC=0\n", probe=None, listed=""):
        return FakeChannel(default="Success\n", answers={
            "pm list packages": listed,
            "pm path": "package:/data/app/x/base.apk",
            "curl -fL": curl,
            "cut -c1-64": probe if probe is not None else f"bytes=1234\nsha256={DIGEST}\n",
        })

    def install(self, channel, url=RELEASE_URL, digest=DIGEST):
        options = type("Options", (), {"url": url, "sha256": digest})()
        markers = io.StringIO()
        with contextlib.redirect_stderr(markers):
            payload = device.do_install(channel, options)
        return payload, channel, markers.getvalue()

    def test_the_download_is_single_shot_and_bounded(self):
        payload, channel, markers = self.install(self.channel())
        curl = next(c for c in channel.commands if c.startswith("curl "))
        self.assertIn("-fL", curl)
        self.assertIn("--max-redirs 3", curl)
        self.assertIn(f"-m {device.CURL_SECONDS}", curl)
        self.assertIn("-o /data/local/tmp/aoyuon/app.apk", curl)
        self.assertIn(payload["url"], curl)
        self.assertNotIn("push", " | ".join(channel.commands))
        self.assertIn("DEVICE_DOWNLOAD bytes=1234", markers)

    def test_only_our_own_release_prefix_is_accepted(self):
        for url in ("http://evil.example/engine-local-debug.apk",
                    "https://github.com/someone-else/aoyuon-dsh/releases/download/device-apk-latest/x.apk",
                    "https://github.com/menghuanshiguang/aoyuon-dsh/releases/download/other-tag/x.apk",
                    "https://github.com/menghuanshiguang/aoyuon-dsh/releases/download/device-apk-latest/../../x",
                    ""):
            with self.subTest(url=url):
                channel = self.channel()
                with self.assertRaises(device.Failure) as raised:
                    self.install(channel, url=url)
                self.assertIn("DEVICE_URL_NOT_ALLOWED", str(raised.exception))
                self.assertEqual(channel.commands, [])

    def test_a_malformed_checksum_is_refused_before_dialling(self):
        for digest in ("", "a" * 63, "a" * 65, "z" * 64, DIGEST + "\nrm -rf /", DIGEST[:-1]):
            with self.subTest(digest=digest[:8]):
                channel = self.channel()
                with self.assertRaises(device.Failure) as raised:
                    self.install(channel, digest=digest)
                self.assertIn("DEVICE_SHA256_INVALID", str(raised.exception))
                self.assertEqual(channel.commands, [])

    def test_an_uppercase_checksum_is_normalised_not_refused(self):
        payload, _, _ = self.install(self.channel(), digest=DIGEST.upper())
        self.assertEqual(payload["sha256"], DIGEST)

    def test_the_downloaded_apk_must_hash_the_same_as_the_one_we_built(self):
        with self.assertRaises(device.Failure) as raised:
            self.install(self.channel(probe=f"bytes=1234\nsha256={'d' * 64}\n"))
        self.assertIn("DEVICE_APK_SHA_MISMATCH", str(raised.exception))

    def test_a_failed_curl_is_red_and_not_an_empty_install(self):
        for curl in ("CURL_RC=22\n", "CURL_RC=28\n", "curl: (7) Failed to connect\n"):
            with self.subTest(curl=curl.strip()):
                channel = self.channel(curl=curl)
                with self.assertRaises(device.Failure) as raised:
                    self.install(channel)
                self.assertIn("DEVICE_DOWNLOAD_FAILED", str(raised.exception))
                self.assertNotIn("pm install", " | ".join(channel.commands))

    def test_zero_bytes_is_red_even_when_the_checksum_line_looks_right(self):
        with self.assertRaises(device.Failure) as raised:
            self.install(self.channel(probe=f"bytes=0\nsha256={DIGEST}\n"))
        self.assertIn("DEVICE_DOWNLOAD_EMPTY", str(raised.exception))

    def test_the_checksum_is_checked_before_the_install(self):
        _, channel, _ = self.install(self.channel())
        probe = next(i for i, c in enumerate(channel.commands) if "cut -c1-64" in c)
        install = next(i for i, c in enumerate(channel.commands) if "pm install -r" in c)
        self.assertLess(probe, install)

    def test_an_oversized_download_is_refused(self):
        original = device.MAX_APK_BYTES
        device.MAX_APK_BYTES = 4
        try:
            with self.assertRaises(device.Failure) as raised:
                self.install(self.channel(probe=f"bytes=5\nsha256={DIGEST}\n"))
            self.assertIn("DEVICE_APK_TOO_LARGE", str(raised.exception))
        finally:
            device.MAX_APK_BYTES = original


class StdoutContractTest(unittest.TestCase):
    """docs/14 §10.2: stdout is exactly one JSON line; markers live on stderr."""

    def test_a_successful_run_prints_one_parseable_json_line(self):
        channel = FakeChannel(answers={"topResumedActivity": "topResumedActivity=ActivityRecord io.aoyuon.dsh.engine"})
        channel.default = "Night mode: auto\n"

        class Context:
            def __enter__(self):
                return channel

            def __exit__(self, *_):
                return False

        original_channel, original_token = device.Channel, os.environ.get("DEVCTL_TOKEN")
        device.Channel = lambda *a, **k: Context()
        os.environ["DEVCTL_TOKEN"] = "test"
        out, err = io.StringIO(), io.StringIO()
        try:
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                code = device.main(["night_mode", "--mode", "yes"])
        finally:
            device.Channel = original_channel
            if original_token is None:
                os.environ.pop("DEVCTL_TOKEN", None)
            else:
                os.environ["DEVCTL_TOKEN"] = original_token
        self.assertEqual(code, 0)
        lines = out.getvalue().strip().splitlines()
        self.assertEqual(len(lines), 1, out.getvalue())
        payload = json.loads(lines[0])
        self.assertTrue(payload["ok"])
        self.assertEqual(payload["method"], "night_mode")
        self.assertIn("NIGHT_MODE_RESTORED original=auto", err.getvalue())


class _Collect:
    def __init__(self, sink):
        self.sink = sink

    def write(self, text):
        self.sink.append(text)

    def flush(self):
        pass


if __name__ == "__main__":
    unittest.main()
