// Mirror of android/core/.../protocol (Codec.kt). Keep the two in sync.
export const PROTOCOL_VERSION = 2
export const APP_VERSION = '1.8.71'

export const FRAME_NAV_DELTA = 1
export const FRAME_POS = 2
export const FRAME_TILE = 3
export const FRAME_DROP = 5
export const FRAME_TEXT = 6
export const FRAME_PATCH = 7
export const FRAME_WAY = 9
export const FRAME_WAY_ON = 10

export const TILE_SIZE = 240

/** The map view's colours (the bottom banner is always black glass) follow the map style ("th" in the hello). Text view and waiting screen are always dark. */
export const THEMES = {
  dark: { paper: '#000000', ink: '#ffffff', soft: '#d0d3d8', dim: '#a9b0ba', suffix: '', icons: '/common/m/m' },
  normal: { paper: '#ffffff', ink: '#101215', soft: '#3a4048', dim: '#4f5863', suffix: '_l', icons: '/common/l/l' }
}

/** The band's own words; the phone names the language in its hello ("lg"). */
export const WORDS = {
  en: {
    maneuver: ['Continue', 'Slight left', 'Turn left', 'Sharp left', 'Slight right', 'Turn right', 'Sharp right',
      'U-turn', 'Roundabout', 'Arrive', 'Head', 'U-turn right', 'Rerouting'],
    min: ' min', h: ' h ', idle: 'Start a route on your phone', loading: 'Loading the map'
  },
  vi: {
    maneuver: ['Đi thẳng', 'Chếch trái', 'Rẽ trái', 'Ngoặt trái', 'Chếch phải', 'Rẽ phải', 'Ngoặt phải',
      'Quay đầu', 'Vòng xuyến', 'Đến nơi', 'Xuất phát', 'Quay đầu phải', 'Tìm đường mới'],
    min: ' phút', h: ' giờ ', idle: 'Bắt đầu chỉ đường trên điện thoại', loading: 'Đang tải bản đồ'
  }
}

/**
 * Tile ids are "heading.version.tu.tv" in base 36 (TileKey.id on the phone). The first two name the space: tiles
 * drawn for one direction of travel, one route and one style, which only ever show together. A fifth part
 * marks a redrawn version of the tile named by the first four (`id`).
 */
export function parseTileId(id) {
  const p = id.split('.')
  return { id: p.slice(0, 4).join('.'), space: p[0] + '.' + p[1], tu: parseInt(p[2], 36), tv: parseInt(p[3], 36) }
}

export function formatDistance(m) {
  // The phone sends -1 when the navigation app shows no distance yet.
  if (m < 0) return ''
  if (m >= 1000) return (m / 1000).toFixed(1) + ' km'
  if (m >= 100) return Math.round(m / 10) * 10 + ' m'
  return Math.round(m) + ' m'
}

export function formatDuration(s, words) {
  if (s < 60) return '<1' + words.min
  if (s < 3600) return Math.round(s / 60) + words.min
  const m = Math.round(s / 60)
  return Math.floor(m / 60) + words.h + (m % 60) + words.min
}

export function formatClock(d) {
  const h = d.getHours()
  const m = d.getMinutes()
  return (h < 10 ? '0' : '') + h + ':' + (m < 10 ? '0' : '') + m
}
