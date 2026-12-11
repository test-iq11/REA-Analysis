#!/usr/bin/env bash
set -euo pipefail

project=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
if [[ -z "$sdk" ]]; then
    printf 'Set ANDROID_SDK_ROOT to an SDK with Android 36 and build-tools 36.0.0.\n' >&2
    exit 1
fi
platform=$sdk/platforms/android-36/android.jar
tools=$sdk/build-tools/36.0.0
if [[ ! -x "$tools/aapt2" ]]; then tools=$sdk/build-tools/android-16; fi
[[ -r "$platform" && -x "$tools/aapt2" && -r "$tools/lib/d8.jar" ]]

work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
output=${1:-$project/app/build/outputs/apk/debug/mustamsakati-debug.apk}
mkdir -p "$(dirname -- "$output")" "$work/classes" "$work/dex"

"$tools/aapt2" compile --dir "$project/app/src/main/res" -o "$work/res.zip"
sed 's@<manifest xmlns:android="http://schemas.android.com/apk/res/android">@<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="iq.mustamsakati.rebuild">@' \
    "$project/app/src/main/AndroidManifest.xml" > "$work/AndroidManifest.xml"
"$tools/aapt2" link -o "$work/unsigned.apk" -I "$platform" --manifest "$work/AndroidManifest.xml" --debug-mode \
    -A "$project/app/src/main/assets" --min-sdk-version 32 --target-sdk-version 36 --version-code 13 --version-name 2.0.0 "$work/res.zip"
find "$project/app/src/main/java" -name '*.java' -print | sort > "$work/sources"
java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -Xlint:-options -encoding UTF-8 -classpath "$platform" \
    -d "$work/classes" "@$work/sources"
python3 - "$work" <<'PY'
import pathlib
import sys
import zipfile

root = pathlib.Path(sys.argv[1])
classes = root / 'classes'
with zipfile.ZipFile(root / 'classes.jar', 'w', zipfile.ZIP_DEFLATED) as jar:
    for path in sorted(classes.rglob('*.class')):
        jar.write(path, path.relative_to(classes))
PY
java -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 --min-api 32 --lib "$platform" \
    --output "$work/dex" "$work/classes.jar"
zip -q -j "$work/unsigned.apk" "$work/dex/"*.dex
"$tools/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"

keystore=${MUSTAMSAKATI_DEBUG_KEYSTORE:-$sdk/mustamsakati-debug.keystore}
if [[ ! -f "$keystore" ]]; then
    keytool -genkeypair -keystore "$keystore" -storepass android -keypass android -alias androiddebugkey \
        -dname 'CN=Mustamsakati Debug, O=Android, C=IQ' -keyalg RSA -keysize 2048 -validity 10000
fi
"$tools/apksigner" sign --v4-signing-enabled false --ks "$keystore" --ks-pass pass:android --ks-key-alias androiddebugkey \
    --out "$output" "$work/aligned.apk"
"$tools/apksigner" verify --verbose "$output"
"$tools/aapt2" dump badging "$output" | sed -n '1,7p'
printf '%s\n' "$output"
