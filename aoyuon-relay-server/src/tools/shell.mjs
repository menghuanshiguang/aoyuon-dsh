/**
 * `shell.exec` - run one command inside the workspace and hand back what it printed.
 *
 * `docs/04 §四` asks for a `cwd` inside the workspace with a timeout and an output cap; `docs/04 §九`
 * warns that a cross-device call fails differently from a local one, so a timeout has to be a named
 * error rather than an empty result that looks like success.
 *
 * `git status` is the reason this exists for M4-R1: the answer has to come from the PC's own git, in
 * the PC's own checkout, or it proves nothing.
 */

import { spawn } from "node:child_process";
import { RelayError, resolveInside } from "./fs.mjs";

export const DEFAULT_TIMEOUT_MS = 30_000;
export const DEFAULT_MAX_BYTES = 256 * 1024;

/** `shell.exec` - `{ cmd, cwd?, timeoutMs?, maxBytes? }` -> `{ exitCode, stdout, stderr, truncated }`. */
export function shellExecTool(root, { cmd, cwd = ".", timeoutMs, maxBytes } = {}) {
  if (typeof cmd !== "string" || cmd.trim().length === 0) {
    throw new RelayError("BAD_ARGUMENT", "cmd is empty");
  }
  const workdir = resolveInside(root, cwd);
  const limit = Number.isFinite(maxBytes) && maxBytes > 0 ? maxBytes : DEFAULT_MAX_BYTES;
  const timeout = Number.isFinite(timeoutMs) && timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;

  return new Promise((resolvePromise, reject) => {
    const windows = process.platform === "win32";
    const shell = windows ? process.env.ComSpec || "cmd.exe" : "/bin/sh";
    const shellArgs = windows ? ["/d", "/s", "/c", cmd] : ["-c", cmd];
    const child = spawn(shell, shellArgs, { cwd: workdir, env: process.env, windowsHide: true });
    let stdout = "";
    let stderr = "";
    let truncated = false;
    let settled = false;

    const timer = setTimeout(() => {
      if (settled) return;
      settled = true;
      child.kill("SIGKILL");
      reject(new RelayError("TIMEOUT", `${cmd} exceeded ${timeout}ms`));
    }, timeout);

    child.stdout.on("data", (chunk) => {
      if (stdout.length >= limit) {
        truncated = true;
        return;
      }
      stdout += chunk.toString("utf8").slice(0, limit - stdout.length);
      if (stdout.length >= limit) truncated = true;
    });
    child.stderr.on("data", (chunk) => {
      if (stderr.length >= limit) return;
      stderr += chunk.toString("utf8").slice(0, limit - stderr.length);
    });
    child.on("error", (error) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      reject(new RelayError("EXEC_FAILED", String(error?.message ?? error)));
    });
    child.on("close", (exitCode) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      resolvePromise({ cwd: workdir, exitCode: exitCode ?? -1, stdout, stderr, truncated });
    });
  });
}
