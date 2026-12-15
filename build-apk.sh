#!/usr/bin/env bash
# Build APK thủ công bằng aapt2 + javac + d8 (không cần Gradle daemon).
# Dùng khi máy build không chạy được Gradle; project Gradle trong android/ vẫn dùng bình thường ở máy khác.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="$ROOT/toolchain/android-sdk"
BT="$SDK/build-tools/34.0.0"
JAVA="$ROOT/toolchain/jdk/bin/java"
JAVAC="$ROOT/toolchain/jdk/bin/javac"
KEYTOOL="$ROOT/toolchain/jdk/bin/keytool"
export JAVA_HOME="$ROOT/toolchain/jdk"
export PATH="$JAVA_HOME/bin:$PATH"
DEPS="$ROOT/downloads/deps"
APP="$ROOT/android/app/src/main"
GRADLE_FILE="$ROOT/android/app/build.gradle"
WORK="$ROOT/build/manual"
# Khớp defaultConfig trong build.gradle. Nếu không đọc được thì dùng bản hiện tại.
VERSION_CODE=22
VERSION_NAME=2.4.4
if [[ -f "$GRADLE_FILE" ]]; then
  parsed_code="$(sed -n "s/^[[:space:]]*versionCode[[:space:]]\+\([0-9][0-9]*\).*/\1/p" "$GRADLE_FILE" | head -n 1)"
  parsed_name="$(sed -n "s/^[[:space:]]*versionName[[:space:]]\+['\"]\([^'\"]*\)['\"].*/\1/p" "$GRADLE_FILE" | head -n 1)"
  if [[ -n "$parsed_code" ]]; then VERSION_CODE="$parsed_code"; fi
  if [[ -n "$parsed_name" ]]; then VERSION_NAME="$parsed_name"; fi
fi
OUT="$ROOT/build/LyLyVoice-${VERSION_NAME}.apk"

rm -rf "$WORK"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex" "$WORK/vosk" "$ROOT/build"

# Giải nén AAR của Vosk (classes.jar + libvosk.so arm64 cho M21)
unzip -qo "$DEPS/vosk-android-0.3.75.aar" -d "$WORK/vosk"
mkdir -p "$WORK/jna"
unzip -qo "$DEPS/jna-5.13.0.aar" -d "$WORK/jna"

CP="$SDK/platforms/android-34/android.jar:$WORK/vosk/classes.jar:$WORK/jna/classes.jar:$DEPS/okhttp-4.12.0.jar:$DEPS/okio-jvm-3.6.0.jar:$DEPS/kotlin-stdlib-1.8.21.jar:$DEPS/annotations-13.0.jar"

# 1) Đóng gói tài nguyên + manifest + assets (model Vosk) và sinh R.java
# aapt2 cần thuộc tính package (Gradle tự chèn từ namespace nên manifest gốc không có)
sed 's|<manifest |<manifest package="com.beibei.voice" |' "$APP/AndroidManifest.xml" > "$WORK/AndroidManifest.xml"
"$BT/aapt2" compile --dir "$APP/res" -o "$WORK/compiled_res.zip"
"$BT/aapt2" link \
  -o "$WORK/unsigned.apk" \
  "$WORK/compiled_res.zip" \
  -I "$SDK/platforms/android-34/android.jar" \
  --manifest "$WORK/AndroidManifest.xml" \
  -A "$APP/assets" \
  --java "$WORK/gen" \
  --min-sdk-version 26 --target-sdk-version 31 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"

# 2) Biên dịch Java
find "$APP/java" "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
"$JAVAC" --release 11 -encoding UTF-8 -cp "$CP" -d "$WORK/classes" @"$WORK/sources.txt"

# 3) Chuyển sang dex (kèm thư viện phụ thuộc)
"$BT/d8" --min-api 26 --lib "$SDK/platforms/android-34/android.jar" \
  --output "$WORK/dex" \
  $(find "$WORK/classes" -name '*.class') \
  "$WORK/vosk/classes.jar" \
  "$WORK/jna/classes.jar" \
  "$DEPS/okhttp-4.12.0.jar" \
  "$DEPS/okio-jvm-3.6.0.jar" \
  "$DEPS/kotlin-stdlib-1.8.21.jar"

# 4) Cho dex + native lib vào APK
mkdir -p "$WORK/stage/lib/arm64-v8a"
cp "$WORK"/dex/*.dex "$WORK/stage/"
cp "$WORK/vosk/jni/arm64-v8a/libvosk.so" "$WORK/stage/lib/arm64-v8a/"
cp "$WORK/jna/jni/arm64-v8a/libjnidispatch.so" "$WORK/stage/lib/arm64-v8a/"
(cd "$WORK/stage" && zip -q -r "$WORK/unsigned.apk" .)

# 4b) Nén tối đa model Vosk + dex trong APK (giải nén khi cài, giữ nguyên chất lượng).
# Android giải nén .so khi cài (extractNativeLibs mặc định) nên nén luôn cho gọn.
python3 - "$WORK/unsigned.apk" <<'PYEOF'
import zipfile, sys, os
src = sys.argv[1]; dst = src + '.repack'
zin = zipfile.ZipFile(src)
zout = zipfile.ZipFile(dst, 'w', zipfile.ZIP_DEFLATED, compresslevel=9)
for item in zin.infolist():
    data = zin.read(item.filename)
    # resources.arsc và tài nguyên res phải để không nén: Android từ chối cài
    # và mất icon nếu nén các file này. Chỉ nén model, dex và thư viện.
    if item.filename == 'resources.arsc' or item.filename.startswith('res/'):
        zout.writestr(item.filename, data, compress_type=zipfile.ZIP_STORED)
    else:
        zout.writestr(item.filename, data)
zout.close(); zin.close()
os.replace(dst, src)
PYEOF

# 5) Căn lề + ký bằng khóa debug (cài trực tiếp lên M21, không lên Play Store)
"$BT/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ ! -f "$ROOT/build/debug.keystore" ]; then
  "$KEYTOOL" -genkeypair -keystore "$ROOT/build/debug.keystore" \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Ly Ly Voice, O=Home, C=VN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$ROOT/build/debug.keystore" \
  --ks-pass pass:android --key-pass pass:android \
  --out "$OUT" "$WORK/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT" | head -5
ls -la "$OUT"
echo "APK_OK $OUT"
