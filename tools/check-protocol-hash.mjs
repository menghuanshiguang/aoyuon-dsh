import { readFile } from 'node:fs/promises';
import { hashMethods } from './export-descriptors.mjs';

const file = process.argv[2] ?? 'protocol.json';
const snapshot = JSON.parse(await readFile(file, 'utf8'));
const computed = hashMethods(snapshot.methods);
console.log(`methods=${snapshot.methods.length}`);
console.log(`recorded=${snapshot.descriptorHash}`);
console.log(`computed=${computed}`);
if (computed !== snapshot.descriptorHash) {
  console.error(`Descriptor hash mismatch: ${file}`);
  process.exitCode = 1;
}
