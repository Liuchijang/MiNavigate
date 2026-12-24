# Prior art (researched 2026-12-20, unverified details marked)

## G Navigation: Watch Directions (`com.gnavigation.mobile`, watch app "Gnavi")
- Vietnamese indie dev; ~26k installs; 89,000 VND one-time Premium.
- Own routing (not Google Maps notifications); sends turns via vendor companion app.
- Supports Huawei HarmonyOS 5+, Amazfit Zepp OS 3+, some Wear OS, Redmi Watch 4.
- **Does not support Xiaomi Band 8/9/10** (Mi Fitness blocks third-party installs, per TechSignin).
- No GPX import, no running features found.

## Band 9 navigation repos (Android + Vela quick app via xms-wearable)
| Repo | License | Notes |
|---|---|---|
| github.com/1474282816/MiNavigateRing (fork laizhixingxingdeli) | MIT | Most complete; Amap notification -> JSON -> 192x490 page; Google Maps fork by XYkadicloud |
| github.com/1roundtrip/mi-band9-gaodenav | MIT | Separate layouts Band 9 / 9 Pro |
| github.com/Pluszzz/BandNav | MIT | Map image chunks over interconnect (9 Pro) |
| github.com/tranvanhung2609/band-map | none | MapLibre + OSRM; text & image modes; reports <=4096 B messages |
| github.com/Re-fanren/band-remote | MIT | Minimal interconnect example |

## Other
- Gadgetbridge (Codeberg, AGPL): Xiaomi protobuf BLE, auth key; navigation integration added
  2026-09; Band 9 display unverified. `XiaomiRpkService` can talk to quick apps.
- Notify Maps (Notify for Xiaomi v22+): commercial, `.rpk` + reads Google Maps/Komoot/OsmAnd.
- Engines: GraphHopper (Apache-2.0), BRouter (MIT), OSRM.
- Vela tooling: AstroBox-NG (AGPL), oryonatan/xiaomi-band-development (MIT), VelaDocs,
  open-vela/packages_apps (`interconnect_image_demo`).
- Xiaomi interconnect docs: https://iot.mi.com/vela/quickapp/en/features/network/interconnect.html
