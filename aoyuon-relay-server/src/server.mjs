#!/usr/bin/env node
/**
 * `aoyuon-relay-server` - the PC side of `docs/04`, as an MCP server over stdio.
 *
 * The phone does not know this is a Relay: `docs/04 §四` is explicit that the phone only sees "a few
 * more tools". So this is a plain MCP server - `initialize`, `tools/list`, `tools/call` - and the
 * only thing that makes it ours is which tools it has and the three authorisation rules in front of
 * them.
 *
 * Transport is a JSON-RPC 2.0 line stream on stdin/stdout. `docs/04 §五` wants `stdio | ws` behind an
 * interface; stdio is the half that needs no deployment, so it is the half that ships first.
 *
 *   AOYUON_RELAY_ROOT    workspace root the tools are confined to (default: cwd)
 *   AOYUON_RELAY_TOKEN   a single token granted `*`, for the first run and for the tests
 *   AOYUON_RELAY_ADMIN_TOKEN  the operator's token; the only one allowed to call aoyuon.revokeToken
 */

import { createInterface } from "node:readline";
import { createServer as createNetServer } from "node:net";
import { pathToFileURL } from "node:url";
import { TokenStore } from "./auth.mjs";
import { RelayError, readFileTool, writeFileTool } from "./tools/fs.mjs";
import { shellExecTool } from "./tools/shell.mjs";
import { pythonExecTool } from "./tools/python.mjs";
import { gpuImageTool, gpuInfoTool } from "./tools/gpu.mjs";

export const PROTOCOL_VERSION = "2024-11-05";

export const TOOLS = [
  {
    name: "fs.write",
    description: "Write a file inside the PC workspace. Returns the path, the byte count and the sha256.",
    inputSchema: {
      type: "object",
      required: ["path", "content"],
      properties: {
        path: { type: "string", description: "Relative to the workspace root." },
        content: { type: "string", description: "UTF-8 text, or base64 when encoding=base64." },
        encoding: { type: "string", enum: ["utf8", "base64"] },
      },
    },
  },
  {
    name: "fs.read",
    description: "Read a file back from the PC workspace. Returns the content, the byte count and the sha256.",
    inputSchema: {
      type: "object",
      required: ["path"],
      properties: {
        path: { type: "string" },
        maxBytes: { type: "integer", minimum: 1 },
        encoding: { type: "string", enum: ["utf8", "base64"] },
      },
    },
  },
  {
    name: "shell.exec",
    description: "Run one command inside the PC workspace with a timeout and an output cap.",
    inputSchema: {
      type: "object",
      required: ["cmd"],
      properties: {
        cmd: { type: "string" },
        cwd: { type: "string", description: "Relative to the workspace root." },
        timeoutMs: { type: "integer", minimum: 1 },
        maxBytes: { type: "integer", minimum: 1 },
      },
    },
  },
  {
    name: "python.exec",
    description: "Run a Python snippet with the PC's own interpreter and report the version it used.",
    inputSchema: {
      type: "object",
      required: ["code"],
      properties: {
        code: { type: "string" },
        cwd: { type: "string" },
        timeoutMs: { type: "integer", minimum: 1 },
      },
    },
  },
  {
    name: "gpu.info",
    description: "Report the PC's NVIDIA GPU: name, total memory and driver version.",
    inputSchema: { type: "object", properties: {} },
  },
  {
    name: "gpu.image",
    description: "Draw a PNG with the PC's Pillow and return it as base64 so it can land on the phone.",
    inputSchema: {
      type: "object",
      properties: { text: { type: "string" }, file: { type: "string" } },
    },
  },
];

/**
 * The control method. `docs/04 §六` says revocation is a PC-side action, and `验收员` found the gap
 * that made R1-4 unprovable over the wire: the stream only had initialize / tools.list / tools.call,
 * so there was no way to revoke anything except by reaching into the process.
 *
 * It is a method rather than a tool on purpose: a tool would show up in `tools/list` and the phone
 * would see it. This one is never listed, and only the operator's token may call it.
 */
const CONTROL_REVOKE = "aoyuon.revokeToken";

const HANDLERS = {
  "fs.write": (root, args) => writeFileTool(root, args),
  "fs.read": (root, args) => readFileTool(root, args),
  "shell.exec": (root, args) => shellExecTool(root, args),
  "python.exec": (root, args) => pythonExecTool(root, args),
  "gpu.info": (root) => gpuInfoTool(root),
  "gpu.image": (root, args) => gpuImageTool(root, args),
};

/**
 * Build the request handler. Exported rather than inlined so the tests exercise exactly the object
 * the stdio loop uses - a test that calls the tools directly would skip the authorisation step, and
 * the authorisation step is the part R1-4 judges.
 */
export function createServer({ root, tokens }) {
  if (!(tokens instanceof TokenStore)) {
    throw new RelayError("BAD_ARGUMENT", "createServer needs a TokenStore");
  }

  return async function handle(request) {
    const { id = null, method, params = {} } = request ?? {};
    const reply = (result) => ({ jsonrpc: "2.0", id, result });
    const fail = (code, message) => ({ jsonrpc: "2.0", id, error: { code, message } });

    try {
      if (method === "initialize") {
        return reply({
          protocolVersion: PROTOCOL_VERSION,
          capabilities: { tools: {} },
          serverInfo: { name: "aoyuon-relay-server", version: "0.1.0" },
        });
      }
      if (method === "tools/list") {
        return reply({ tools: TOOLS });
      }
      if (method === CONTROL_REVOKE) {
        const operator = params._meta?.token ?? "";
        tokens.authorizeAdmin(operator);
        const target = params.token;
        const existed = tokens.revoke(target);
        return reply({ revoked: existed, remaining: tokens.size });
      }
      if (method === "tools/call") {
        const name = params.name;
        const handler = HANDLERS[name];
        if (!handler) {
          return fail(-32602, `unknown tool: ${name}`);
        }
        const token = params._meta?.token ?? params.arguments?.__token ?? "";
        // Authorisation first, every call, no memo: this is what makes revocation immediate.
        tokens.authorize(token, name);
        const result = await handler(root, params.arguments ?? {});
        return reply({
          content: [{ type: "text", text: JSON.stringify(result) }],
          structuredContent: result,
          isError: false,
        });
      }
      return fail(-32601, `unknown method: ${method}`);
    } catch (error) {
      if (error instanceof RelayError) {
        return reply({
          content: [{ type: "text", text: JSON.stringify({ code: error.code, message: error.message }) }],
          isError: true,
        });
      }
      return fail(-32603, String(error?.message ?? error));
    }
  };
}

export function main() {
  const root = process.env.AOYUON_RELAY_ROOT || process.cwd();
  const tokens = new TokenStore();
  const token = process.env.AOYUON_RELAY_TOKEN;
  if (!token) {
    process.stderr.write("AOYUON_RELAY_TOKEN is not set; no device can call this server\n");
  } else {
    tokens.grant(token, { device: "env", allowedTools: ["*"] });
  }
  const adminToken = process.env.AOYUON_RELAY_ADMIN_TOKEN;
  if (adminToken) {
    // The operator's own token: never given out to a phone, only used to revoke one.
    tokens.grant(adminToken, { device: "operator", allowedTools: [], admin: true });
  }
  const handle = createServer({ root, tokens });
  process.stderr.write(`aoyuon-relay-server ready root=${root} tokens=${tokens.size}\n`);

  // One line in, one line out - the same framing over every transport, so `docs/04 §五`'s
  // "pluggable" is a property of this pump rather than of each loop.
  const spec = process.env.AOYUON_RELAY_LISTEN;
  if (spec) {
    const cut = spec.lastIndexOf(":");
    const host = cut > 0 ? spec.slice(0, cut) : "127.0.0.1";
    const port = Number(cut > 0 ? spec.slice(cut + 1) : spec);
    if (!Number.isInteger(port) || port < 0) {
      process.stderr.write(`AOYUON_RELAY_LISTEN is not host:port: ${spec}\n`);
      process.exitCode = 2;
      return;
    }
    const server = listen({ root, tokens, host, port });
    server.on("listening", () => {
      process.stderr.write(
        `aoyuon-relay-server listening ${host}:${server.address().port} root=${root} tokens=${tokens.size}\n`,
      );
    });
    return;
  }

  pump(process.stdin, process.stdout, handle);
}

/** Framing: newline-delimited JSON-RPC. The transport decides where the bytes come from. */
export function pump(input, output, handle) {
  const lines = createInterface({ input, terminal: false });
  lines.on("line", async (line) => {
    if (!line.trim()) return;
    let request;
    try {
      request = JSON.parse(line);
    } catch {
      output.write(JSON.stringify({ jsonrpc: "2.0", id: null, error: { code: -32700, message: "parse error" } }) + "\n");
      return;
    }
    const response = await handle(request);
    output.write(JSON.stringify(response) + "\n");
  });
  return lines;
}

/**
 * The socket half of `docs/04 §五`. The phone cannot spawn a process on the PC, so `stdio` alone can
 * never carry a device call; this is the transport the phone actually uses.
 *
 * Binding defaults to `127.0.0.1` unless the caller names a host: a relay that becomes reachable from
 * the whole network because of a default is how a workspace exposure happens by accident.
 */
export function listen({ root, tokens, host = "127.0.0.1", port = 0 }) {
  const handle = createServer({ root, tokens });
  const server = createNetServer((socket) => {
    socket.setEncoding("utf8");
    socket.on("error", () => socket.destroy());
    pump(socket, socket, handle);
  });
  server.listen(port, host);
  return server;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main();
}
