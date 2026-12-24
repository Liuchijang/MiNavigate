// Writes the band's maneuver icons (one colour on transparent PNG, one per Maneuver code) without image
// dependencies. Shapes are our own, on a 100-unit box; Vela's canvas did not show on Band 9 (2026-12-21),
// so the band shows these with <image> instead.
const fs = require('fs')
const path = require('path')
const zlib = require('zlib')

const outDir = process.argv[2]
// "text": large orange icons for the text view. Default: smaller, for the map banner; "light": the same in the blue of the
// route, for the white banner over the light map.
const TEXT = process.argv[3] === 'text'
const LIGHT = process.argv[3] === 'light'
const S = TEXT ? 132 : 120 // px
const SS = 4 // supersampling per axis, for anti-aliased edges
const W = 7.5 // half stroke width in box units

const segDist = (px, py, ax, ay, bx, by) => {
  const vx = bx - ax, vy = by - ay
  const t = Math.max(0, Math.min(1, ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy)))
  return Math.hypot(px - ax - t * vx, py - ay - t * vy)
}
// Shape builders return predicates (x, y) => inside, in box units.
const poly = (...pts) => (x, y) => {
  for (let i = 0; i + 3 < pts.length; i += 2) if (segDist(x, y, pts[i], pts[i + 1], pts[i + 2], pts[i + 3]) <= W) return true
  return false
}
// Open arrow head with its tip at (x, y), pointing at deg (0 = up, 90 = right).
const head = (x, y, deg) => {
  const back = (d) => { const a = ((deg + d) * Math.PI) / 180; return [x + Math.sin(a) * 27, y - Math.cos(a) * 27] }
  return poly(...back(135), x, y, ...back(-135))
}
const ring = (cx, cy, rad, upperOnly) => (x, y) =>
  Math.abs(Math.hypot(x - cx, y - cy) - rad) <= W && (!upperOnly || y <= cy)

// Part of a circle round the middle, clockwise from a to b degrees (0 = up), and an arrow head at its end.
const R = 36
const on = (deg, r) => [50 + Math.sin((deg * Math.PI) / 180) * r, 50 - Math.cos((deg * Math.PI) / 180) * r]
const arc = (a, b) => { const p = []; for (let d = a; d <= b; d += 5) p.push(...on(d, R)); return poly(...p) }
const tip = (deg) => { const [x, y] = on(deg + 14, R), to = deg + 104, back = (d) => { const a = ((to + d) * Math.PI) / 180; return [x + Math.sin(a) * 22, y - Math.cos(a) * 22] }; return poly(...back(135), x, y, ...back(-135)) }

// Stem from below, a rounded bend, then an arm towards deg.
function turn(deg) {
  if (deg === 0) return [poly(50, 95, 50, 10), head(50, 10, 0)]
  const a = (deg * Math.PI) / 180, sharp = Math.abs(deg) > 90
  const arm = sharp ? 70 : 46, r = sharp ? 10 : 20, by = sharp ? 14 : 45
  const end = [50 + Math.sin(a) * arm, by - Math.cos(a) * arm]
  const from = [50, by + r], to = [50 + Math.sin(a) * r, by - Math.cos(a) * r]
  const pts = [50, 95]
  for (let t = 0; t <= 1.001; t += 0.1) {
    const p = (k) => (1 - t) * (1 - t) * from[k] + 2 * t * (1 - t) * [50, by][k] + t * t * to[k]
    pts.push(p(0), p(1))
  }
  return [poly(...pts, ...end), head(...end, deg)]
}

// Codes as in Maneuver (Protocol.kt).
const ICONS = {
  0: turn(0), 1: turn(-45), 2: turn(-90), 3: turn(-135), 4: turn(45), 5: turn(90), 6: turn(135),
  7: [poly(74, 95, 74, 34), ring(50, 34, 24, true), poly(26, 34, 26, 74), head(26, 74, 180)],
  8: [ring(50, 58, 18), poly(50, 98, 50, 76), poly(50, 40, 50, 4), head(50, 4, 0)],
  11: [poly(26, 95, 26, 34), ring(50, 34, 24, true), poly(74, 34, 74, 74), head(74, 74, 180)],
  // Two arrows chasing each other: looking for a new route.
  12: [arc(-65, 60), tip(60), arc(115, 240), tip(240)],
  // Map pin.
  9: [(x, y) => {
    const d = Math.hypot(x - 50, y - 36)
    return d > 11 && (d <= 32 || (y > 50 && y <= 96 && Math.abs(x - 50) <= (96 - y) * 0.62))
  }],
}

// Centred on its own bounding box and shrunk to fit, so every icon looks equally large.
function fitted(shapes) {
  let x0 = 1e9, y0 = 1e9, x1 = -1e9, y1 = -1e9
  for (let y = -30; y <= 130; y++) for (let x = -40; x <= 140; x++) {
    if (shapes.some((f) => f(x, y))) { x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y) }
  }
  const k = Math.max(x1 - x0, y1 - y0) / 94, cx = (x0 + x1) / 2, cy = (y0 + y1) / 2
  return (x, y) => shapes.some((f) => f((x - 50) * k + cx, (y - 50) * k + cy))
}

const crcT = new Int32Array(256).map((_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c })
const crc = (b) => { let c = -1; for (const v of b) c = crcT[(c ^ v) & 255] ^ (c >>> 8); return (c ^ -1) >>> 0 }
const chunk = (t, d) => { const l = Buffer.alloc(4); l.writeUInt32BE(d.length); const td = Buffer.concat([Buffer.from(t), d]); const c = Buffer.alloc(4); c.writeUInt32BE(crc(td)); return Buffer.concat([l, td, c]) }

function png(shapes, arrive) {
  const inside = fitted(shapes)
  const rgb = LIGHT ? (arrive ? [215, 25, 33] : [26, 115, 232]) : !TEXT ? [255, 176, 32] : arrive ? [255, 77, 79] : [255, 149, 0]
  const raw = Buffer.alloc((S * 4 + 1) * S)
  for (let y = 0; y < S; y++) {
    for (let x = 0; x < S; x++) {
      let hits = 0
      for (let sy = 0; sy < SS; sy++) for (let sx = 0; sx < SS; sx++) {
        if (inside(((x + (sx + 0.5) / SS) * 100) / S, ((y + (sy + 0.5) / SS) * 100) / S)) hits++
      }
      const o = y * (S * 4 + 1) + 1 + x * 4
      for (let i = 0; i < 3; i++) raw[o + i] = rgb[i]
      raw[o + 3] = Math.round((hits * 255) / (SS * SS))
    }
  }
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(S, 0); ihdr.writeUInt32BE(S, 4); ihdr[8] = 8; ihdr[9] = 6
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))])
}

fs.mkdirSync(outDir, { recursive: true })
for (const [code, shapes] of Object.entries(ICONS)) {
  const file = path.join(outDir, `${TEXT ? 't' : LIGHT ? 'l' : 'm'}${code}.png`)
  fs.writeFileSync(file, png(shapes, code === '9'))
}
console.log('wrote', Object.keys(ICONS).length, 'icons to', outDir)
