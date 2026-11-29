import { readFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = dirname(fileURLToPath(import.meta.url));
const state = process.argv[2];
process.env.DSH_HOME = join(state, 'dsh');
process.env.DSH_TELEMETRY_DISABLED = '1';
process.env.TMPDIR = join(state, 'tmp');
process.chdir(state);
console.log(`process.versions.node=${process.versions.node} platform=${process.platform} arch=${process.arch}`);

async function probe(ctx, descriptorHash) {
  const server = ctx.get('webServer');
  const connection = ctx.get('connection');
  if (!server || !connection) throw new Error('DSH web services unavailable');
  const base = new URL(server.getOrigin());
  if (base.hostname !== '127.0.0.1') throw new Error('DSH did not bind the requested loopback address');

  // Run DSH's ordinary authorization in-process. The launch URL never leaves
  // this process and the credential is carried only in the Cookie header on the wire.
  const connectUrl = connection.authenticatedUrl(new URL('/connect', base));
  let status;
  let cookie;
  connection.authorizeConnect({ method: 'GET', url: new URL(connectUrl).pathname + new URL(connectUrl).search,
    headers: { host: base.host } }, {
    writeHead(code, headers) {
      status = code;
      cookie = headers['set-cookie']?.split(';', 1)[0];
    },
    end() {},
  });
  if (status !== 302 || !cookie) throw new Error(`DSH operator admission failed (${status})`);

  const route = '/aoyuon/health';
  const dispose = server.register({ kind: 'exact', name: 'aoyuon-health', path: route,
    handler(req, res) {
      const rejection = connection.requestRejection(req);
      res.writeHead(rejection ?? 200, { 'content-type': 'application/json' });
      res.end(rejection ? '' : JSON.stringify({ descriptorHash }));
    },
  });
  try {
    const expected = JSON.parse(await readFile(join(root, 'expected-contract.json'), 'utf8'));
    const health = await fetch(new URL(route, base), {
      headers: { cookie }, signal: AbortSignal.timeout(5000),
    });
    if (health.status !== 200) throw new Error(`DSH health HTTP ${health.status}`);
    if ((await health.json()).descriptorHash !== expected.descriptorHash) throw new Error('DSH descriptor hash mismatch');
    console.log(`DSH health HTTP ${health.status} descriptorHash=${descriptorHash}`);

    const { default: WebSocket } = await import('ws');
    const mux = new URL('/api/remote.mux', base);
    mux.protocol = 'ws:';
    await new Promise((resolve, reject) => {
      const socket = new WebSocket(mux, { headers: { cookie }, handshakeTimeout: 5000 });
      socket.once('error', reject);
      socket.once('open', () => {
        console.log('DSH WebSocket upgrade accepted /api/remote.mux');
        socket.close();
        resolve();
      });
    });
  } finally {
    dispose();
  }
}

let phase = 'descriptors';
try {
  const { collectProtocol } = await import('./export-descriptors.mjs');
  const snapshot = await collectProtocol(join(root, 'node_modules', '@deepseek-ai'));
  phase = 'profile import';
  const { loadLayeredEnv } = await import('@deepseek-ai/dsh-app-boot');
  const { runProfile } = await import('@deepseek-ai/dsh/profile-boot');
  phase = 'profile startup';
  const { ctx } = await runProfile({ profile: 'web', environment: loadLayeredEnv('dsh'),
    patchFiles: [join(root, 'android.patch.yml')], args: ['--host', '127.0.0.1', '--port', '0', '--no-open'] });
  console.log(`DSH profile entry executed version=${snapshot.dshVersion}`);
  phase = 'health and WebSocket';
  await probe(ctx, snapshot.descriptorHash);
} catch (error) {
  // Keep credentials and launch URLs out of device logs.
  const message = String(error?.message ?? '');
  const cause = message.includes('No usable native binding found for node-addon-require-builtin')
    ? 'node-addon-require-builtin has no usable native binding'
    : error?.code ?? error?.name ?? 'unknown';
  console.error(`DSH bootstrap failed at ${phase}: ${cause}`);
  process.exit(1);
}
