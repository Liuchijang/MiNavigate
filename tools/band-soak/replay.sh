#!/bin/bash
# The ride of 2026-12-23 again on the real phone and band, lost connections included: replay.sh [FROM_S TO_S [replay|stray|steady [map|text]]]
# (328 398 = the hardest minute; nothing = all 8 minutes). Says how steadily positions reached the band.
export MSYS_NO_PATHCONV=1
ADB=${ADB:-D:/Android/Sdk/platform-tools/adb.exe}; F=${1:-0}; T=${2:-495}; KIND=${3:-replay}; VIEW=${4:-}; L=$(mktemp)
lab() { "$ADB" shell am start -f 0x20000000 -n com.minavigate.app/.ui.MainActivity --es lab "$1" >/dev/null; }
"$ADB" logcat -G 16M; "$ADB" logcat -v epoch -T 1 -s MiNav:I MiNavTile:D DirectBandLink:W AndroidRuntime:E > "$L" & P=$!
[ -n "$VIEW" ] && { lab "band-$VIEW"; sleep 1; }
lab "nav-$KIND:21.0362,105.8347,21.0150,105.8500,$F,$T"
# steady: F and T are metres, ridden at 8 m/s.
[ "$KIND" = steady ] && sleep $(((T - F) / 8 + 6)) || sleep $((T - F + 8)); lab nav-stop; sleep 2; kill $P
echo "log: $L"
echo "lost $(grep -c 'link lost' "$L"), back $(grep -c 'Session up' "$L"), tiles ok $(grep -c 'tile .*ok=true' "$L") lost $(grep -c 'tile .*none' "$L"), patches ok $(grep -c 'patch .*ok=true' "$L"), crashes $(grep -c FATAL "$L")"
grep -oE 'Session up in [0-9]+ ms, dial [0-9]+' "$L" | awk '{s+=$4; if($4>m)m=$4; n++} END {if(n) print "reconnect: average " int(s/n) " ms, worst " m " ms"}'
grep -E "band feed|turn .* after|stall|off route|give|failed|FATAL" "$L" | sed -E 's/^ *[0-9.]+ +[0-9]+ +[0-9]+ //' | cut -c1-150
