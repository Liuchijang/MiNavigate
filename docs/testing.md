# On-device test

Numbers go into `.claude/docs/decisions.md` with the date.

```powershell
bash tools/gen-signing.sh                   # once; creates keys/ and band/sign/ (gitignored)
cd band; npm install; npm run release       # first: the APK bundles this .rpk
cd ../android; ./gradlew :core:test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug builds take commands over adb; read results with `adb logcat -s MiNav:I MiNavTile:D`:

`adb shell am start -f 0x20000000 -n com.minavigate.app/.ui.MainActivity --es lab <cmd>`

| cmd | Does |
|---|---|
| `band-check`, `install`, `band-remove` | band app version, install/update, remove |
| `connect`, `hello`, `ping`, `throughput`, `disconnect` | link |
| `demo-on` / `demo-off` | 10 m/s loop around Hoan Kiem on the band |
| `nav-sim:LAT,LON[,MPS]`, `nav-to:LAT,LON`, `nav-stop` | own navigation, simulated or GPS |
| `nav-replay:A,B,C,D[,FROM_S,TO_S]`, `nav-stray:...` | the ride of 2026-12-23 with its lost connections; stray = the rider leaves the route. Use `tools/band-soak/replay.sh` |
| `guidance-demo` | plays a Google Maps drive (text, haptics) |
| `map-preview` | writes the band screen as PNGs to the app's external files (no band needed) |
| `tap:X,Y[,DRAG]` | touches (or drags up DRAG px on) our own window at screen pixels (HyperOS blocks `input tap`) |
| `view-2d`, `view-3d` | flat or tilted phone map |
| `dark`, `normal`, `band-map`, `band-text` | map style, band view |

`band feed: ... frozen N ms`: how long the band had nothing to go on with; should be near 0 after the start.

Look for `turn A -> B after N ms, ready=true` at corners: `ready=false` means the tiles came too late.
