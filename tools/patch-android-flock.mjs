#!/usr/bin/env node
/**
 * Android has no prebuilt @deepseek-ai/node-addon-system binding, so `flock` throws before any lock
 * is taken and every session write dies with "flock is not supported on android-x64".
 *
 * This keeps the upstream module byte for byte as lib/flock-native.js and installs a shim that
 * routes only Android to a process-local advisory lock. Reproducible: it runs on every prepare from
 * the pinned DSH version. Reversible: delete this file and its one call in prepare-dsh-engine.sh.
 */

import { copyFileSync, existsSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const SHIM = `/**
 * Aoyuon DSH M1: Android has no native flock binding. The untouched upstream module lives in
 * ./flock-native.js; Android gets a process-local advisory lock instead.
 * Limits: single process only. A second process writing the same session is not excluded.
 * Tracked in docs/03-引擎层.md; a real flock(2) needs an NDK build in M2.
 */
import { fstatSync } from 'node:fs';
import { tryLockExclusive as native } from './flock-native.js';

const held = new Map();
const EAGAIN = -11;
const ENOLCK = -37;

function identity(fd) {
    const stat = fstatSync(fd, { bigint: true });
    return { key: \`\${stat.dev}:\${stat.ino}\`, dev: stat.dev, ino: stat.ino };
}

function stillHeld(fd, dev, ino) {
    try {
        const stat = fstatSync(fd, { bigint: true });
        return stat.dev === dev && stat.ino === ino;
    } catch {
        // EBADF: the holder closed its descriptor, which is how the upstream lock releases too.
        return false;
    }
}

function tryLockAndroid(fd, done) {
    try {
        const { key, dev, ino } = identity(fd);
        const holder = held.get(key);
        // A reused descriptor number means the holder already closed: a descriptor number is
        // unique among open descriptors, so the same number cannot be two live opens at once.
        if (holder !== undefined && holder !== fd && stillHeld(holder, dev, ino)) {
            done(EAGAIN);
            return;
        }
        held.set(key, fd);
        done(0);
    } catch {
        done(ENOLCK);
    }
}

export async function tryLockExclusive(fd) {
    if (process.platform !== 'android')
        return native(fd);
    const errno = await new Promise((resolve) => tryLockAndroid(fd, resolve));
    if (errno === 0)
        return;
    const code = errno === EAGAIN ? 'EAGAIN' : 'ENOLCK';
    throw Object.assign(new Error(\`\${code}: flock failed\`), { code, errno, syscall: 'flock' });
}
`;

const root = process.argv[2];
if (!root) {
    console.error('usage: node tools/patch-android-flock.mjs <node_modules directory>');
    process.exit(2);
}

const lib = join(root, '@deepseek-ai/node-addon-system/lib');
const entry = join(lib, 'flock.js');
const upstream = join(lib, 'flock-native.js');
if (!existsSync(entry)) {
    console.error(`patch-android-flock: missing ${entry}`);
    process.exit(2);
}
if (existsSync(upstream)) {
    console.log('patch-android-flock: already patched');
} else {
    const source = readFileSync(entry, 'utf8');
    if (!source.includes('ERR_FLOCK_UNSUPPORTED_PLATFORM')) {
        console.error('patch-android-flock: upstream flock.js changed shape, refusing to patch');
        process.exit(2);
    }
    copyFileSync(entry, upstream);
    writeFileSync(entry, SHIM);
    console.log('patch-android-flock: android flock is process-local; upstream kept as lib/flock-native.js');
}
