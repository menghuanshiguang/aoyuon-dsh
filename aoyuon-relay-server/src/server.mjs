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
 */

import { createInterface } from "node:readline";
import { TokenStore } from "./auth.mjs";
import { RelayError, readFileTool, writeFileTool } from "./tools/fs.mjs";
import { shellExecTool } from "./tools/shell.mjs";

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
];

const HANDLERS = {
  "fs.write": (root, args) => writeFileTool(root, args),
  "fs.read": (root, args) => readFileTool(root, args),
  "shell.exec": (root, args) => shellExecTool(root, args),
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
  const handle = createServer({ root, tokens });
  process.stderr.write(`aoyuon-relay-server ready root=${root} tokens=${tokens.size}\n`);

  const lines = createInterface({ input: process.stdin, terminal: false });
  lines.on("line", async (line) => {
    if (!line.trim()) return;
    let request;
    try {
      request = JSON.parse(line);
    } catch {
      process.stdout.write(JSON.stringify({ jsonrpc: "2.0", id: null, error: { code: -32700, message: "parse error" } }) + "\n");
      return;
    }
    const response = await handle(request);
    process.stdout.write(JSON.stringify(response) + "\n");
  });
}

if (import.meta.url === `file://${process.argv[1]}`) {
  main();
}
