// atob/Buffer are not guaranteed on Vela, so tiles are decoded by hand.
const LOOKUP = new Uint8Array(128)
const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'
for (let i = 0; i < ALPHABET.length; i++) LOOKUP[ALPHABET.charCodeAt(i)] = i

export function decodeBase64(s) {
  let len = s.length
  while (len > 0 && s.charAt(len - 1) === '=') len--
  const out = new Uint8Array((len * 3) >> 2)
  let o = 0
  let i = 0
  for (; i + 4 <= len; i += 4) {
    const n = (LOOKUP[s.charCodeAt(i)] << 18) | (LOOKUP[s.charCodeAt(i + 1)] << 12) |
      (LOOKUP[s.charCodeAt(i + 2)] << 6) | LOOKUP[s.charCodeAt(i + 3)]
    out[o++] = n >> 16
    out[o++] = (n >> 8) & 255
    out[o++] = n & 255
  }
  const rest = len - i
  if (rest >= 2) {
    const n = (LOOKUP[s.charCodeAt(i)] << 18) | (LOOKUP[s.charCodeAt(i + 1)] << 12) |
      (rest === 3 ? LOOKUP[s.charCodeAt(i + 2)] << 6 : 0)
    out[o++] = n >> 16
    if (rest === 3) out[o++] = (n >> 8) & 255
  }
  return out
}
