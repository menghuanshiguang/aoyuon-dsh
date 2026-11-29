import { createHash } from 'node:crypto';
import { readFile, readdir, stat, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { realpathSync } from 'node:fs';
import { parseArgs } from 'node:util';

const defaultScope = '/opt/dsh/nodejs-project/node_modules/@deepseek-ai';
function canonicalJson(value) {
  if (value === null || typeof value === 'string' || typeof value === 'boolean' || Number.isFinite(value)) {
    return value;
  }
  if (Array.isArray(value)) return value.map(canonicalJson);
  if (value && typeof value === 'object' && [Object.prototype, null].includes(Object.getPrototypeOf(value))) {
    return Object.fromEntries(Object.keys(value).sort().map(key => [key, canonicalJson(value[key])]));
  }
  throw new TypeError(`Expected a JSON value, got ${typeof value}`);
}

function exportCodec(codec) {
  const { mode, typeSymbol, jsonSchema, jsonSchemaError } = codec;
  // The installed generator may report an error instead of producing a schema.
  return {
    ...(mode === undefined ? {} : { mode }),
    ...(typeSymbol === undefined ? {} : { typeSymbol }),
    ...(jsonSchema === undefined ? {} : { jsonSchema }),
    ...(jsonSchemaError === undefined ? {} : { jsonSchemaError }),
  };
}

async function descriptorPaths(scope) {
  const paths = [];
  for (const entry of (await readdir(scope)).sort()) {
    const file = join(scope, entry, 'lib', 'typert.remote-client.js');
    try {
      if ((await stat(file)).isFile()) paths.push(file);
    } catch (error) {
      if (error.code !== 'ENOENT' && error.code !== 'ENOTDIR') throw error;
    }
  }
  if (!paths.length) throw new Error(`No Remote descriptors found in ${scope}`);
  return paths;
}

export async function collectProtocol(scope) {
  const manifest = JSON.parse(await readFile(join(scope, 'dsh', 'package.json'), 'utf8'));
  if (manifest.name !== '@deepseek-ai/dsh' || typeof manifest.version !== 'string' || !manifest.version) {
    throw new Error(`Invalid DSH package manifest in ${scope}`);
  }

  const paths = await descriptorPaths(scope);
  const methods = new Map();
  for (const file of paths) {
    try {
      const { spec } = (await import(pathToFileURL(file).href)).TYPERT_REMOTE;
      if (typeof spec.package !== 'string' || !spec.methods || Array.isArray(spec.methods) || typeof spec.methods !== 'object') {
        throw new Error('Invalid TYPERT_REMOTE.spec');
      }
      for (const [name, method] of Object.entries(spec.methods)) {
        if (methods.has(name)) throw new Error(`Duplicate method ${name}`);
        const mode = method.mode ?? 'unary';
        if (mode !== 'unary' && mode !== 'stream') throw new Error(`Unsupported mode for ${name}: ${mode}`);
        methods.set(name, canonicalJson({
          name,
          package: spec.package,
          service: method.service,
          mode,
          ...(method.description === undefined ? {} : { description: method.description }),
          parameters: method.parameters.map(({ name, source, codec }) => ({
            name,
            source,
            ...(codec === undefined ? {} : { codec: exportCodec(codec) }),
          })),
          ...(method.result === undefined ? {} : { result: exportCodec(method.result) }),
        }));
      }
    } catch (error) {
      throw new Error(`Cannot export ${file}: ${error.message}`, { cause: error });
    }
  }
  if (!methods.size) throw new Error(`No Remote methods found in ${scope}`);

  const sortedMethods = [...methods.keys()].sort().map(name => methods.get(name));
  const descriptorHash = hashMethods(sortedMethods);
  return {
    schema: 1,
    dshVersion: manifest.version,
    methodCount: sortedMethods.length,
    descriptorHash,
    methods: sortedMethods,
  };
}

async function exportProtocol(scope, out) {
  const protocol = await collectProtocol(scope);
  await writeFile(out, `${JSON.stringify(protocol, null, 2)}\n`, 'utf8');
  const packages = new Set(protocol.methods.map(method => method.package)).size;
  const unary = protocol.methods.filter(method => method.mode === 'unary').length;
  console.log(`dshVersion=${protocol.dshVersion} packages=${packages} methodCount=${protocol.methodCount} unary=${unary} stream=${protocol.methodCount - unary}`);
  console.log(`descriptorHash=${protocol.descriptorHash}`);
}

export function hashMethods(methods) {
  return createHash('sha256').update(JSON.stringify(canonicalJson(methods))).digest('hex');
}

if (process.argv[1] && pathToFileURL(realpathSync(process.argv[1])).href === import.meta.url) {
  const { values } = parseArgs({
    options: {
      scope: { type: 'string', default: defaultScope },
      out: { type: 'string', default: 'protocol.json' },
    },
  });
  await exportProtocol(resolve(values.scope), resolve(values.out));
}
