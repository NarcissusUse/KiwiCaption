#!/bin/bash
# Personal sideload build. Keep the local signing directory private and backed up.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/36.1.0"
mkdir -p artifacts
if [[ ! -e .signing ]]; then
    (umask 077
     mkdir .signing
     openssl rand -hex 32 > .signing/pass
     keytool -genkeypair -alias kiwi -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=KiwiCaption Local" -storetype PKCS12 -keystore .signing/kiwi.p12 -storepass:file .signing/pass)
fi
./gradlew :app:assembleRelease
out=artifacts/KiwiCaption-0.3.0-arm64.apk
"$BT/apksigner" sign --ks .signing/kiwi.p12 --ks-pass file:.signing/pass --v4-signing-enabled false --out "$out" app/build/outputs/apk/release/app-release-unsigned.apk
"$BT/apksigner" verify --verbose "$out"
"$BT/zipalign" -c -P 16 4 "$out"
"$BT/aapt2" dump permissions "$out"
shasum -a 256 artifacts/KiwiCaption-*-arm64.apk > artifacts/SHA256.txt
ls -lh "$out"
