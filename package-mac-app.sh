#!/bin/bash
# package-mac-app.sh - Package OculusJJ-Legacy into a standalone macOS .app bundle
# Target: OS X 10.9 Mavericks ~ macOS 10.15 Catalina+

set -e

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
OUTPUT_DIR="$ROOT_DIR/dist"
APP_DIR="$OUTPUT_DIR/OculusJJ-Legacy.app"
CONTENTS_DIR="$APP_DIR/Contents"
MACOS_DIR="$CONTENTS_DIR/MacOS"
RESOURCES_DIR="$CONTENTS_DIR/Resources"
APP_LIB_DIR="$RESOURCES_DIR/app/lib"
JRE_DIR="$RESOURCES_DIR/jre"

echo "=========================================="
echo " Building OculusJJ-Legacy for macOS       "
echo " Target OS: OS X 10.9 Mavericks ~ 10.15+  "
echo "=========================================="

# 1. ビルド実行
echo "[1/4] Building Java 8 binaries and dependencies..."
cd "$ROOT_DIR"
./gradlew installDist

# 2. ディレクトリ構造作成
echo "[2/4] Setting up macOS .app bundle structure..."
rm -rf "$APP_DIR"
mkdir -p "$MACOS_DIR"
mkdir -p "$RESOURCES_DIR"
mkdir -p "$APP_LIB_DIR"

# ライブラリJAR群のコピー
cp -R "$ROOT_DIR/build/install/OculusJJ/lib/"* "$APP_LIB_DIR/"

# OpenCVネイティブライブラリのコピー（存在する場合）
if [ -d "$ROOT_DIR/resources/macosx-x86-64" ]; then
    mkdir -p "$RESOURCES_DIR/app/native"
    cp -R "$ROOT_DIR/resources/macosx-x86-64/"* "$RESOURCES_DIR/app/native/"
fi

# 3. Info.plist 作成
cat << 'EOF' > "$CONTENTS_DIR/Info.plist"
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key>
    <string>en</string>
    <key>CFBundleExecutable</key>
    <string>OculusJJ-Legacy</string>
    <key>CFBundleIconFile</key>
    <string>OculusJJ</string>
    <key>CFBundleIdentifier</key>
    <string>com.oculus.jj.legacy</string>
    <key>CFBundleInfoDictionaryVersion</key>
    <string>6.0</string>
    <key>CFBundleName</key>
    <string>OculusJJ Legacy</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>0.8.5</string>
    <key>CFBundleVersion</key>
    <string>0.8.5</string>
    <key>LSMinimumSystemVersion</key>
    <string>10.9</string>
    <key>NSHighResolutionCapable</key>
    <true/>
    <key>NSSupportsAutomaticGraphicsSwitching</key>
    <true/>
</dict>
</plist>
EOF

# 4. ランチャースクリプト作成
cat << 'EOF' > "$MACOS_DIR/OculusJJ-Legacy"
#!/bin/bash
# OculusJJ-Legacy macOS Launcher (OS X 10.9 Mavericks ~ macOS 10.15 Catalina)

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
CONTENTS_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
RESOURCES_DIR="$CONTENTS_DIR/Resources"

# 1. 内包JREのチェック (最優先)
if [ -x "$RESOURCES_DIR/jre/bin/java" ]; then
    JAVA_CMD="$RESOURCES_DIR/jre/bin/java"
elif [ -x "$RESOURCES_DIR/jre/Contents/Home/bin/java" ]; then
    JAVA_CMD="$RESOURCES_DIR/jre/Contents/Home/bin/java"
elif [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    JAVA_CMD="$JAVA_HOME/bin/java"
else
    JAVA_CMD="java"
fi

# 2. クラスパス
CLASSPATH="$RESOURCES_DIR/app/lib/*"

# 3. ネイティブライブラリパス
NATIVE_PATH="$RESOURCES_DIR/app/native"

# 4. JVM引数 (Java 8 & macOS 互換最適化)
JVM_ARGS=(
    "-Xms512m"
    "-Xmx4g"
    "-Djava.library.path=$NATIVE_PATH"
    "-Dsun.java2d.d3d=false"
    "-Dsun.java2d.opengl=false"
    "-Dapple.laf.useScreenMenuBar=true"
    "-Dcom.apple.mrj.application.apple.menu.about.name=OculusJJ"
    "-Dfile.encoding=UTF-8"
    "-cp" "$CLASSPATH"
)

exec "$JAVA_CMD" "${JVM_ARGS[@]}" com.oculus.jj.OculusJJApp "$@"
EOF

chmod +x "$MACOS_DIR/OculusJJ-Legacy"

# 5. JRE同梱
echo "[3/4] Downloading and bundling Temurin Java 8 JRE (macOS x64)..."
JRE_URL="https://github.com/adoptium/temurin8-binaries/releases/download/jdk8u412-b08/OpenJDK8U-jre_x64_mac_hotspot_8u412b08.tar.gz"
TEMP_ARCHIVE="$OUTPUT_DIR/temurin8_jre_mac.tar.gz"

if [ ! -f "$TEMP_ARCHIVE" ]; then
    echo "Downloading JRE from GitHub Adoptium..."
    curl -L -o "$TEMP_ARCHIVE" "$JRE_URL"
fi

echo "Extracting JRE into application bundle..."
mkdir -p "$OUTPUT_DIR/jre_temp"
tar -xzf "$TEMP_ARCHIVE" -C "$OUTPUT_DIR/jre_temp"
EXTRACTED_DIR=$(find "$OUTPUT_DIR/jre_temp" -mindepth 1 -maxdepth 1 -type d | head -n 1)

if [ -d "$EXTRACTED_DIR/Contents/Home" ]; then
    mkdir -p "$JRE_DIR"
    cp -R "$EXTRACTED_DIR/Contents/Home/"* "$JRE_DIR/"
else
    mkdir -p "$JRE_DIR"
    cp -R "$EXTRACTED_DIR/"* "$JRE_DIR/"
fi
rm -rf "$OUTPUT_DIR/jre_temp"
chmod +x "$JRE_DIR/bin/java" || true

# 6. 配布アーカイブ作成
echo "[4/4] Creating distribution archive..."
cd "$OUTPUT_DIR"
tar -czf "OculusJJ-Legacy-macOS.tar.gz" "OculusJJ-Legacy.app"
zip -r -q "OculusJJ-Legacy-macOS.zip" "OculusJJ-Legacy.app"

echo "=========================================="
echo " Build Complete!"
echo " Output: $APP_DIR"
echo " Archive: $OUTPUT_DIR/OculusJJ-Legacy-macOS.tar.gz"
echo "=========================================="
