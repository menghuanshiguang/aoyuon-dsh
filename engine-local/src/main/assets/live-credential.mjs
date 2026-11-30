import { connect } from 'node:net';

/** Debug-only test credential: one bounded transfer over the adb reverse loopback. */
export function receiveApiKey(port, nonce) {
  if (!Number.isSafeInteger(port) || port < 1 || port > 65535 || !/^[0-9a-f]{64}$/.test(nonce)) {
    throw new Error('Invalid live credential bridge');
  }
  return new Promise((resolve, reject) => {
    const socket = connect({ host: '127.0.0.1', port });
    const pieces = [];
    let size = 0;
    const timer = setTimeout(() => socket.destroy(new Error('Live credential bridge timed out')), 10_000);
    socket.once('connect', () => socket.write(`${nonce}\n`));
    socket.on('data', chunk => {
      size += chunk.length;
      if (size > 512) return socket.destroy(new Error('Invalid live credential response'));
      pieces.push(chunk);
    });
    socket.once('error', reject);
    socket.once('close', () => clearTimeout(timer));
    socket.once('end', () => {
      const key = Buffer.concat(pieces, size).toString('utf8');
      if (!/^[\x21-\x7e]{1,512}$/.test(key)) reject(new Error('Invalid live credential response'));
      else resolve(key);
    });
  });
}
