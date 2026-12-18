const ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz"; // Crockford base32, lowercase

/**
 * Prefixed, time-ordered opaque id shaped like the backend's (`cus_` + 26 chars of a UUIDv7):
 * 48-bit millisecond timestamp followed by random bits.
 */
export function publicId(prefix: string, nowMs: number, rand: () => number = Math.random): string {
  let ts = "";
  let t = Math.floor(nowMs);
  for (let i = 0; i < 10; i++) {
    ts = ALPHABET[t % 32] + ts;
    t = Math.floor(t / 32);
  }
  let r = "";
  for (let i = 0; i < 16; i++) r += ALPHABET[Math.floor(rand() * 32)];
  return `${prefix}_${ts}${r}`;
}

/** Small deterministic PRNG (mulberry32) so seed data is stable between reloads and tests. */
export function seededRandom(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** Stable 0..1 value for a string (used to pick a simulated delivery outcome per message). */
export function hashUnit(s: string): number {
  let h = 2166136261;
  for (let i = 0; i < s.length; i++) {
    h ^= s.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return (h >>> 0) / 4294967296;
}
