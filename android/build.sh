set -euo pipefail
abi=$1
engine=$(realpath "$2")
output=$(realpath -m "$3")
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
jar=${ANDROID_JAR:-$(ls -d "$ANDROID_HOME"/platforms/android-*/android.jar | sort -V | tail -1)}
if [ -n "${ANDROID_HOME:-}" ]; then
  PATH="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1):$PATH"
fi
mkdir -p "$work/classes" "$work/root/lib/$abi" "$work/root/assets" "$(dirname "$output")"
javac --release 8 -classpath "$jar" -d "$work/classes" $(find "$here/java" -name '*.java')
if command -v d8 >/dev/null; then
  d8 --min-api 24 --lib "$jar" --output "$work/root" $(find "$work/classes" -name '*.class')
else
  dalvik-exchange --dex --min-sdk-version=26 --output="$work/root/classes.dex" "$work/classes"
fi
cp "$engine" "$work/root/lib/$abi/libflyfish.so"
cp "$here/../LICENSE" "$work/root/assets/LICENSE.txt"
echo "Engine and weights: github.com/cesp99/fly-chess. FlyWire data: CC BY-NC 4.0, non-commercial. Pieces: cburnett and merida, GPLv2+, github.com/lichess-org/lila." > "$work/root/assets/NOTICE.txt"
aapt2 compile --dir "$here/res" -o "$work/res.zip"
aapt2 link -I "$jar" --manifest "$here/AndroidManifest.xml" --min-sdk-version 24 --target-sdk-version 34 \
  --version-code "${VERSION_CODE:-1}" --version-name "${VERSION_NAME:-0.3.0}" -o "$work/base.apk" "$work/res.zip"
(cd "$work/root" && zip -qr "$work/base.apk" .)
zipalign -f 4 "$work/base.apk" "$work/aligned.apk"
keystore=$work/key.jks
password=${KEYSTORE_PASSWORD:-temporary}
if [ -n "${KEYSTORE_BASE64:-}" ]; then
  echo "$KEYSTORE_BASE64" | base64 -d > "$keystore"
else
  keytool -genkeypair -keystore "$keystore" -storepass "$password" -keypass "$password" -alias flyfish \
    -keyalg RSA -keysize 2048 -validity 10000 -dname CN=FlyFish 2>/dev/null
fi
apksigner sign --ks "$keystore" --ks-pass "pass:$password" --ks-key-alias flyfish --out "$output" "$work/aligned.apk"
apksigner verify "$output"
rm -rf "$work"
