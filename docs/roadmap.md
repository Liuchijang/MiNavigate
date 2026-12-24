# Roadmap

| Phase | Scope | Estimate |
|---|---|---|
| 0. PoC | Obtain SDK AAR; hello-world APK <-> Band 9; install `.rpk` (AstroBox / Notify / debug menu); verify Mi Fitness authorisation behaviour; **measure** throughput, `canvas` + file image support, battery per mode | 1-2 weeks |
| 1. MVP (Eco) | GPX import -> map-matching -> next turn -> band; Eco map + turn banner + vibration; foreground service | 3-4 weeks |
| 2. Routing | GraphHopper offline (per-province OSM), OSRM online, reroute, off-route alert | 3 weeks |
| 3. Full map | MapLibre offscreen render, Google-like style, chunk protocol, local pan, offline map packs | 3-4 weeks |
| 4. Running | Pace, km splits, loop-by-distance, GPX/Strava export, voice | 3 weeks |
| 5. Hardening | HyperOS background kill, reconnect, Google Maps notification mode, Band 9 Pro layout | 2-3 weeks |
| 6. Release | Beta APK + `.rpk`, install guide, Play Store decision | 1-2 weeks |

## Open decisions
- Open source vs closed/commercial (affects which repos may be reused).
- Offline-first (GraphHopper) vs online (OSRM / paid Directions API).
- Full mode: north-up vs heading-up. Eco: pure B/W vs one accent colour.
- Band 9 only, or 9 Pro / 10 from the start.
