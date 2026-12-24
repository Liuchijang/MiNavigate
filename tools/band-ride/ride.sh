# tools/band-ride/ride.sh [seconds, default 62]: new version number, build, install on phone and band over the direct link (only that one
# carries the band's log), ride six corners at 8 m/s, print what the band drew. The log stays in out/ride.txt; compare two with cmp.py.
# Costs the band some 0.1 MB (BandBudget). Afterwards: lab link-mi. Run node tools/band-sim/sim.mjs . first.
export MSYS_NO_PATHCONV=1; cd "$(dirname "$0")/../.."; S=tools/band-ride; mkdir -p $S/out
V=$(python $S/bump.py)
mv band/dist/*.rpk $S/out/ 2>/dev/null; (cd band && npm run release 2>&1 | grep -iE "error|warn"); (cd android && ./gradlew :app:assembleDebug --console=plain -q 2>&1 | grep -v "^w:")
lab() { adb shell am start -f 0x20000000 -n com.minavigate.app/.ui.MainActivity --es lab "$1" >/dev/null 2>&1; }
timeout 60 adb install -r android/app/build/outputs/apk/debug/app-debug.apk 2>&1 | tail -1
adb logcat -c -b main; lab install; for i in $(seq 1 45); do sleep 1; adb logcat -d -s MiNav:I | grep -qE "Installed MiNavigate v$V" && break; done
sleep 3; lab link-direct; sleep 2; lab connect; sleep 5; lab "nav-route:21.0325,105.853,21.0318,105.8488,8"
adb logcat -G 4M; sleep ${1:-62}
adb logcat -d -s MiNav:I MiNavTile:D AndroidRuntime:E > $S/out/ride.txt; lab nav-stop
python $S/show.py $S/out/ride.txt
