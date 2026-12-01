import { randomBytes } from 'node:crypto';
import { existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join, isAbsolute } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = dirname(fileURLToPath(import.meta.url));
const state = process.argv[2];
process.env.DSH_HOME = join(state, 'dsh');
process.env.DSH_TELEMETRY_DISABLED = '1';
process.env.TMPDIR = join(state, 'tmp');
process.chdir(state);
console.log(`process.versions.node=${process.versions.node} platform=${process.platform} arch=${process.arch}`);

function publishLocalEndpoint(ctx, descriptorHash) {
  const server = ctx.get('webServer');
  const connection = ctx.get('connection');
  if (!server || !connection) throw new Error('DSH web services unavailable');
  const base = new URL(server.getOrigin());
  if (base.hostname !== '127.0.0.1' || base.protocol !== 'http:' || !base.port) {
    throw new Error('DSH did not bind the requested loopback address');
  }

  // Let DSH issue a normal operator cookie. Its launch URL stays in memory and
  // is never sent over the network. The cookie goes through a private pipe only.
  const connectUrl = new URL(connection.authenticatedUrl(new URL('/connect', base)));
  let status;
  let cookie;
  connection.authorizeConnect({ method: 'GET', url: connectUrl.pathname + connectUrl.search,
    headers: { host: base.host } }, {
    writeHead(code, headers) {
      status = code;
      cookie = headers['set-cookie']?.split(';', 1)[0];
    },
    end() {},
  });
  if (status !== 302 || !cookie) throw new Error('DSH operator admission failed');

  server.register({ kind: 'exact', name: 'aoyuon-health', path: '/aoyuon/health',
    handler(req, res) {
      const rejection = connection.requestRejection(req) ?? (req.method === 'GET' ? 200 : 405);
      res.writeHead(rejection, { 'content-type': 'application/json', 'cache-control': 'no-store' });
      res.end(rejection === 200 ? JSON.stringify({ descriptorHash }) : undefined);
    },
  });
  const readyFd = Number(process.argv[4]);
  if (!Number.isSafeInteger(readyFd) || readyFd < 3) throw new Error('Missing local endpoint pipe');
  writeFileSync(readyFd, `${base.port}\n${cookie}\n`, 'utf8');
}

function verifyAndroidBinding(libraryDir) {
  if (!libraryDir || !isAbsolute(libraryDir)) throw new Error('Missing Android native library directory');
  process.env.AOYUON_NATIVE_LIBRARY_DIR = libraryDir;
  const require = createRequire(import.meta.url);
  // Load the installed APK library directly before the upstream entry can aggregate loader errors.
  const packaged = require(`node-addon-require-builtin-android-${process.arch}`);
  const addon = require('node-addon-require-builtin');
  const { backend, abi, bindingPath, bindingSource } = addon.getBindingInfo();
  if (backend !== 'nodeabi' || abi !== `node-v${process.versions.modules}` ||
      bindingPath !== packaged.bindingPath || bindingSource !== 'optional-package') {
    throw new Error('DSH did not select the packaged Android binding');
  }
  const esm = addon.requireBuiltin('internal/modules/esm/loader');
  if (typeof esm?.getOrInitializeCascadedLoader !== 'function') {
    throw new Error('DSH binding could not resolve the Node ESM loader');
  }
  console.log(`DSH Android binding arch=${process.arch} backend=${backend} abi=${abi} source=${bindingSource}`);
}

let phase = 'Android binding';
try {
  if (process.platform === 'android') verifyAndroidBinding(process.argv[3]);
  phase = 'descriptors';
  const { collectProtocol } = await import('./export-descriptors.mjs');
  const snapshot = await collectProtocol(join(root, 'node_modules', '@deepseek-ai'));
  phase = 'profile import';
  const { loadLayeredEnv } = await import('@deepseek-ai/dsh-app-boot');
  const { runProfile } = await import('@deepseek-ai/dsh/profile-boot');
  const patchFiles = [join(root, 'android.patch.yml')];
  const livePort = Number(process.argv[5] ?? '0');
  if (livePort !== 0) {
    phase = 'live model credential handoff';
    const { receiveApiKey } = await import('./live-credential.mjs');
    process.env.DEEPSEEK_API_KEY = await receiveApiKey(livePort, process.argv[6] ?? '');
    // The launch that proves the model round-trip asks for the read-only fixture preset and a
    // fresh marker file. A normal launch only needs the key handed in above: the owner's own
    // conversations keep the full tool set.
    if (existsSync(join(state, 'aoyuon-live-test'))) {
      const livePatch = join(root, 'live-read.patch.yml');
      if (existsSync(livePatch)) patchFiles.push(livePatch);
      // The prompt never contains this fresh marker. A successful read proves real tool execution.
      writeFileSync(join(state, 'aoyuon-m1-fixture.txt'), `AOYUON_M1_FIXTURE=${randomBytes(12).toString('hex')}\n`, { mode: 0o600 });
    }
  }
  phase = 'profile startup';
  // DSH's credential resolver uses the frozen launch environment. Keep the CI
  // credential out of both persistent stores and the environment of child processes.
  const environment = loadLayeredEnv('dsh');
  if (livePort !== 0) delete process.env.DEEPSEEK_API_KEY;
  const { ctx } = await runProfile({ profile: 'web', environment,
    patchFiles, args: ['--host', '127.0.0.1', '--port', '0', '--no-open'] });
  console.log(`DSH profile entry executed version=${snapshot.dshVersion}`);
  phase = 'local endpoint handoff';
  publishLocalEndpoint(ctx, snapshot.descriptorHash);
} catch (error) {
  // Keep credentials and launch URLs out of device logs.
  const message = String(error?.message ?? '');
  // The preflight loads only the app's local libraries. Its errors are useful
  // linker diagnostics and precede profile configuration and authentication.
  const cause = phase === 'Android binding' ? message : error?.code ?? error?.name ?? 'unknown';
  console.error(`DSH bootstrap failed at ${phase}: ${cause}`);
  process.exit(1);
}
