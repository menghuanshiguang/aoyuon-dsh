import assert from 'node:assert/strict';
import { readFile, readdir, stat } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

export function collectGaps(dshVersion, methods) {
  const resultGaps = [];
  const parameterGaps = [];
  const dynamicParameters = [];
  for (const method of [...methods].sort((a, b) => a.name < b.name ? -1 : a.name > b.name ? 1 : 0)) {
    const details = codec => ({
      mode: codec?.mode ?? null,
      typeSymbol: codec?.typeSymbol ?? null,
      jsonSchemaError: codec?.jsonSchemaError ?? null,
    });
    if (method.result?.jsonSchema === undefined) {
      resultGaps.push({ method: method.name, ...details(method.result) });
    }
    for (const { name, codec } of method.parameters) {
      if (codec?.jsonSchema === undefined) {
        parameterGaps.push({ method: method.name, parameter: name, ...details(codec) });
      } else if (Object.keys(codec.jsonSchema).length === 0) {
        dynamicParameters.push({ method: method.name, parameter: name, typeSymbol: codec.typeSymbol ?? null });
      }
    }
  }
  return { dshVersion, resultGaps, parameterGaps, dynamicParameters };
}

export const formatJson = value => `${JSON.stringify(value, null, 2)}\n`;

async function verifyRaw(scope, path) {
  const manifest = JSON.parse(await readFile(join(scope, 'dsh/package.json'), 'utf8'));
  assert.equal(manifest.name, '@deepseek-ai/dsh');
  const methods = [];
  let packages = 0;
  for (const pkg of (await readdir(scope)).sort()) {
    const file = join(scope, pkg, 'lib/typert.remote-client.js');
    try {
      if (!(await stat(file)).isFile()) continue;
    } catch (error) {
      if (error.code === 'ENOENT' || error.code === 'ENOTDIR') continue;
      throw error;
    }
    const { spec } = (await import(pathToFileURL(file).href)).TYPERT_REMOTE;
    packages++;
    for (const [name, method] of Object.entries(spec.methods)) methods.push({ ...method, name });
  }
  assert.ok(methods.length);
  assert.equal(new Set(methods.map(method => method.name)).size, methods.length);
  const gaps = collectGaps(manifest.version, methods);
  assert.equal(await readFile(path, 'utf8'), formatJson(gaps));
  console.log({ packages, methods: methods.length, resultGaps: gaps.resultGaps.length,
    parameterGaps: gaps.parameterGaps.length, dynamicParameters: gaps.dynamicParameters.length });
  console.log('Raw descriptor gaps match contract-gaps.json byte for byte');
}

if (process.argv[1] && pathToFileURL(resolve(process.argv[1])).href === import.meta.url) {
  await verifyRaw(resolve(process.argv[2] ?? '/opt/dsh/nodejs-project/node_modules/@deepseek-ai'),
    process.argv[3] ?? 'contract-gaps.json');
}
