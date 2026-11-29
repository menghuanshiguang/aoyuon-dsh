'use strict';

const { constants } = require('node:os');
const { isAbsolute, join } = require('node:path');

const nativeDirectory = process.env.AOYUON_NATIVE_LIBRARY_DIR;
if (process.platform !== 'android' || !nativeDirectory || !isAbsolute(nativeDirectory)) {
  throw new Error('The DSH binding requires the Android application native library directory');
}

// Android packages executable native code as lib*.so. Node's addon loader accepts the absolute path.
const bindingPath = join(nativeDirectory, 'libaoyuon_require_builtin.so');
process.dlopen(module, bindingPath, constants.dlopen.RTLD_NOW);
Object.defineProperty(module.exports, 'bindingPath', { value: bindingPath });
