#!/usr/bin/env bash
# EN: Build and sign the LiteTV Pilot APK on Windows (Git Bash, JDK 17+, Python, Kotlin compiler). Does not install it.
# PL: Buduje i podpisuje APK LiteTV Pilot na Windows (Git Bash, JDK 17+, Python, kompilator Kotlina). Nie instaluje go.
set -u
cd "$(dirname "$0")" || exit 1
SDK="${LITETV_SDK:?set LITETV_SDK to the folder with x-bt/android-14 and x-pf/android-34 (see docs/build.md)}"
KT="${LITETV_KOTLIN:?set LITETV_KOTLIN to the unpacked kotlinc folder, with lib/kotlin-compiler.jar (see docs/build.md)}"
BT="$SDK/x-bt/android-14"; JAR="$SDK/x-pf/android-34/android.jar"; B=build; APK=litetv-pilot.apk
die(){ echo "FAILED: $1"; exit 1; }
# EN: Windows tools end in .exe and Java joins paths with ";". The same script also runs on Linux and macOS.
# PL: Narzędzia Windows mają końcówkę .exe, a Java łączy ścieżki znakiem ";". Ten sam skrypt działa też na Linuksie i macOS.
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) X=.exe; S=';';; *) X=; S=':';; esac
PY="$(command -v python || command -v python3)" || die "python not found"
[ -f "$KT/lib/kotlin-compiler.jar" ] && [ -f "$KT/lib/kotlin-stdlib.jar" ] || die "no Kotlin compiler in $KT"
rm -rf build; mkdir -p $B/gen $B/classes $B/dex
"$BT/aapt2$X" compile --dir res -o $B/res.zip || die aapt2-compile
"$BT/aapt2$X" link -o $B/base.apk -I "$JAR" --manifest AndroidManifest.xml --java $B/gen \
  --proguard $B/aapt-rules.txt --min-sdk-version 30 --target-sdk-version 30 $B/res.zip || die aapt2-link
javac -parameters -encoding UTF-8 -nowarn -Xlint:-options --release 11 -classpath "$JAR" -d $B/classes \
  $(find $B/gen -name '*.java') || die javac-r
# EN: No null checks on parameters: only Android and the two apps call this code, and the APK stays smaller.
# PL: Bez sprawdzania null w parametrach: ten kod wywołuje tylko Android i obie aplikacje, a APK jest mniejszy.
java -cp "$KT/lib/kotlin-compiler.jar" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-reflect -no-stdlib \
  -jvm-target 11 -Xno-param-assertions -Xno-call-assertions -Xno-receiver-assertions -nowarn \
  -cp "$JAR$S$B/classes$S$KT/lib/kotlin-stdlib.jar" -d $B/classes $(find src -name '*.kt') || die kotlinc
# EN: R8 keeps only the parts of the Kotlin library the app uses (kilobytes, not 1.7 MB). Names stay readable in logcat.
# PL: R8 zostawia tylko te części biblioteki Kotlina, których aplikacja używa (kilobajty, nie 1,7 MB). Nazwy w logcat są czytelne.
printf '%s\n' '-dontobfuscate' '-keepattributes SourceFile,LineNumberTable' '-dontwarn org.jetbrains.annotations.**' > $B/rules.txt
(cd $B/classes && jar cf ../classes.jar .) || die jar
java -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 30 --lib "$JAR" --output $B/dex \
  --pg-conf $B/aapt-rules.txt --pg-conf $B/rules.txt $B/classes.jar "$KT/lib/kotlin-stdlib.jar" || die r8
[ -s $B/dex/classes.dex ] || die no-dex
[ ! -e $B/dex/classes2.dex ] || die "more than one dex file"
cp $B/base.apk $B/unsigned.apk
"$PY" -I -c "
import zipfile
z=zipfile.ZipFile('build/unsigned.apk','a',zipfile.ZIP_DEFLATED); z.write('build/dex/classes.dex','classes.dex'); z.close()" || die zip
"$BT/zipalign$X" -f 4 $B/unsigned.apk $B/aligned.apk 2>/dev/null || die zipalign
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias litetvpilot -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=litetvpilot" || die keystore
java -jar "$BT/lib/apksigner.jar" sign --ks debug.keystore --ks-pass pass:android --out $B/$APK $B/aligned.apk || die sign
java -jar "$BT/lib/apksigner.jar" verify $B/$APK || die verify
echo "BUILD_OK $(wc -c < $B/$APK) bytes"
