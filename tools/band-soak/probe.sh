#!/usr/bin/env bash
# probe.sh COUNT SIZE reply|quiet: messages only, no files and no pictures, until the band restarts or all are sent.
# Whatever the band runs out of adds up across runs: start right after a restart to compare totals.
# Tiles travel as base64, so 2.8 MB of tiles is 3.7 MB here: stay well above that before calling it survived.
. "$(dirname "$0")/lib.sh"
count=${1:-1600}; size=${2:-3650}; mode=${3:-reply}; max=${MAX_S:-300}
f="$OUT/probe-$size-$mode.txt"
lab connect; sleep 5
before=$(last_timeout); "$ADB" logcat -c; lab "probe-soak:$count,$size,$mode"
t0=$(date +%s); result="no result after $max s"
while [ $(( $(date +%s) - t0 )) -lt "$max" ]; do
  sleep 5
  "$ADB" logcat -d -v time -s MiNav:I > "$f"
  now=$(last_timeout); [ "$now" != "$before" ] && { result="RESTARTED at $now"; break; }
  grep -q "Connect first" "$f" && { result="not connected"; break; }
  grep -q "probe soak done" "$f" && { result="finished"; break; }
done
echo "probe $size B $mode: $result after $(( $(date +%s) - t0 )) s, sessions $(grep -c 'Session up' "$f"), log $f"
grep "probe soak" "$f" | tail -3
