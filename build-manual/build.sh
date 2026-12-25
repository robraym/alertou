#!/bin/bash
set -e
cd "$(dirname "$0")/.."
SDK=$HOME/workspace/tools/android-sdk; BT=$SDK/build-tools/36.0.0; ANDROID_JAR=$SDK/platforms/android-36/android.jar
export JAVA_HOME=$HOME/workspace/tools/jdk-17; PATH=$JAVA_HOME/bin:$PATH
W=build-manual/work; rm -rf $W; mkdir -p $W/aar $W/res $W/gen $W/classes $W/dex
CP=""
for aar in build-manual/deps/*.aar; do
  name=$(basename "$aar" .aar); mkdir -p $W/aar/$name; (cd $W/aar/$name && unzip -oq "$OLDPWD/$aar" 2>/dev/null || unzip -oq "../../../$aar")
  [ -f $W/aar/$name/classes.jar ] && CP="$CP:$W/aar/$name/classes.jar"
  for j in $W/aar/$name/libs/*.jar; do [ -f "$j" ] && CP="$CP:$j"; done
  if [ -d $W/aar/$name/res ]; then $BT/aapt2 compile --dir $W/aar/$name/res -o $W/res/$name.zip; fi
done
for jar in build-manual/deps/*.jar; do CP="$CP:$jar"; done
$BT/aapt2 compile --dir app/src/main/res -o $W/res/app.zip
# manifest mesclado: app + providers/serviços das AARs (startup, emoji2, profileinstaller, gms)
python3 build-manual/merge_manifest.py
$BT/aapt2 link -o $W/unsigned.apk -I $ANDROID_JAR --manifest $W/AndroidManifest.xml \
  --java $W/gen --min-sdk-version 24 --target-sdk-version 36 --version-code 2 --version-name 1.1 \
  --auto-add-overlay $W/res/*.zip
mkdir -p $W/gen/br/com/droidboaoferta
cat > $W/gen/br/com/droidboaoferta/BuildConfig.java <<'JAVA'
package br.com.droidboaoferta;
public final class BuildConfig {
  public static final boolean DEBUG = false;
  public static final String APPLICATION_ID = "br.com.droidboaoferta";
  public static final String BUILD_TYPE = "release";
  public static final int VERSION_CODE = 2;
  public static final String VERSION_NAME = "1.1";
  public static final int TELEGRAM_API_ID = 0;
  public static final String TELEGRAM_API_HASH = "";
  public static final String BUILD_TIMESTAMP = "";
}
JAVA
find app/src/main/java $W/gen -name "*.java" > $W/sources.txt
javac -encoding UTF-8 --release 11 -cp "$ANDROID_JAR$CP" -d $W/classes @$W/sources.txt
JARS=$(echo "$CP" | tr ':' ' ')
$BT/d8 --min-api 24 --lib $ANDROID_JAR --output $W/dex $(find $W/classes -name "*.class") $JARS
cp $W/unsigned.apk $W/alertou.apk
cd $W/dex && zip -q ../alertou.apk classes*.dex && cd ../../..
if [ -d app/src/main/assets ]; then (cd app/src/main && zip -qr ../../../$W/alertou.apk assets); fi
# jniLibs no caminho certo
python3 - <<'PY'
import zipfile
z=zipfile.ZipFile('build-manual/work/alertou.apk','a')
z.write('app/src/main/jniLibs/arm64-v8a/libtdjsonjava.so','lib/arm64-v8a/libtdjsonjava.so')
z.close()
PY
$BT/zipalign -f -p 4 $W/alertou.apk $W/alertou-aligned.apk
echo BUILD_OK $W/alertou-aligned.apk
