/**
 * `gpu.info` / `gpu.image` - the PC's GPU, and a picture it draws.
 *
 * `docs/07` R3: the PC's card answers with its name, and the picture it makes comes back to the
 * phone. Both tools live on the PC side; the phone never learns what drew it.
 */

import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { writeFileSync } from "node:fs";
import { join } from "node:path";
import { RelayError, resolveInside } from "./fs.mjs";

/** `gpu.info` - `{}` -> `{ name, memory, driver, raw }`. */
export function gpuInfoTool(root) {
  return new Promise((resolvePromise, reject) => {
    const child = spawn(
      "nvidia-smi",
      ["--query-gpu=name,memory.total,driver_version", "--format=csv,noheader"],
      { windowsHide: true },
    );
    let out = "";
    let err = "";
    child.stdout.on("data", (chunk) => {
      out += chunk.toString("utf8");
    });
    child.stderr.on("data", (chunk) => {
      err += chunk.toString("utf8");
    });
    child.on("error", (error) => {
      reject(new RelayError("EXEC_FAILED", `nvidia-smi not found: ${String(error?.message ?? error)}`));
    });
    child.on("close", (exitCode) => {
      if (exitCode !== 0) {
        reject(new RelayError("EXEC_FAILED", err.trim() || `nvidia-smi exited ${exitCode}`));
        return;
      }
      const line = out.trim().split(/\r?\n/)[0] ?? "";
      const [name, memory, driver] = line.split(",").map((part) => part.trim());
      resolvePromise({ name, memory, driver, raw: line });
    });
  });
}

/**
 * `gpu.image` - `{ text?, file? }` -> `{ path, bytes, sha256, base64 }`.
 *
 * Drawn with the PC's Pillow, written inside the PC workspace, then handed back as base64 so the
 * phone can put the same bytes on its own storage - `docs/07` R3 asks for the picture to land on
 * the phone, not for the phone to know how to draw.
 */
export function gpuImageTool(root, { text = "Aoyuon", file } = {}) {
  const label = typeof text === "string" && text.trim().length > 0 ? text.trim() : "Aoyuon";
  const name = typeof file === "string" && file.trim().length > 0
    ? file.trim()
    : `evidence/gpu-${randomBytes(4).toString("hex")}.png`;
  const target = resolveInside(root, name);
  const script = [
    "from PIL import Image, ImageDraw",
    "w = h = 512",
    "img = Image.new('RGB', (w, h))",
    "d = ImageDraw.Draw(img)",
    "for y in range(h):",
    "    t = y / h",
    "    d.line([(0, y), (w, y)], fill=(int(40 + 60 * t), int(60 + 40 * t), int(200 - 100 * t)))",
    "d.text((42, 238), " + JSON.stringify(label) + ", fill=(255, 255, 255))",
    "d.text((42, 262), 'drawn on the PC', fill=(230, 230, 240))",
    "img.save(" + JSON.stringify(target) + ")",
  ].join("\n");

  return new Promise((resolvePromise, reject) => {
    const windows = process.platform === "win32";
    const interpreter = windows ? "python" : "python3";
    const child = spawn(interpreter, ["-c", script], {
      cwd: root,
      env: process.env,
      windowsHide: true,
    });
    let err = "";
    child.stderr.on("data", (chunk) => {
      err += chunk.toString("utf8");
    });
    child.on("error", (error) => {
      reject(new RelayError("EXEC_FAILED", String(error?.message ?? error)));
    });
    child.on("close", async (exitCode) => {
      if (exitCode !== 0) {
        reject(new RelayError("EXEC_FAILED", err.trim() || `python exited ${exitCode}`));
        return;
      }
      try {
        const { readFileSync, statSync } = await import("node:fs");
        const { createHash } = await import("node:crypto");
        const bytes = readFileSync(target);
        const sha256 = createHash("sha256").update(bytes).digest("hex");
        resolvePromise({
          path: name,
          bytes: statSync(target).size,
          sha256,
          base64: bytes.toString("base64"),
        });
      } catch (error) {
        reject(new RelayError("EXEC_FAILED", String(error?.message ?? error)));
      }
    });
  });
}
