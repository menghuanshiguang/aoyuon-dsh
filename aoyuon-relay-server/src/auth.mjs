/**
 * Who may call what. `docs/04 §六`, three rules, and the reason each one is here:
 *
 *   1. A pairing code becomes a long-lived token, one per device.
 *   2. Each token can be revoked on its own, and **revocation takes effect on the very next call** -
 *      the check reads the store every time, so there is no cached "already authenticated" state
 *      that a revoked device could ride. That is what `docs/17 §四` R1-4 measures.
 *   3. The allow-list lives here, on the PC. The phone cannot widen it; a stolen phone loses only
 *      the tools its token was granted.
 *
 * This module is deliberately synchronous and tiny: authorisation that needs to await something is
 * authorisation that can be raced.
 */

import { RelayError } from "./tools/fs.mjs";

export class TokenStore {
  #grants = new Map();

  /**
   * Register (or replace) a token's grant. `allowedTools` is a list of tool names, `*` for all.
   *
   * `admin: true` marks the PC operator's own token. It is the only thing allowed to revoke another
   * token, because `docs/04 §六` puts the trust boundary on the PC: a lost phone must not be able to
   * un-revoke itself, and the phone's token must never be able to revoke the operator's.
   */
  grant(token, { device = "unknown", allowedTools = [], admin = false } = {}) {
    if (typeof token !== "string" || token.length < 16) {
      throw new RelayError("BAD_ARGUMENT", "token must be a string of at least 16 characters");
    }
    this.#grants.set(token, { device, allowedTools: new Set(allowedTools), admin });
    return this;
  }

  /**
   * Drop a token. Returns whether it was there, so a caller can tell "revoked" from "never existed"
   * instead of reporting success for both.
   */
  revoke(token) {
    return this.#grants.delete(token);
  }

  /** The next call after this must fail. That is the whole point of the method above. */
  isRevoked(token) {
    return !this.#grants.has(token);
  }

  /** Returns the grant only when that token is the PC operator's. */
  authorizeAdmin(token) {
    const grant = this.#grants.get(token);
    if (!grant) {
      throw new RelayError("UNAUTHORIZED", "token is not registered or has been revoked");
    }
    if (!grant.admin) {
      throw new RelayError("TOOL_NOT_ALLOWED", "only the PC operator's token may revoke tokens");
    }
    return grant;
  }

  /** Throws `UNAUTHORIZED` or `TOOL_NOT_ALLOWED`; returns the grant otherwise. */
  authorize(token, tool) {
    const grant = this.#grants.get(token);
    if (!grant) {
      throw new RelayError("UNAUTHORIZED", "token is not registered or has been revoked");
    }
    if (!grant.allowedTools.has("*") && !grant.allowedTools.has(tool)) {
      throw new RelayError("TOOL_NOT_ALLOWED", `${tool} is not on this token's allow-list`);
    }
    return grant;
  }

  get size() {
    return this.#grants.size;
  }
}

/**
 * A 6-character pairing code with a 5-minute life, per `docs/04 §六`. Codes are kept in memory only:
 * if the PC restarts, an unused code dies with it, which is the correct failure for a one-shot code.
 */
export class PairingCodes {
  #codes = new Map();

  static ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // no I/O/0/1: read aloud without ambiguity

  constructor(now = () => Date.now()) {
    this.now = now;
  }

  issue(ttlMs = 5 * 60_000) {
    const bytes = new Uint8Array(6);
    globalThis.crypto.getRandomValues(bytes);
    const code = Array.from(bytes, (b) => PairingCodes.ALPHABET[b % PairingCodes.ALPHABET.length]).join("");
    this.#codes.set(code, this.now() + ttlMs);
    return code;
  }

  /** Consume a code: one use, and only before it expires. */
  consume(code) {
    const expires = this.#codes.get(code);
    this.#codes.delete(code);
    if (expires === undefined) {
      throw new RelayError("UNAUTHORIZED", "pairing code was never issued or was already used");
    }
    if (this.now() > expires) {
      throw new RelayError("UNAUTHORIZED", "pairing code has expired");
    }
    return true;
  }

  get size() {
    return this.#codes.size;
  }
}
