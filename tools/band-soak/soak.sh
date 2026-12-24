#!/usr/bin/env bash
# soak.sh map|text [SECONDS]: simulated ride with a style switch every 3-4 s, which resends every tile, until the band
# restarts. "map" also flips text/map; "text" streams the same tiles while the band shows none of them.
. "$(dirname "$0")/lib.sh"
view=${1:-map}; max=${2:-840}
before=$(last_timeout); "$ADB" logcat -c; lab "band-$view"; sleep 1; lab "nav-sim:21.0200,105.8100,12"; sleep 5
t0=$(date +%s); i=0; result="survived"
while [ $(( $(date +%s) - t0 )) -lt "$max" ]; do
  i=$((i+1)); [ $((i%2)) = 1 ] && lab normal || lab dark; sleep 3
  [ "$view" = map ] && [ $((i%5)) = 0 ] && { lab band-text; sleep 1.5; lab band-map; }
  now=$(last_timeout); [ "$now" != "$before" ] && { result="RESTARTED at $now"; break; }
done
lab nav-stop; lab band-map; lab dark
echo "$view: $result after $(( $(date +%s) - t0 )) s, $i switches"; report "soak-$view"
