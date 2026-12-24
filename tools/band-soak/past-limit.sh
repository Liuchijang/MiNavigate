#!/bin/bash
# Rides on past BandBudget's limit until the band restarts: past-limit.sh [max MB in all, default 5]. THE BAND MAY RESTART.
# Hides the bytes already counted from the app and puts the true total back at the end, whatever happens.
cd "$(dirname "$0")/../.." && . tools/band-soak/lib.sh
MAX=$(( ${1:-5} * 1000000 )); PREF=shared_prefs/band_budget.xml
used() { "$ADB" shell run-as com.minavigate.app cat $PREF | grep -o 'value="[0-9]*"' | tr -dc 0-9; }
put() { "$ADB" shell am force-stop com.minavigate.app; sleep 1; "$ADB" shell "run-as com.minavigate.app sed -i 's/value=\"[0-9]*\"/value=\"$1\"/' $PREF"; }
start() { lab page-home; sleep 3; lab band-map; lab dark; lab "nav-route:21.0398,105.8440,20.9712,105.7788,20"; }
base=$(used); [ -n "$base" ] || { echo "no counter"; exit 1; }
restore() { lab nav-stop; sleep 2; n=$(used); put $((base + n)); echo "$(date +%T) counter back to $(used)"; }
trap restore EXIT
b=$(last_timeout); put 0; "$ADB" logcat -c; start; echo "$(date +%T) from $base"
for i in $(seq 85); do
  sleep 6; n=$(used); all=$((base + n))
  [ $((i % 5)) = 0 ] && echo "$(date +%T) $all"
  if [ "$(last_timeout)" != "$b" ]; then echo "$(date +%T) BAND RESTARTED or hung at $all, link timeout $(last_timeout)"; break; fi
  # The app's own limit would stop the map at 2.5 MB of this run.
  if [ "$all" -ge "$MAX" ] || [ "$n" -ge 2450000 ]; then echo "$(date +%T) no restart up to $all"; break; fi
done
"$ADB" logcat -d -v time -s MiNav:I MiNavTile:D AndroidRuntime:E > "$OUT/past-limit.txt"; echo "log $OUT/past-limit.txt"
