/**
 * What M4-R1 has to prove, asserted on the PC side: `docs/17 §四` R1-1 .. R1-4.
 *
 * These run against the same handler object the stdio loop uses, because a test that calls the tool
 * functions directly would skip the authorisation step - and the authorisation step is exactly what
 * R1-4 measures.
 *
 *   node --test aoyuon-relay-server/test/
 */

import assert from "node:assert/strict";
import { mkdtemp, readFile, rm, stat } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, before, describe, test } from "node:test";

import { PairingCodes, TokenStore } from "../src/auth.mjs";
import { TOOLS, createServer } from "../src/server.mjs";

const DEVICE_TOKEN = "test-token-0123456789abcdef";

let workspace;

before(async () => {
  workspace = await mkdtemp(join(tmpdir(), "aoyuon-relay-"));
});

after(async () => {
  if (workspace) await rm(workspace, { recursive: true, force: true });
});

const OPERATOR_TOKEN = "operator-token-0123456789";

function server({ allowedTools = ["fs.write", "fs.read", "shell.exec"] } = {}) {
  const tokens = new TokenStore()
    .grant(DEVICE_TOKEN, { device: "unit", allowedTools })
    .grant(OPERATOR_TOKEN, { device: "operator", allowedTools: [], admin: true });
  return { handle: createServer({ root: workspace, tokens }), tokens };
}

const control = (handle, method, params) =>
  handle({ jsonrpc: "2.0", id: 99, method, params });

const call = (handle, name, args, token = DEVICE_TOKEN) =>
  handle({ jsonrpc: "2.0", id: 1, method: "tools/call", params: { name, arguments: args, _meta: { token } } });

const payload = (response) => JSON.parse(response.result.content[0].text);

describe("R1-1 write a file in the PC workspace", () => {
  test("the PC's own filesystem can see it, at the size that was reported", async () => {
    const { handle } = server();
    const content = "R1 第一件事：在 PC 工作区建文件\n第二行\n";
    const response = await call(handle, "fs.write", { path: "notes/r1.txt", content });
    const body = payload(response);

    assert.equal(body.bytesWritten, Buffer.byteLength(content));
    assert.equal(body.sha256.length, 64);

    const onDisk = await readFile(join(workspace, "notes/r1.txt"));
    assert.equal(onDisk.length, body.bytesWritten);
    assert.equal(onDisk.toString("utf8"), content);

    const info = await stat(join(workspace, "notes/r1.txt"));
    assert.equal(info.size, body.bytesWritten);
  });
});

describe("R1-2 read it back", () => {
  test("the bytes match by sha256, not by eye", async () => {
    const { handle } = server();
    const content = "读回要逐字节相同，所以比 sha256\n";
    const written = payload(await call(handle, "fs.write", { path: "notes/roundtrip.txt", content }));
    const read = payload(await call(handle, "fs.read", { path: "notes/roundtrip.txt" }));

    assert.equal(read.content, content);
    assert.equal(read.bytes, written.bytesWritten);
    assert.equal(read.sha256, written.sha256);
  });
});

describe("R1-3 run git status in the workspace", () => {
  test("the answer comes from the PC's own git", async () => {
    const { handle } = server();
    await call(handle, "fs.write", { path: "tracked/hello.txt", content: "hello\n" });

    const init = payload(await call(handle, "shell.exec", { cmd: "git init -q . && git status --porcelain" }));
    assert.equal(init.exitCode, 0, init.stderr);
    // A brand new repository with an untracked directory: porcelain reports it with `??`.
    assert.match(init.stdout, /\?\? tracked\//);

    const direct = payload(await call(handle, "shell.exec", { cmd: "git status --porcelain" }));
    assert.equal(direct.stdout, init.stdout, "a second call must give the same answer");
  });

  test("a command outside the workspace is refused before it runs", async () => {
    const { handle } = server();
    const response = await call(handle, "shell.exec", { cmd: "pwd", cwd: "../../.." });
    assert.equal(response.result.isError, true);
    assert.equal(payload(response).code, "PATH_OUTSIDE_WORKSPACE");
  });
});

describe("R1-4 a revoked token is refused on the very next call", () => {
  test("revoke, then call again with no reconnect in between", async () => {
    const { handle, tokens } = server();

    const before = await call(handle, "fs.read", { path: "nothing-here.txt" });
    // Reading a missing file is an error, but it is not an authorisation error - which is the point:
    // the token worked a moment ago.
    assert.equal(payload(before).code, "ENOENT");

    assert.equal(tokens.revoke(DEVICE_TOKEN), true);
    assert.equal(tokens.isRevoked(DEVICE_TOKEN), true);

    const after = await call(handle, "fs.read", { path: "nothing-here.txt" });
    assert.equal(after.result.isError, true);
    assert.equal(payload(after).code, "UNAUTHORIZED");
  });

  test("the allow-list is enforced per tool, not per token", async () => {
    const { handle } = server({ allowedTools: ["fs.read"] });
    const denied = await call(handle, "fs.write", { path: "x.txt", content: "x" });
    assert.equal(payload(denied).code, "TOOL_NOT_ALLOWED");
  });
});

describe("workspace confinement", () => {
  test("an absolute path outside the root is refused", async () => {
    const { handle } = server();
    const response = await call(handle, "fs.write", { path: "/etc/aoyuon-should-not-exist", content: "x" });
    assert.equal(payload(response).code, "PATH_OUTSIDE_WORKSPACE");
  });

  test("a sibling directory whose name shares the root's prefix is not inside it", async () => {
    const { handle } = server();
    const response = await call(handle, "fs.write", { path: `../${workspace.split("/").pop()}-evil/x.txt`, content: "x" });
    assert.equal(payload(response).code, "PATH_OUTSIDE_WORKSPACE");
  });
});

describe("R1-4 over the wire: revocation is a control method", () => {
  test("the operator revokes, and the very next call from that device is refused", async () => {
    const { handle } = server();

    const first = await call(handle, "fs.write", { path: "wire/one.txt", content: "one\n" });
    assert.equal(first.result.isError, false, "the token works before the revoke");

    const revoked = await control(handle, "aoyuon.revokeToken", {
      token: DEVICE_TOKEN,
      _meta: { token: OPERATOR_TOKEN },
    });
    assert.deepEqual(revoked.result, { revoked: true, remaining: 1 });

    const second = await call(handle, "fs.write", { path: "wire/two.txt", content: "two\n" });
    assert.equal(second.result.isError, true);
    assert.equal(payload(second).code, "UNAUTHORIZED");
  });

  test("a device token cannot revoke anything, including itself", async () => {
    const { handle } = server();
    const attempt = await control(handle, "aoyuon.revokeToken", {
      token: DEVICE_TOKEN,
      _meta: { token: DEVICE_TOKEN },
    });
    assert.equal(payload(attempt).code, "TOOL_NOT_ALLOWED");

    const stillWorks = await call(handle, "fs.read", { path: "does-not-exist.txt" });
    assert.equal(payload(stillWorks).code, "ENOENT", "the device token is untouched");
  });

  test("the control method is not advertised to the phone", async () => {
    const { handle } = server();
    const list = await handle({ jsonrpc: "2.0", id: 3, method: "tools/list", params: {} });
    const names = list.result.tools.map((tool) => tool.name);
    assert.ok(!names.includes("aoyuon.revokeToken"), "the phone must not see the control method");
    assert.deepEqual(names, TOOLS.map((tool) => tool.name));
  });
});

describe("MCP surface", () => {
  test("initialize and tools/list answer as an MCP client expects", async () => {
    const { handle } = server();
    const init = await handle({ jsonrpc: "2.0", id: 1, method: "initialize", params: {} });
    assert.equal(init.result.protocolVersion, "2024-11-05");
    assert.ok(init.result.capabilities.tools);

    const list = await handle({ jsonrpc: "2.0", id: 2, method: "tools/list", params: {} });
    assert.deepEqual(list.result.tools.map((t) => t.name), TOOLS.map((t) => t.name));
  });
});

describe("pairing codes", () => {
  test("a code is six characters, single use, and dies when it expires", () => {
    let now = 1_000_000;
    const codes = new PairingCodes(() => now);
    const code = codes.issue(60_000);
    assert.equal(code.length, 6);
    assert.equal(codes.consume(code), true);
    assert.throws(() => codes.consume(code), /never issued or was already used/);

    const stale = codes.issue(1_000);
    now += 2_000;
    assert.throws(() => codes.consume(stale), /expired/);
  });
});
