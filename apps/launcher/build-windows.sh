#!/usr/bin/env bash
# Build and sign the launcher APK on Windows (Git Bash, JDK 17+, Python). Does not install it.
set -u
cd "$(dirname "$0")" || exit 1
SDK="${LITETV_SDK:?set LITETV_SDK to the folder with x-bt/android-14 and x-pf/android-34 (see BUILD.md)}"
BT="$SDK/x-bt/android-14"; JAR="$SDK/x-pf/android-34/android.jar"; B=build
die(){ echo "FAILED: $1"; exit 1; }
rm -rf build; mkdir -p $B/gen $B/classes $B/dex
"$BT/aapt2.exe" compile --dir res -o $B/res.zip || die aapt2-compile
"$BT/aapt2.exe" link -o $B/base.apk -I "$JAR" --manifest AndroidManifest.xml --java $B/gen -A assets \
  --min-sdk-version 30 --target-sdk-version 30 $B/res.zip || die aapt2-link
# -parameters works around a d8 8.2 crash on class files from JDK 21.
javac -parameters -encoding UTF-8 -nowarn -Xlint:-options --release 11 -classpath "$JAR" -d $B/classes \
  $(find src $B/gen -name '*.java') || die javac
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --min-api 30 --lib "$JAR" --output $B/dex \
  $(find $B/classes -name '*.class') || die d8
[ -s $B/dex/classes.dex ] || die no-dex
cp $B/base.apk $B/unsigned.apk
python -I -c "
import zipfile
z=zipfile.ZipFile('build/unsigned.apk','a',zipfile.ZIP_DEFLATED); z.write('build/dex/classes.dex','classes.dex'); z.close()" || die zip
"$BT/zipalign.exe" -f 4 $B/unsigned.apk $B/aligned.apk 2>/dev/null || die zipalign
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias litetv -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=litetv" || die keystore
java -jar "$BT/lib/apksigner.jar" sign --ks debug.keystore --ks-pass pass:android --out $B/litetv-launcher.apk $B/aligned.apk || die sign
java -jar "$BT/lib/apksigner.jar" verify $B/litetv-launcher.apk || die verify
echo "BUILD_OK $(wc -c < $B/litetv-launcher.apk) bytes"
