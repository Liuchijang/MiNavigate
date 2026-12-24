// Writes the app logo for the band: the phone launcher icon (res/drawable/ic_launcher_foreground.xml), no disc (user, 2026-12-23).
// Usage: node gen-band-icon.js <out.png> <size>. Same shapes and 108-unit box as the vector; no image dependencies.
const fs = require('fs')
const zlib = require('zlib')
const out = process.argv[2]
const S = parseInt(process.argv[3] || '96', 10)
const SS = 4
const R = 30.5 // half the picture in icon units: the glyph, 59.5 high, fills it
const seg = (px, py, ax, ay, bx, by) => {
  const vx = bx - ax, vy = by - ay
  const t = Math.max(0, Math.min(1, ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy)))
  return Math.hypot(px - ax - t * vx, py - ay - t * vy)
}
const H = 1.75 // half stroke
const white = (x, y) =>
  Math.abs(seg(x, y, 54, 40, 54, 68) - 14) <= H ||
  seg(x, y, 49, 58, 49, 47) <= H || seg(x, y, 49, 47, 60, 47) <= H ||
  seg(x, y, 55.5, 42.5, 60, 47) <= H || seg(x, y, 60, 47, 55.5, 51.5) <= H ||
  Math.hypot(x - 49, y - 62.5) <= 1.3
const colour = (x, y) => {
  if (Math.hypot(x - 49, y - 70) <= 3.2) return [215, 25, 33]
  return white(x, y) ? [255, 255, 255] : null
}
const raw = Buffer.alloc((S * 4 + 1) * S)
for (let y = 0; y < S; y++) for (let x = 0; x < S; x++) {
  let n = 0
  const sum = [0, 0, 0]
  for (let sy = 0; sy < SS; sy++) for (let sx = 0; sx < SS; sx++) {
    const c = colour(54 - R + ((x + (sx + 0.5) / SS) * 2 * R) / S, 54 - R + ((y + (sy + 0.5) / SS) * 2 * R) / S)
    if (c) { n++; for (let i = 0; i < 3; i++) sum[i] += c[i] }
  }
  const o = y * (S * 4 + 1) + 1 + x * 4
  if (n) for (let i = 0; i < 3; i++) raw[o + i] = Math.round(sum[i] / n)
  raw[o + 3] = Math.round((n * 255) / (SS * SS))
}
const crcT = new Int32Array(256).map((_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c })
const crc = (b) => { let c = -1; for (const v of b) c = crcT[(c ^ v) & 255] ^ (c >>> 8); return (c ^ -1) >>> 0 }
const chunk = (t, d) => { const l = Buffer.alloc(4); l.writeUInt32BE(d.length); const td = Buffer.concat([Buffer.from(t), d]); const c = Buffer.alloc(4); c.writeUInt32BE(crc(td)); return Buffer.concat([l, td, c]) }
const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(S, 0); ihdr.writeUInt32BE(S, 4); ihdr[8] = 8; ihdr[9] = 6
fs.writeFileSync(out, Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))]))
