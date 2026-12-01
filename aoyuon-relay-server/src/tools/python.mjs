/**
 * `python.exec` - run a Python snippet with the PC's own interpreter.
 *
 * `docs/07` R2 is exactly this: the phone sends code, the PC answers with the version of *its*
 * Python. A code path that quietly used a bundled interpreter would prove nothing, so the tool
 * reports the interpreter it spawned and the version it saw.
 */

import { spawn } from "node:child_process";
import { RelayError, resolveInside } from "./fs.mjs";

export const DEFAULT_TIMEOUT_MS = 60_000;
export const MAX_STDOUT = 256 * 1024;

/** `python.exec` - `{ code, cwd?, timeoutMs? }` -> `{ exitCode, stdout, stderr, interpreter }`. */
export function pythonExecTool(root, { code, cwd = ".", timeoutMs } = {}) {
  if (typeof code !== "string" || code.trim().length === 0) {
    throw new RelayError("BAD_ARGUMENT", "code is empty");
  }
  const workdir = resolveInside(root, cwd);
  const timeout = Number.isFinite(timeoutMs) && timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
  const windows = process.platform === "win32";
  const interpreter = windows ? "python" : "python3";

  return new Promise((resolvePromise, reject) => {
    const child = spawn(interpreter, ["-c", code], {
      cwd: workdir,
      env: process.env,
      windowsHide: true,
    });
    let stdout = "";
    let stderr = "";
    let settled = false;

    const timer = setTimeout(() => {
      if (settled) return;
      settled = true;
      child.kill("SIGKILL");
      reject(new RelayError("TIMEOUT", `${interpreter} exceeded ${timeout}ms`));
    }, timeout);

    child.stdout.on("data", (chunk) => {
      if (stdout.length >= MAX_STDOUT) return;
      stdout += chunk.toString("utf8").slice(0, MAX_STDOUT - stdout.length);
    });
    child.stderr.on("data", (chunk) => {
      stderr += chunk.toString("utf8").slice(0, 64 * 1024);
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
      resolvePromise({ exitCode, stdout: stdout.trimEnd(), stderr: stderr.trimEnd(), interpreter });
    });
  });
}
