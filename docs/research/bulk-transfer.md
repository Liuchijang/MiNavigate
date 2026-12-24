# Getting map data to the band without its restart (2026-12-23)

Messages restart the band after 3-4.5 MB, through Mi Fitness too (`.claude/docs/decisions.md`). A is desk research only; B was tried, see its result.

## A. Map inside the app package (install channel)

Known: 6.3 MB over that channel did not restart the band; ~48 KB/s, so 1 MB takes ~20 s (2026-12-22).

| Question | Finding |
|---|---|
| Can the phone sign? | Yes in principle: a `META-INF/CERT` with a SHA-256 per file, then an "RPK Sig Block 42" before the zip's central directory; RSA-SHA256, no server involved (read in `@aiot-toolkit/aiotpack` 2.0.5, ISC). |
| Which key? | The band app must keep the phone app's certificate, so the **APK's own private signing key** would have to be on the phone. |
| How many pictures? | CERT grows ~45 B per file and is 3559 B now. A 4096 B limit was suspected on 2026-12-22, never proven. Tiles might have to be packed into one file and cut out with `file.readArrayBuffer(position, length)`; its docs allow app resource paths. |
| When? | Before the ride: installing replaces the running app. A reroute still needs messages. |
| Risk | A wrongly signed package hung this band until a factory reset. After a restart caused by messages the band refused every install. |

## B. The band fetches tiles over HTTP from the phone (found on the way)

- Mi Fitness runs a network proxy for the band. Its log for **this Band 9**: `support net proxy = true`, started at every connection.
- [Music-Plus-App-9-Pro](https://github.com/Faaaliskas/Music-Plus-App-9-Pro) (no licence: ideas only) has a server on the phone's `127.0.0.1`; its Band **9 Pro** app
  calls `@system.fetch` with that address and shows a cover by giving `<image>` an http address.
- [Watch-kimicode-monitor](https://github.com/Number444/Watch-kimicode-monitor) also reports `fetch` working on a 9 Pro although Xiaomi's table says no.
- Against: [Xiaomi's table](https://iot.mi.com/vela/quickapp/zh/features/network/fetch.html) lists Band 9 / 9 Pro as unsupported, and no report of it working on the **plain Band 9** was found.
- If it works: no signing, works during the ride and after a reroute, and the band could answer the phone, which it cannot through Mi Fitness messages.
- **Result, 2026-12-23, band app 1.8.16 on our Band 9:** `require('@system.fetch')`, declared in the manifest, gave no usable `fetch` (the band
  showed `web: no fetch`; the phone's server got no request). `support net proxy = true` in Mi Fitness' log does not mean apps can use it.
- Not tried: an http address in `<image>`, `system.request`, `system.websocketfactory`. The user chose to drop B (2026-12-23); the trial code was removed.

## Conclusion

B is dropped. A stays possible but risky. Next direction: fewer bytes per km (`.claude/docs/decisions.md`).
