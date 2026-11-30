import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile, readdir } from 'node:fs/promises';
import { basename, dirname, join } from 'node:path';

const [first, second] = process.argv.slice(2);
assert.ok(first && second, 'Provide the two generator output directories');
const parse = async path => JSON.parse(await readFile(path, 'utf8'));
const snapshot = await parse('protocol.json');
const gaps = await parse('contract-gaps.json');
const map = await parse(join(first, 'method-map.json'));
const paths = (await readFile(join(first, 'kotlin-files.txt'), 'utf8')).trimEnd().split('\n');
const kotlin = dirname(paths[0]);
const files = [...paths, 'method-map.json', 'kotlin-files.txt'].sort();
const hash = bytes => createHash('sha256').update(bytes).digest('hex');

assert.deepEqual(map.map(m => m.method), snapshot.methods.map(m => m.name));
assert.equal(new Set(map.map(m => m.identifier)).size, snapshot.methodCount);
assert.equal(new Set(map.map(m => m.file)).size, snapshot.methodCount);
assert.deepEqual(map.filter(m => m.opaqueResult).map(m => m.method), gaps.resultGaps.map(g => g.method));

const firstHash = createHash('sha256');
const secondHash = createHash('sha256');
for (const dir of [first, second]) {
  assert.deepEqual((await readdir(join(dir, kotlin))).sort(), paths.map(f => basename(f)).sort());
}
for (const file of files) {
  const a = await readFile(join(first, file));
  const b = await readFile(join(second, file));
  assert.deepEqual(a, b, file);
  firstHash.update(`${file}\t${hash(a)}\n`);
  secondHash.update(`${file}\t${hash(b)}\n`);
}
console.log(`${firstHash.digest('hex')}  ${first}`);
console.log(`${secondHash.digest('hex')}  ${second}`);

const registry = await readFile(join(first, kotlin, 'RemoteMethods.kt'), 'utf8');
assert.ok(registry.includes(`    const val DESCRIPTOR_HASH: String = ${JSON.stringify(snapshot.descriptorHash)}\n`));
console.log(`generated.DESCRIPTOR_HASH=${snapshot.descriptorHash}`);
for (const method of map) {
  const file = await readFile(join(first, kotlin, method.file), 'utf8');
  assert.ok(file.includes(`object ${method.identifier} {`), method.method);
  assert.ok(registry.includes(`        ${method.identifier}.descriptor,\n`), method.method);
  if (method.opaqueResult) {
    assert.equal(method.result, 'JsonElement');
    assert.ok(file.includes('opaqueResult = true'), method.method);
  }
}
const findParameter = (method, name) => map.find(m => m.method === method).parameters.find(p => p.name === name);
const invoke = findParameter('dynamicCordisRunner/invoke', 'args');
const analytics = findParameter('productAnalytics/report', 'event');
assert.equal(invoke.type, 'JsonElement');
assert.equal(invoke.opaque, false);
assert.equal(analytics.type, 'JsonElement');
assert.equal(analytics.opaque, true);
const follow = await readFile(join(first, kotlin, 'SessionFollowContract.kt'), 'utf8');
assert.ok(follow.includes('sealed interface RequestValueAddress'));
assert.ok(follow.includes('val address: RequestValueAddress,'));
assert.ok(follow.includes('val activate: Boolean? = null,'));
console.log({ filesCompared: files.length, methodFiles: map.length,
  uniqueIdentifiers: new Set(map.map(m => m.identifier)).size,
  opaqueResultFiles: map.filter(m => m.opaqueResult).length });
console.log({ invoke, analytics });
