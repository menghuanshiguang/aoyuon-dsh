/**
 * R1 over the transport the phone actually uses.
 *
 * The stdio tests in `r1.test.mjs` prove the tools and the authorisation; this one proves the phone
 * can reach them at all, because a device cannot spawn a process on the PC. It also pins the two
 * properties `docs/17 §四` judges and that a fake transport would hide:
 *
 *   - R1-4: the call *immediately after* a revoke is refused, on the same open socket, with no
 *     reconnect in between;
 *   - R1-2: what `fs.read` returns is the byte string that `fs.write` reported a sha256 for, not a
 *     re-encoding of it.
 */

import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createConnection } from "node:net";
import { createInterface } from "node:readline";
import { listen } from "../src/server.mjs";
import { TokenStore } from "../src/auth.mjs";

const TOKEN = "tcp-test-token-0123456789";

/** A client that sends one JSON-RPC request per line and waits for the reply with the same id. */
function connect(port) {
  const socket = createConnection({ host: "127.0.0.1", port });
  socket.setEncoding("utf8");
  const lines = createInterface({ input: socket, terminal: false });
  const pending = new Map();
  const seen = [];

  lines.on("line", (line) => {
    const message = JSON.parse(line);
    seen.push(message);
    const resolve = pending.get(message.id);
    if (resolve) {
      pending.delete(message.id);
      resolve(message);
    }
  });

  let nextId = 1;
  return {
    socket,
    seen,
    call(method, params) {
      const id = nextId++;
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error(`no reply for ${method} (id=${id})`)), 5000);
        pending.set(id, (message) => {
          clearTimeout(timer);
          resolve(message);
        });
        socket.write(JSON.stringify({ jsonrpc: "2.0", id, method, params }) + "\n");
      });
    },
    close() {
      lines.close();
      socket.destroy();
    },
  };
}

test("a device call over TCP: write, read back, then a revoked token is refused on the spot", async () => {
  const root = await mkdtemp(join(tmpdir(), "aoyuon-tcp-"));
  const tokens = new TokenStore();
  tokens.grant(TOKEN, { device: "tcp-test", allowedTools: ["*"] });

  const server = listen({ root, tokens, port: 0 });
  await new Promise((resolve) => server.once("listening", resolve));
  const port = server.address().port;

  const client = connect(port);
  try {
    const init = await client.call("initialize", {});
    assert.equal(init.result.serverInfo.name, "aoyuon-relay-server");

    // 1. write, and believe the sha the server reports
    const write = await client.call("tools/call", {
      name: "fs.write",
      arguments: { path: "hello.txt", content: "hi\n" },
      _meta: { token: TOKEN },
    });
    const written = JSON.parse(write.result.content[0].text);
    const expected = createHash("sha256").update("hi\n").digest("hex");
    assert.equal(written.sha256, expected);
    assert.equal(written.bytesWritten, 3);

    // 2. read back over the same socket, and compare bytes rather than a length
    const read = await client.call("tools/call", {
      name: "fs.read",
      arguments: { path: "hello.txt" },
      _meta: { token: TOKEN },
    });
    const back = JSON.parse(read.result.content[0].text);
    assert.equal(back.content, "hi\n");
    assert.equal(createHash("sha256").update(back.content).digest("hex"), written.sha256);

    // 3. revoke, and make the very next call on this same connection
    assert.equal(tokens.revoke(TOKEN), true);
    const refused = await client.call("tools/call", {
      name: "fs.read",
      arguments: { path: "hello.txt" },
      _meta: { token: TOKEN },
    });

    assert.equal(refused.error, undefined, "a refusal is a result, not a JSON-RPC error");
    assert.equal(refused.result.isError, true);
    assert.equal(JSON.parse(refused.result.content[0].text).code, "UNAUTHORIZED");
  } finally {
    client.close();
    server.close();
    await rm(root, { recursive: true, force: true });
  }
});

test("a bad token is refused before any tool runs", async () => {
  const root = await mkdtemp(join(tmpdir(), "aoyuon-tcp-"));
  const tokens = new TokenStore();
  tokens.grant(TOKEN, { device: "tcp-test", allowedTools: ["fs.read"] });
  const server = listen({ root, tokens, port: 0 });
  await new Promise((resolve) => server.once("listening", resolve));
  const client = connect(server.address().port);

  try {
    const answer = await client.call("tools/call", {
      name: "fs.write",
      arguments: { path: "nope.txt", content: "x" },
      _meta: { token: "not-the-token-0000000000" },
    });
    assert.equal(JSON.parse(answer.result.content[0].text).code, "UNAUTHORIZED");
  } finally {
    client.close();
    server.close();
    await rm(root, { recursive: true, force: true });
  }
});
