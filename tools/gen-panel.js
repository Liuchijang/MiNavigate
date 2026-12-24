// Writes the band's bottom banner, over the map and under the text view's trip: gen-panel.js OUT.png [light].
// Black glass; "light", white glass, is for the light map.
// A PNG because its alpha grows downwards and
// its edge has a highlight, and because bordered blocks did not render on Band 9 (2026-12-21).
const fs = require('fs')
const zlib = require('zlib')
const LIGHT = process.argv[3] === 'light'
const W = 192, H = 136, R = 34, SS = 4
const crcT = new Int32Array(256).map((_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c })
const crc = (b) => { let c = -1; for (const v of b) c = crcT[(c ^ v) & 255] ^ (c >>> 8); return (c ^ -1) >>> 0 }
const chunk = (t, d) => { const n = Buffer.alloc(4); n.writeUInt32BE(d.length); const td = Buffer.concat([Buffer.from(t), d]); const c = Buffer.alloc(4); c.writeUInt32BE(crc(td)); return Buffer.concat([n, td, c]) }
// Distance inside the top-rounded shape; negative outside.
const depth = (x, y) => {
  const cx = Math.min(Math.max(x, R), W - R)
  return y < R ? R - Math.hypot(x - cx, y - R) : Math.min(y, R)
}
const raw = Buffer.alloc((W * 4 + 1) * H)
for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
  let a = 0, light = 0
  for (let sy = 0; sy < SS; sy++) for (let sx = 0; sx < SS; sx++) {
    const px = x + (sx + 0.5) / SS, py = y + (sy + 0.5) / SS, d = depth(px, py)
    if (d < 0) continue
    // The highlight fades out down the sides.
    const edge = d < 1.5 ? Math.max(0, 1 - py / R) : 0
    a += Math.max((LIGHT ? 0.5 : 0.38) + (LIGHT ? 0.1 : 0.14) * (py / H), edge * 0.75) // text must read over any road
    light += edge
  }
  const n = SS * SS, at = y * (W * 4 + 1) + 1 + x * 4, l = light / n
  const base = LIGHT ? [255, 255, 255] : [8, 9, 11], glow = LIGHT ? -60 : 120
  for (let i = 0; i < 3; i++) raw[at + i] = Math.min(255, base[i] + glow * l)
  raw[at + 3] = Math.round((255 * a) / n)
}
const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(W, 0); ihdr.writeUInt32BE(H, 4); ihdr[8] = 8; ihdr[9] = 6
fs.writeFileSync(process.argv[2], Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))]))
