# Shared by the band soak tests. Needs a debug build, an unlocked phone and `adb` (or ADB=path). Logs go to $OUT.
export MSYS_NO_PATHCONV=1
ADB=${ADB:-D:/Android/Sdk/platform-tools/adb.exe}
OUT=${OUT:-$(mktemp -d)}
lab() { "$ADB" shell am start -f 0x20000000 -n com.minavigate.app/.ui.MainActivity --es lab "$1" >/dev/null 2>&1; }
# Time of the last Bluetooth link that ended in a timeout: a new one means the band hung or restarted.
last_timeout() { "$ADB" shell dumpsys bluetooth_manager | grep "shim::btm.*Disconnected.*TIMEOUT" | tail -1 | cut -c12-34; }
report() { # NAME: totals of one run
  local f="$OUT/$1.txt"
  "$ADB" logcat -d -v time -s MiNav:I MiNavTile:D > "$f"
  echo "tiles $(grep -c 'tile .*ok=true' "$f"), KB $(grep 'ok=true' "$f" | awk '{for(i=1;i<=NF;i++)if($i=="B")s+=$(i-1)}END{print int(s/1000)}'), no receipt $(grep -c 'receipt none' "$f"), sessions $(grep -c 'Session up' "$f"), log $f"
}
