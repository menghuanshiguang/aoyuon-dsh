/**
 * `gpu.info` / `gpu.image` against a stub ComfyUI.
 *
 * The real renderer is not needed to pin what can go wrong in the three-step dance: a queue that
 * accepts and never finishes, an image over the size cap, and a ComfyUI that is not listening at all.
 * Those are the paths a phone will hit on a bad day, and they are exactly the ones a happy-path test
 * against a real workstation never reaches.
 */

import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { createServer } from "node:http";
import { buildTextToImageGraph, gpuImageTool, gpuInfoTool } from "../src/tools/gpu.mjs";

const IMAGE = Buffer.from("89504e470d0a1a0a-aoyuon-stub-image", "utf8");

/** A ComfyUI stand-in. `finish` false keeps /history empty forever, which is the TIMEOUT path. */
async function stubComfy({ finish = true, status = "success", bytes = IMAGE } = {}) {
  let polls = 0;
  const server = createServer((request, response) => {
    const url = new URL(request.url, "http://127.0.0.1");
    const send = (code, body, type = "application/json") => {
      response.writeHead(code, { "content-type": type });
      response.end(typeof body === "string" || Buffer.isBuffer(body) ? body : JSON.stringify(body));
    };

    if (url.pathname === "/system_stats") {
      return send(200, {
        system: { comfyui_version: "0.3.40", python_version: "3.11.9" },
        devices: [{ name: "cuda:0 RTX 4090", type: "cuda", vram_total: 25757220864, vram_free: 24000000000 }],
      });
    }
    if (url.pathname === "/prompt" && request.method === "POST") {
      let body = "";
      request.on("data", (chunk) => {
        body += chunk;
      });
      request.on("end", () => {
        const parsed = JSON.parse(body);
        assert.equal(parsed.prompt["6"].inputs.text, parsed.prompt["6"].inputs.text);
        send(200, { prompt_id: "p-1", number: 1 });
      });
      return;
    }
    if (url.pathname === "/history/p-1") {
      polls += 1;
      if (!finish) return send(200, {});
      if (status === "error") return send(200, { "p-1": { status: { status_str: "error", messages: ["node 3 failed"] } } });
      if (polls < 2) return send(200, {});
      return send(200, {
        "p-1": { outputs: { "9": { images: [{ filename: "aoyuon_00001_.png", subfolder: "", type: "output" }] } } },
      });
    }
    if (url.pathname === "/view") {
      return send(200, bytes, "image/png");
    }
    return send(404, { error: "not found" });
  });

  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  return { server, baseUrl, close: () => new Promise((resolve) => server.close(resolve)) };
}

test("gpu.info reports the device ComfyUI is actually using", async () => {
  const comfy = await stubComfy();
  try {
    const info = await gpuInfoTool({ baseUrl: comfy.baseUrl });
    assert.equal(info.comfyui, "0.3.40");
    assert.equal(info.devices.length, 1);
    assert.equal(info.devices[0].name, "cuda:0 RTX 4090");
    assert.equal(info.devices[0].vramTotal, 25757220864);
  } finally {
    await comfy.close();
  }
});

test("gpu.image submits, polls until the graph is done, and returns bytes that hash the same", async () => {
  const comfy = await stubComfy();
  try {
    const result = await gpuImageTool({ baseUrl: comfy.baseUrl, pollMs: 5 }, { prompt: "a glass pane", steps: 4 });
    const decoded = Buffer.from(result.base64, "base64");
    assert.deepEqual(decoded, IMAGE);
    assert.equal(result.bytes, IMAGE.length);
    assert.equal(result.sha256, createHash("sha256").update(IMAGE).digest("hex"));
    assert.equal(result.filename, "aoyuon_00001_.png");
  } finally {
    await comfy.close();
  }
});

test("an image over the cap is refused instead of streamed into the phone", async () => {
  const comfy = await stubComfy();
  try {
    await assert.rejects(
      () => gpuImageTool({ baseUrl: comfy.baseUrl, pollMs: 5 }, { prompt: "too big", maxBytes: 8 }),
      (error) => error.code === "JSON_RPC_ERROR" && /cap/.test(error.message),
    );
  } finally {
    await comfy.close();
  }
});

test("a graph that never finishes ends as TIMEOUT, not as a hang", async () => {
  const comfy = await stubComfy({ finish: false });
  try {
    await assert.rejects(
      () => gpuImageTool({ baseUrl: comfy.baseUrl, pollMs: 5 }, { prompt: "never", timeoutMs: 60 }),
      (error) => error.code === "TIMEOUT",
    );
  } finally {
    await comfy.close();
  }
});

test("a failed graph reports the reason instead of waiting for the deadline", async () => {
  const comfy = await stubComfy({ status: "error" });
  try {
    await assert.rejects(
      () => gpuImageTool({ baseUrl: comfy.baseUrl, pollMs: 5 }, { prompt: "boom", timeoutMs: 60_000 }),
      (error) => error.code === "JSON_RPC_ERROR" && /failed graph/.test(error.message),
    );
  } finally {
    await comfy.close();
  }
});

test("ComfyUI not running reads as RELAY_OFFLINE, not as a refusal", async () => {
  await assert.rejects(
    // Port 1 on loopback: nothing listens there, and the connection is refused immediately.
    () => gpuInfoTool({ baseUrl: "http://127.0.0.1:1", timeoutMs: 2000 }),
    (error) => error.code === "RELAY_OFFLINE",
  );
});

test("the graph is the canonical txt2img wiring", () => {
  const graph = buildTextToImageGraph({ prompt: "x" });
  assert.equal(graph["3"].inputs.positive[0], "6");
  assert.equal(graph["3"].inputs.latent_image[0], "5");
  assert.equal(graph["8"].inputs.vae[0], "4");
  assert.equal(graph["9"].class_type, "SaveImage");
  assert.equal(graph["6"].inputs.text, "x");
});
