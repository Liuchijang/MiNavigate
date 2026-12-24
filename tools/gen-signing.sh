#!/usr/bin/env bash
# Generates ONE key pair used to sign both the APK and the .rpk.
# Mi Fitness interconnect silently drops messages when the two signatures differ.
# Output stays in keys/ and band/sign/ (both gitignored). Keep a backup: losing the key
# means users must reinstall both apps.
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -f keys/private.pem ]; then echo "keys/ already exists, refusing to overwrite"; exit 1; fi
mkdir -p keys band/sign/release band/sign/debug
PASS="${MINAV_KEY_PASS:-$(openssl rand -hex 12)}"
MSYS_NO_PATHCONV=1 openssl req -x509 -newkey rsa:2048 -nodes -sha256 -days 36500 \
  -subj "/CN=MiNavigate/O=MiNavigate" -keyout keys/private.pem -out keys/certificate.pem
openssl pkcs12 -export -in keys/certificate.pem -inkey keys/private.pem \
  -name minavigate -out keys/minavigate.p12 -passout "pass:$PASS"
cat > keys/signing.properties <<PROPS
storeFile=../keys/minavigate.p12
storeType=pkcs12
storePassword=$PASS
keyAlias=minavigate
keyPassword=$PASS
PROPS
for t in release debug; do cp keys/private.pem keys/certificate.pem band/sign/$t/; done
echo "Done. keys/ and band/sign/ created."
