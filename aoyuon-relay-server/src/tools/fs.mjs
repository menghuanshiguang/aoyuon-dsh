/**
 * The three things M4-R1 has to prove, as functions: write a file in the PC workspace, read it back
 * byte for byte, and run `git status` there.
 *
 * `docs/04 §八` settles the shape: this is "做法一, 工具级" - the PC's files are exposed as tools and
 * DSH's own workspace concept stays on the phone. Nothing here knows about DSH.
 *
 * Two rules that are not negotiable, both from `docs/04 §六`:
 *
 *   1. Every path is resolved against the workspace root and refused if it lands outside it. A tool
 *      that can write anywhere on the PC is not a tool, it is a remote shell with extra steps.
 *   2. Nothing here decides who may call it. Authorisation happens in `auth.mjs` before a tool is
 *      reached, so a bug in a tool cannot widen permissions.
 */

import { createHash } from "node:crypto";
import { mkdir, readFile, stat, writeFile } from "node:fs/promises";
import { dirname, isAbsolute, relative, resolve, sep } from "node:path";

export class RelayError extends Error {
  /**
   * `code` is one of the five in `docs/17 §三`. The message carries the detail; the code is what a
   * caller branches on, so the same code keeps meaning the same thing in both repositories.
   */
  constructor(code, message) {
    super(message);
    this.name = "RelayError";
    this.code = code;
  }
}

const sha256 = (bytes) => createHash("sha256").update(bytes).digest("hex");

/**
 * Turn a Node filesystem error into a `RelayError`, keeping the errno as the code.
 *
 * Without this a missing file surfaces as a JSON-RPC internal error, and the caller cannot tell
 * "there is no such file" from "the relay is broken" - the two need different reactions. Keeping
 * `ENOENT` as the code also means the Android side can branch on the same word it would use locally.
 */
function asRelayError(error) {
  if (error instanceof RelayError) return error;
  const code = typeof error?.code === "string" ? error.code : "IO_ERROR";
  return new RelayError(code, String(error?.message ?? error));
}

/**
 * Resolve `candidate` inside `root`, or refuse.
 *
 * Both the resolved path and the root go through `resolve` first, so `..`, an absolute path, and a
 * symlink-free relative path all end up in the same comparison. The `sep` suffix matters: without it
 * `/work/eviltwin` would pass a prefix test against `/work/evil`.
 */
export function resolveInside(root, candidate) {
  if (typeof candidate !== "string" || candidate.length === 0) {
    throw new RelayError("PATH_OUTSIDE_WORKSPACE", "path is empty");
  }
  const base = resolve(root);
  const full = isAbsolute(candidate) ? resolve(candidate) : resolve(base, candidate);
  if (full !== base && !full.startsWith(base + sep)) {
    throw new RelayError(
      "PATH_OUTSIDE_WORKSPACE",
      `path escapes the workspace: ${relative(base, full) || full}`,
    );
  }
  return full;
}

/** `fs.write` - `{ path, content, encoding? }` -> `{ path, bytesWritten, sha256 }`. */
export async function writeFileTool(root, { path, content, encoding = "utf8" } = {}) {
  const full = resolveInside(root, path);
  const bytes = Buffer.isBuffer(content)
    ? content
    : Buffer.from(String(content ?? ""), encoding === "base64" ? "base64" : "utf8");
  try {
    await mkdir(dirname(full), { recursive: true });
    await writeFile(full, bytes);
  } catch (error) {
    throw asRelayError(error);
  }
  const written = await stat(full);
  if (written.size !== bytes.length) {
    // A short write that reported success would make every later comparison meaningless, so it is
    // an error here rather than a number the caller has to notice.
    throw new RelayError("WRITE_SHORT", `wrote ${written.size} of ${bytes.length} bytes`);
  }
  return { path: full, bytesWritten: bytes.length, sha256: sha256(bytes) };
}

/** `fs.read` - `{ path, maxBytes? }` -> `{ content, bytes, sha256 }`. */
export async function readFileTool(root, { path, maxBytes = 1024 * 1024, encoding = "utf8" } = {}) {
  const full = resolveInside(root, path);
  let bytes;
  try {
    bytes = await readFile(full);
  } catch (error) {
    throw asRelayError(error);
  }
  if (bytes.length > maxBytes) {
    throw new RelayError(
      "TOO_LARGE",
      `${bytes.length} bytes exceeds maxBytes ${maxBytes}`,
    );
  }
  return {
    path: full,
    content: bytes.toString(encoding === "base64" ? "base64" : "utf8"),
    bytes: bytes.length,
    sha256: sha256(bytes),
  };
}
