'use strict';

const version = process.versions.node;
const major = Number(version.split('.')[0]);
process.stdout.write(`process.versions.node=${version} platform=${process.platform} arch=${process.arch}\n`);
if (major < 20) process.exitCode = 1;
