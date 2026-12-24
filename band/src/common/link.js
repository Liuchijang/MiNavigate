/**
 * Band side of Xiaomi interconnect. On-device findings from band-remote (MIT) that this follows:
 *  - load the module with require(), the page import can be a wrapper whose instance() is unusable;
 *  - send({ data }) must be given an object, a bare string never reaches the phone;
 *  - instance() can return a dead channel if called too early, so it is re-created on page show.
 */
let mod = null

function resolveModule() {
  if (mod) return mod
  try {
    mod = require('@system.interconnect')
  } catch (e) {
    mod = null
  }
  return mod
}

export default class Link {
  constructor(onMessage, onState) {
    this.onMessage = onMessage
    this.onState = onState
    this.conn = null
    this.tx = 0
    this.rx = 0
  }

  open() {
    const m = resolveModule()
    if (!m) {
      this.onState('no interconnect')
      return
    }
    // An older channel must not deliver every message a second time.
    if (this.conn) this.conn.onmessage = () => {}
    try {
      this.conn = m.instance()
    } catch (e) {
      this.onState('instance failed')
      return
    }
    if (!this.conn) {
      this.onState('no instance')
      return
    }
    this.conn.onopen = () => this.onState('open')
    this.conn.onclose = () => this.onState('closed')
    this.conn.onerror = (res) => this.onState('error ' + (res && res.code))
    this.conn.onmessage = (res) => {
      this.rx++
      let data = res && res.data !== undefined ? res.data : res
      if (typeof data === 'string') {
        try {
          data = JSON.parse(data)
        } catch (e) {
          return
        }
      }
      this.onMessage(data)
    }
    this.onState('ready')
  }

  send(obj) {
    if (!this.conn) return
    this.tx++
    try {
      this.conn.send({ data: obj, success: () => {}, fail: () => {} })
    } catch (e) {
      // A dead channel throws; the next page show re-opens it.
    }
  }
}
