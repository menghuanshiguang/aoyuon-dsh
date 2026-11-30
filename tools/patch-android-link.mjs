#!/usr/bin/env node
/**
 * Android has no hard links: the session store publishes a new log generation by linking a staged
 * file into place, so every write dies with "EACCES: permission denied, link ...".
 *
 * This rewrites the two `link` calls of @deepseek-ai/dsh-session-persistence-jsonl to an exclusive
 * copy on Android. The upstream bytes are kept as a backup outside node_modules (so it never ships)
 * and the original is written back byte for byte only by re-running prepare from the pinned version.
 * Reproducible: one call per prepare. Reversible: delete this file and that one call.
 */

import { copyFileSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';

const PACKAGE = '@deepseek-ai/dsh-session-persistence-jsonl/lib/index.js';
const LINK_IMPORT = 'import { link, lstat, mkdir, mkdtemp, open, readFile, readdir, realpath, rm, stat, truncate } from "node:fs/promises";';
const FIRST_CALL = 'await internals.fs.link(staged, currentPath);';
const SECOND_CALL = 'await link(tmp, finalPath);';
const ANCHOR = 'async function publishCurrentExclusive(staged, currentPath, internals) {';
const HELPER = `async function aoyuonPublish(linkFn, source, destination) {
    // Android rejects link(2). An exclusive copy keeps the EEXIST contract and loses only the
    // same-directory atomicity of the publish; single-process M1 never races on one session.
    if (process.platform !== "android") return linkFn(source, destination);
    await copyFile(source, destination, aoyuonFsConstants.COPYFILE_EXCL);
    await rm(source, { force: true });
}
`;
const FS_IMPORT = 'import { constants as aoyuonFsConstants } from "node:fs";\nimport { copyFile } from "node:fs/promises";';

function count(haystack, needle) {
    return haystack.split(needle).length - 1;
}

const root = process.argv[2];
if (!root) {
    console.error('usage: node tools/patch-android-link.mjs <node_modules directory> [backup directory]');
    process.exit(2);
}
const entry = join(root, PACKAGE);
const backupDirectory = process.argv[3] ?? join(root, '..', '.aoyuon-upstream');

if (!existsSync(entry)) {
    console.error(`patch-android-link: missing ${entry}`);
    process.exit(2);
}
const source = readFileSync(entry, 'utf8');
if (source.includes('function aoyuonPublish(')) {
    console.log('patch-android-link: already patched');
    process.exit(0);
}
for (const [label, marker] of [['import', LINK_IMPORT], ['first call', FIRST_CALL],
    ['second call', SECOND_CALL], ['helper anchor', ANCHOR]]) {
    const seen = count(source, marker);
    if (seen !== 1) {
        console.error(`patch-android-link: expected one ${label}, found ${seen}: refusing to patch`);
        process.exit(2);
    }
}

const backup = join(backupDirectory, 'dsh-session-persistence-jsonl.index.upstream.js');
mkdirSync(dirname(backup), { recursive: true });
writeFileSync(backup, source);

let patched = source
    .replace(LINK_IMPORT, `${LINK_IMPORT}\n${FS_IMPORT}`)
    .replace(FIRST_CALL, 'await aoyuonPublish((from, to) => internals.fs.link(from, to), staged, currentPath);')
    .replace(SECOND_CALL, 'await aoyuonPublish(link, tmp, finalPath);')
    .replace(ANCHOR, `${HELPER}${ANCHOR}`);
writeFileSync(entry, patched);
console.log(`patch-android-link: hard links become exclusive copies on android; upstream kept at ${backup}`);
