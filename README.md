<p align="center"><img src="docs/images/minavigate-banner.png" alt="MiNavigate on a Xiaomi Smart Band, dark and light map" width="100%"></p>

<h3 align="center">Leave the phone in your pocket. The way is on your wrist.</h3>

<p align="center">
  <a href="https://github.com/Liuchijang/MiNavigate/releases/latest/download/MiNavigate-0.1.0-android.apk"><b>Download for Android</b></a> &nbsp;·&nbsp;
  <a href="https://github.com/Liuchijang/MiNavigate/releases/latest/download/MiNavigate-1.8.71-band.rpk"><b>Band app (.rpk)</b></a> &nbsp;·&nbsp;
  <a href="#which-band">Which band?</a> &nbsp;·&nbsp;
  <a href="#get-started">Get started</a>
</p>

MiNavigate turns a **Xiaomi Smart Band** into a turn-by-turn navigator. Your Android phone finds the way and draws the map;
the band shows it and buzzes before you turn.

## What you get

| | |
|---|---|
| **A map that turns with you** | The arrow always points up and the road runs straight ahead, round every bend. |
| **A buzz before every turn** | One short at 200 m, two long at 70 m. Left and right can feel different. |
| **Two ways to look at it** | A live map with the next turn, or one big arrow you can read at a glance. |
| **Dark and light** | One button changes phone and band together. |
| **Your route, your vehicle** | Motorcycle, car, bicycle or on foot. Leave the route and it finds a new one. |
| **Works with Google Maps** | Share a place or a trip to MiNavigate, or let it mirror the turns Google Maps announces. |
| **Installs itself on the band** | The phone app puts the band app on your wrist over Bluetooth, and updates or removes it. |
| **English and Tiếng Việt** | On the phone and on the band. |

## Which band?

| Band | Screen | Advice |
|---|---|---|
| **Xiaomi Smart Band 9** | 192 × 490, pill | ✅ **Recommended.** The one we build for and test on. |
| Xiaomi Smart Band 10 | 212 × 520, pill | ⚠️ **Untested.** Similar shape, but the layout is not adapted; parts may be cut off, or it may not install. |
| Xiaomi Smart Band 9 Pro, 8 Pro | 336 × 480, rectangle | ❌ **Not yet.** The layout is made for a tall pill; the turn banner would fall off the screen. |
| Others | | ❌ Not supported. |

Screen sizes are from [Xiaomi's device list](https://iot.mi.com/vela/quickapp/zh/guide/multi-screens/). Tried it on another band? Please open an issue.

## Get started

**You need** a [recommended band](#which-band) paired with Mi Fitness, a 64-bit Android phone (Android 8 or later) and mobile data.

1. Install [`MiNavigate-0.1.0-android.apk`](https://github.com/Liuchijang/MiNavigate/releases/latest/download/MiNavigate-0.1.0-android.apk). The band app is already inside.
2. Open **Settings** and follow the checklist: Bluetooth, the band key from Mi Fitness's log export, permissions.
3. Tap **Settings → Band app → Install on band**.
4. Search for a place, share one from Google Maps, or long-press the map. Pick a route and tap **Start**.

The separate [`.rpk`](https://github.com/Liuchijang/MiNavigate/releases/latest/download/MiNavigate-1.8.71-band.rpk) is the same band app, for those who install band apps with another tool.
Checksums are in [`SHA256SUMS`](https://github.com/Liuchijang/MiNavigate/releases/latest/download/SHA256SUMS).

## Good to know

- **Early version.** Tested on one phone (Xiaomi 13, HyperOS) and one band (Smart Band 9). Keep your eyes on the road.
- **There is no iPhone app.**
- **The band has a data limit.** It restarts by itself after some megabytes of messages. MiNavigate counts them, shows the total on
  Home and switches to the text view in time; restart the band and tap **I have restarted the band** to begin again.
- If the band refuses every connection, restart it and wait until Mi Fitness shows it connected.
- **Privacy.** No account and no server of our own. Map, search and routing requests, which contain the places concerned, go to
  OpenFreeMap, Photon and the public Valhalla server.

## How it works

```text
Phone                                              Band
GPS → route (Valhalla) → next turn
    → map drawn on the phone (MapLibre)  ──Bluetooth──►  heading-up map, turn banner, vibration
```

| Folder | What is in it |
|---|---|
| `android/` | Phone app (Kotlin, Compose) and `core/`, the tested navigation and protocol code |
| `band/` | Band app (Xiaomi Vela quick app) |
| `tools/` | Signing, icons, simulations and on-device tests |

**Build it yourself:** put Xiaomi's `xms-wearable-lib_1.4_release.aar` (not in this repo) in `android/app/libs/`, then follow
[`docs/testing.md`](docs/testing.md). Phone and band app must be signed with the same key.

## Credits

Map data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, OpenMapTiles, OpenFreeMap. Search by Photon, routing by
Valhalla, drawing by MapLibre. Nunito typeface under the SIL Open Font License; see [`NOTICE`](NOTICE).

An independent project, not affiliated with Xiaomi or Google.
