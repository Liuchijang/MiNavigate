// Writes the band's rider marker: a white arrow with a black rim, always pointing up (the map turns instead). The
// rim keeps it readable on the white route. "light": blue with a white rim, as on the phone, for the light map.
const fs = require('fs')
const zlib = require('zlib')

const [FILL, RIM] = process.argv[3] === 'light' ? [[26, 115, 232], [255, 255, 255]] : [[255, 255, 255], [0, 0, 0]]
const S = 60 // px on the band
const SS = 4 // supersampling per axis
const inTri = (x, y, a, b, c) => {
  const s = (p, q, r) => (p[0] - r[0]) * (q[1] - r[1]) - (q[0] - r[0]) * (p[1] - r[1])
  const d1 = s([x, y], a, b), d2 = s([x, y], b, c), d3 = s([x, y], c, a)
  return !((d1 < 0 || d2 < 0 || d3 < 0) && (d1 > 0 || d2 > 0 || d3 > 0))
}
const dist = (x, y, a, b) => {
  const vx = b[0] - a[0], vy = b[1] - a[1]
  const t = Math.max(0, Math.min(1, ((x - a[0]) * vx + (y - a[1]) * vy) / (vx * vx + vy * vy)))
  return Math.hypot(x - a[0] - t * vx, y - a[1] - t * vy)
}
// 100-unit box; the anchor (50, 50) is the rider's position.
// Grown by a small round margin, which softens the corners; a wide one looked fat (user, 2026-12-22).
const tip = [50, 25], l = [30, 72], notch = [50, 62], r = [70, 72]
const core = (x, y) => inTri(x, y, tip, l, notch) || inTri(x, y, tip, notch, r)
const away = (x, y) => core(x, y) ? 0 : Math.min(dist(x, y, tip, l), dist(x, y, l, notch), dist(x, y, notch, r), dist(x, y, r, tip))
const inside = (x, y) => away(x, y) <= 5
const rim = (x, y) => away(x, y) <= 12

const crcT = new Int32Array(256).map((_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c })
const crc = (b) => { let c = -1; for (const v of b) c = crcT[(c ^ v) & 255] ^ (c >>> 8); return (c ^ -1) >>> 0 }
const chunk = (t, d) => { const n = Buffer.alloc(4); n.writeUInt32BE(d.length); const td = Buffer.concat([Buffer.from(t), d]); const c = Buffer.alloc(4); c.writeUInt32BE(crc(td)); return Buffer.concat([n, td, c]) }

const raw = Buffer.alloc((S * 4 + 1) * S)
for (let y = 0; y < S; y++) for (let x = 0; x < S; x++) {
  let white = 0, black = 0
  for (let sy = 0; sy < SS; sy++) for (let sx = 0; sx < SS; sx++) {
    const ux = ((x + (sx + 0.5) / SS) * 100) / S, uy = ((y + (sy + 0.5) / SS) * 100) / S
    if (inside(ux, uy)) white++
    else if (rim(ux, uy)) black++
  }
  const at = y * (S * 4 + 1) + 1 + x * 4
  for (let i = 0; i < 3; i++) raw[at + i] = white + black ? Math.round((FILL[i] * white + RIM[i] * black) / (white + black)) : 0
  raw[at + 3] = Math.round(((white + black) * 255) / (SS * SS))
}
const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(S, 0); ihdr.writeUInt32BE(S, 4); ihdr[8] = 8; ihdr[9] = 6
fs.writeFileSync(process.argv[2], Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))]))
