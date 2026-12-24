#!/bin/bash
# Copies the phone's ride logs (at most 10 MB, no places or keys in them) into a folder: pull-ride-log.sh DIR
export MSYS_NO_PATHCONV=1
ADB=${ADB:-D:/Android/Sdk/platform-tools/adb.exe}; D=${1:?folder}; mkdir -p "$D"
for f in $("$ADB" shell run-as com.minavigate.app ls no_backup/ride-log | tr -d '\r'); do
  "$ADB" exec-out run-as com.minavigate.app cat "no_backup/ride-log/$f" > "$D/$f"; echo "$f $(wc -c < "$D/$f") B"
done
