/**
 * M4-R3 on the PC side: the GPU is here, so the tools that use it are here too.
 *
 * `docs/04 §八` "做法一, 工具级" applies as it did for the files: the phone asks for an image, the PC
 * renders it, and nothing in this file knows what DSH is.
 *
 * ComfyUI's API is not one request, it is three:
 *
 *   POST /prompt          -> {prompt_id}          (the queue accepts a graph, it does not run it)
 *   GET  /history/<id>    -> {} while running, then {outputs: {...}} once it is done
 *   GET  /view?...        -> the bytes
 *
 * So `gpu.image` is submit → poll → fetch, with a deadline over the whole thing. Without the poll a
 * caller would have to know ComfyUI, and without the deadline a graph that never finishes would hang
 * the phone's thread forever.
 *
 * Codes are the five from `docs/17 §三` and nothing else: ComfyUI unreachable is RELAY_OFFLINE (same
 * meaning to a caller as the relay being down), a non-2xx answer or a failed graph is JSON_RPC_ERROR
 * with the reason in the message, and the deadline is TIMEOUT. A sixth code would be a contract
 * change, not an implementation detail.
 */

import { createHash } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import { RelayError } from "./fs.mjs";

export const GPU_DEFAULTS = {
  baseUrl: process.env.AOYUON_COMFY_URL || "http://127.0.0.1:8188",
  /** Whole-call deadline. A 512×512 20-step run on a desktop card is seconds, not minutes; a graph
   *  that needs more than this is a graph the caller should ask for with a larger timeout. */
  timeoutMs: Number(process.env.AOYUON_GPU_TIMEOUT_MS || 180_000),
  pollMs: Number(process.env.AOYUON_GPU_POLL_MS || 500),
  maxBytes: Number(process.env.AOYUON_GPU_MAX_BYTES || 16 * 1024 * 1024),
};

async function request(config, path, init = {}) {
  const base = config.baseUrl ?? GPU_DEFAULTS.baseUrl;
  const timeoutMs = config.timeoutMs ?? GPU_DEFAULTS.timeoutMs;
  const url = new URL(path, base);
  let response;
  try {
    response = await fetch(url, { ...init, signal: AbortSignal.timeout(timeoutMs) });
  } catch (error) {
    // A refused connection, a DNS failure, or the abort above: none of them is a refusal by the
    // relay, so it must not read as UNAUTHORIZED on the phone.
    const timedOut = error?.name === "TimeoutError" || error?.cause?.name === "TimeoutError";
    throw new RelayError(
      timedOut ? "TIMEOUT" : "RELAY_OFFLINE",
      `ComfyUI ${path} failed: ${error?.message ?? error}`,
    );
  }
  if (!response.ok) {
    const body = await response.text().catch(() => "");
    throw new RelayError("JSON_RPC_ERROR", `ComfyUI ${path} answered ${response.status}: ${body.slice(0, 300)}`);
  }
  return response;
}

/**
 * `gpu.info`: what is in the machine, so the phone can tell "no GPU configured" from "no relay".
 *
 * `GET /system_stats` is ComfyUI's own report. The fields are passed through rather than renamed,
 * because a caller debugging a render needs the numbers the renderer sees, not a summary of them.
 */
export async function gpuInfoTool(config = {}, _args = {}) {
  const response = await request(config, "/system_stats");
  const stats = await response.json();
  const devices = Array.isArray(stats.devices) ? stats.devices : [];
  return {
    endpoint: config.baseUrl ?? GPU_DEFAULTS.baseUrl,
    comfyui: stats.system?.comfyui_version ?? null,
    python: stats.system?.python_version ?? null,
    devices: devices.map((device) => ({
      name: device.name ?? null,
      type: device.type ?? null,
      vramTotal: device.vram_total ?? null,
      vramFree: device.vram_free ?? null,
    })),
  };
}

/** The canonical txt2img graph, node for node what ComfyUI's own default workflow builds. */
export function buildTextToImageGraph({
  prompt,
  negative = "",
  width = 512,
  height = 512,
  steps = 20,
  cfg = 7,
  seed = 0,
  checkpoint = "v1-5-pruned-emaonly.safetensors",
}) {
  return {
    3: {
      class_type: "KSampler",
      inputs: {
        seed,
        steps,
        cfg,
        sampler_name: "euler",
        scheduler: "normal",
        denoise: 1,
        model: ["4", 0],
        positive: ["6", 0],
        negative: ["7", 0],
        latent_image: ["5", 0],
      },
    },
    4: { class_type: "CheckpointLoaderSimple", inputs: { ckpt_name: checkpoint } },
    5: { class_type: "EmptyLatentImage", inputs: { width, height, batch_size: 1 } },
    6: { class_type: "CLIPTextEncode", inputs: { text: prompt, clip: ["4", 1] } },
    7: { class_type: "CLIPTextEncode", inputs: { text: negative, clip: ["4", 1] } },
    8: { class_type: "VAEDecode", inputs: { samples: ["3", 0], vae: ["4", 2] } },
    9: { class_type: "SaveImage", inputs: { filename_prefix: "aoyuon", images: ["8", 0] } },
  };
}

/** The first image node in a finished history entry, or null while the graph is still running. */
function firstImage(entry) {
  const outputs = entry?.outputs;
  if (!outputs || typeof outputs !== "object") return null;
  for (const output of Object.values(outputs)) {
    const images = output?.images;
    if (Array.isArray(images) && images.length > 0) return images[0];
  }
  return null;
}

/**
 * `gpu.image`: submit, wait, fetch the bytes.
 *
 * The image comes back as base64 with its own sha256, so the phone can check what it received instead
 * of trusting the length. `maxBytes` is a hard cap: a relay that streams an unbounded response into a
 * phone's heap is a relay that can run the phone out of memory.
 */
export async function gpuImageTool(config = {}, args = {}) {
  const prompt = typeof args.prompt === "string" ? args.prompt.trim() : "";
  if (!prompt) throw new RelayError("BAD_ARGUMENT", "gpu.image needs a non-empty prompt");

  const timeoutMs = Number(args.timeoutMs ?? config.timeoutMs ?? GPU_DEFAULTS.timeoutMs);
  const pollMs = Number(config.pollMs ?? GPU_DEFAULTS.pollMs);
  const maxBytes = Number(args.maxBytes ?? config.maxBytes ?? GPU_DEFAULTS.maxBytes);
  const deadline = Date.now() + timeoutMs;

  const graph = buildTextToImageGraph({
    prompt,
    negative: typeof args.negative === "string" ? args.negative : "",
    width: Number(args.width ?? 512),
    height: Number(args.height ?? 512),
    steps: Number(args.steps ?? 20),
    cfg: Number(args.cfg ?? 7),
    seed: Number(args.seed ?? 0),
    checkpoint: typeof args.checkpoint === "string" ? args.checkpoint : undefined,
  });

  const submitted = await request(config, "/prompt", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ prompt: graph, client_id: "aoyuon-relay" }),
  });
  const accepted = await submitted.json();
  const promptId = accepted.prompt_id;
  if (!promptId) throw new RelayError("JSON_RPC_ERROR", "ComfyUI accepted no prompt_id");

  let image = null;
  while (true) {
    const historyResponse = await request(config, `/history/${encodeURIComponent(promptId)}`);
    const history = await historyResponse.json();
    const entry = history[promptId];
    image = firstImage(entry);
    if (image) break;
    if (entry?.status?.status_str === "error") {
      const detail = entry?.status?.messages ?? "the graph failed";
      throw new RelayError("JSON_RPC_ERROR", `ComfyUI reported a failed graph: ${JSON.stringify(detail).slice(0, 300)}`);
    }
    if (Date.now() >= deadline) {
      throw new RelayError("TIMEOUT", `ComfyUI did not finish ${promptId} within ${timeoutMs} ms`);
    }
    await sleep(pollMs);
  }

  const query = new URLSearchParams({
    filename: image.filename,
    subfolder: image.subfolder ?? "",
    type: image.type ?? "output",
  });
  const viewResponse = await request(config, `/view?${query.toString()}`);
  const bytes = Buffer.from(await viewResponse.arrayBuffer());
  if (bytes.length > maxBytes) {
    throw new RelayError("JSON_RPC_ERROR", `image is ${bytes.length} bytes, over the ${maxBytes}-byte cap`);
  }

  return {
    promptId,
    filename: image.filename,
    subfolder: image.subfolder ?? "",
    bytes: bytes.length,
    sha256: createHash("sha256").update(bytes).digest("hex"),
    base64: bytes.toString("base64"),
  };
}
