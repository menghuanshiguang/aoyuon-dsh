import assert from 'node:assert/strict';
import { readFile, readdir, stat } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { hashMethods } from './export-descriptors.mjs';

const scope = resolve(process.argv[2] ?? '/opt/dsh/nodejs-project/node_modules/@deepseek-ai');
const snapshot = JSON.parse(await readFile(process.argv[3] ?? 'protocol.json', 'utf8'));
const manifest = JSON.parse(await readFile(join(scope, 'dsh', 'package.json'), 'utf8'));
assert.equal(snapshot.schema, 1);
assert.equal(snapshot.dshVersion, manifest.version);
const byName = new Map(snapshot.methods.map(method => [method.name, method]));
const names = snapshot.methods.map(method => method.name);
assert.deepEqual(names, [...byName.keys()].sort());
assert.equal(snapshot.methodCount, snapshot.methods.length);

function reverseKeys(value) {
  if (Array.isArray(value)) return value.map(reverseKeys);
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value).reverse().map(([key, child]) => [key, reverseKeys(child)]));
  }
  return value;
}

const original = hashMethods(snapshot.methods);
const reordered = reverseKeys(snapshot.methods);
assert.notEqual(JSON.stringify(reordered), JSON.stringify(snapshot.methods));
assert.equal(original, snapshot.descriptorHash);
assert.equal(hashMethods(reordered), original);
reordered[0].description = `${reordered[0].description ?? ''} (changed)`;
const changed = hashMethods(reordered);
assert.notEqual(changed, original);
console.log({ original, reordered: hashMethods(reverseKeys(snapshot.methods)), changed });

const parameterFields = new Set(['name', 'source', 'codec']);
const codecFields = ['mode', 'typeSymbol', 'jsonSchema', 'jsonSchemaError'];
const counts = { packages: 0, sourceMethods: 0, snapshotMethods: byName.size, unary: 0, stream: 0,
  params: 0, paramSchemas: 0, paramSchemasWithType: 0, paramSchemaErrors: 0,
  resultSchemas: 0, resultSchemaErrors: 0, schemaNulls: 0, schemaCreateKeys: 0 };
const missingParameterSchemas = [];

function countSchemaValues(value, path = []) {
  if (value === null) {
    assert.ok(path.at(-1) === 'const' || path.at(-2) === 'enum', `Unexpected null at ${path.join('.')}`);
    counts.schemaNulls++;
  }
  if (value && typeof value === 'object') {
    if (Object.hasOwn(value, 'create')) counts.schemaCreateKeys++;
    for (const [key, child] of Object.entries(value)) countSchemaValues(child, [...path, key]);
  }
}

function compareCodec(actual, expected, label) {
  if (expected === undefined) {
    assert.equal(actual, undefined, label);
    return;
  }
  assert.ok(Object.keys(actual).length > 0, label);
  const expectedFields = codecFields.filter(field => expected[field] !== undefined);
  assert.deepEqual(Object.keys(actual).sort(), expectedFields.sort(), label);
  for (const field of expectedFields) {
    assert.deepEqual(actual[field], expected[field], `${label}.${field}`);
    if (field !== 'jsonSchema') assert.notEqual(actual[field], null, label);
  }
  countSchemaValues(actual.jsonSchema);
}

const seen = new Set();
for (const pkg of (await readdir(scope)).sort()) {
  const file = join(scope, pkg, 'lib', 'typert.remote-client.js');
  try {
    if (!(await stat(file)).isFile()) continue;
  } catch (error) {
    if (error.code === 'ENOENT' || error.code === 'ENOTDIR') continue;
    throw error;
  }
  const { spec } = (await import(pathToFileURL(file).href)).TYPERT_REMOTE;
  const entries = Object.entries(spec.methods);
  counts.packages++;
  counts.sourceMethods += entries.length;
  console.log(`${pkg} ${entries.length}`);
  for (const [name, expected] of entries) {
    assert.ok(!seen.has(name), `Duplicate source method ${name}`);
    seen.add(name);
    const method = byName.get(name);
    assert.ok(method, name);
    assert.equal(method.package, spec.package, name);
    assert.equal(method.description, expected.description, name);
    assert.equal(method.service, expected.service, name);
    assert.equal(method.mode, expected.mode ?? 'unary', name);
    counts[method.mode]++;
    assert.equal(method.parameters.length, expected.parameters.length, name);
    for (const [index, param] of method.parameters.entries()) {
      const sourceParam = expected.parameters[index];
      const label = `${name}:${param.name}`;
      assert.ok(Object.keys(param).every(field => parameterFields.has(field)), label);
      assert.equal(param.name, sourceParam.name, label);
      assert.equal(param.source, sourceParam.source, label);
      compareCodec(param.codec, sourceParam.codec, label);
      counts.params++;
      if (param.codec?.jsonSchema !== undefined) counts.paramSchemas++;
      if (param.codec?.jsonSchema?.type !== undefined) counts.paramSchemasWithType++;
      if (param.codec?.jsonSchemaError !== undefined) {
        counts.paramSchemaErrors++;
        missingParameterSchemas.push({ label, error: param.codec.jsonSchemaError });
      }
    }
    compareCodec(method.result, expected.result, `${name}:result`);
    if (method.result?.jsonSchema !== undefined) counts.resultSchemas++;
    if (method.result?.jsonSchemaError !== undefined) counts.resultSchemaErrors++;
  }
}
assert.equal(counts.sourceMethods, counts.snapshotMethods);
assert.equal(counts.unary + counts.stream, snapshot.methodCount);
if (manifest.version === '0.2.2-rc.4') {
  assert.equal(counts.packages, 39);
  assert.equal(counts.sourceMethods, 224);
}
const follow = byName.get('session/follow');
assert.equal(follow.mode, 'stream');
const request = follow.parameters.find(param => param.name === 'request').codec.jsonSchema;
assert.ok(request.required.includes('address'));
assert.ok(request.properties.address.oneOf.length > 0);
console.log(counts);
console.log(missingParameterSchemas);
console.log('Source schema and codec allowlist assertions passed');
console.log(JSON.stringify(follow, null, 2));
