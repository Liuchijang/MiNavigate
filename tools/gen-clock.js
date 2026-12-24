// Writes the pill behind the band's clock, the same glass as the turn panel: gen-clock.js OUT.png [light].
const fs = require('fs')
const zlib = require('zlib')
const LIGHT = process.argv[3] === 'light'
const W = 76, H = 30, R = H / 2, SS = 4
const crcT = new Int32Array(256).map((_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c })
const crc = (b) => { let c = -1; for (const v of b) c = crcT[(c ^ v) & 255] ^ (c >>> 8); return (c ^ -1) >>> 0 }
const chunk = (t, d) => { const n = Buffer.alloc(4); n.writeUInt32BE(d.length); const td = Buffer.concat([Buffer.from(t), d]); const c = Buffer.alloc(4); c.writeUInt32BE(crc(td)); return Buffer.concat([n, td, c]) }
const raw = Buffer.alloc((W * 4 + 1) * H)
for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
  let a = 0
  for (let sy = 0; sy < SS; sy++) for (let sx = 0; sx < SS; sx++) {
    const px = x + (sx + 0.5) / SS, py = y + (sy + 0.5) / SS
    if (Math.hypot(px - Math.min(Math.max(px, R), W - R), py - R) <= R) a += LIGHT ? 0.82 : 0.7
  }
  const at = y * (W * 4 + 1) + 1 + x * 4, c = LIGHT ? [255, 255, 255] : [14, 17, 22]
  for (let i = 0; i < 3; i++) raw[at + i] = c[i]
  raw[at + 3] = Math.round((255 * a) / (SS * SS))
}
const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(W, 0); ihdr.writeUInt32BE(H, 4); ihdr[8] = 8; ihdr[9] = 6
fs.writeFileSync(process.argv[2], Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))]))
