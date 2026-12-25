# package-mac-app.ps1 - Package OculusJJ-Legacy into a standalone macOS .app bundle
param(
    [switch]$SkipBuild,
    [switch]$IncludeJRE = $true,
    [string]$Version = "0.8.4"
)

$ErrorActionPreference = "Stop"

$RootDir = $PSScriptRoot
$OutputDir = Join-Path $RootDir "dist"
$AppDir = Join-Path $OutputDir "OculusJJ-Legacy.app"
$ContentsDir = Join-Path $AppDir "Contents"
$MacOSDir = Join-Path $ContentsDir "MacOS"
$ResourcesDir = Join-Path $ContentsDir "Resources"
$AppLibDir = Join-Path $ResourcesDir "app\lib"
$JreDir = Join-Path $ResourcesDir "jre"

Write-Host "==========================================" -ForegroundColor Cyan
Write-Host " Building OculusJJ-Legacy for macOS       " -ForegroundColor Cyan
Write-Host " Target OS: OS X 10.9 Mavericks ~ 10.15+  " -ForegroundColor Cyan
Write-Host "==========================================" -ForegroundColor Cyan

# 1. ビルド実行
if (-not $SkipBuild) {
    Write-Host "[1/4] Building Java 8 binaries and dependencies..." -ForegroundColor Yellow
    Push-Location $RootDir
    try {
        & .\gradlew.bat installDist
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle build failed with code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
} else {
    Write-Host "[1/4] Skipping build as requested..." -ForegroundColor Gray
}

# 2. .app ディレクトリのセットアップ
Write-Host "[2/4] Setting up macOS .app bundle structure..." -ForegroundColor Yellow
if (Test-Path $AppDir) {
    Remove-Item -Recurse -Force $AppDir
}
New-Item -ItemType Directory -Force -Path $MacOSDir | Out-Null
New-Item -ItemType Directory -Force -Path $ResourcesDir | Out-Null
New-Item -ItemType Directory -Force -Path $AppLibDir | Out-Null

# JARライブラリ群のコピー
$InstallLibDir = Join-Path $RootDir "build\install\OculusJJ\lib"
if (-not (Test-Path $InstallLibDir)) {
    throw "Install directory not found: $InstallLibDir. Run build first."
}
Copy-Item "$InstallLibDir\*" -Destination $AppLibDir -Recurse -Force

# OpenCVネイティブライブラリのコピー（存在する場合）
$MacNativeDir = Join-Path $RootDir "resources\macosx-x86-64"
if (Test-Path $MacNativeDir) {
    $NativeDest = Join-Path $ResourcesDir "app\native"
    New-Item -ItemType Directory -Force -Path $NativeDest | Out-Null
    Copy-Item "$MacNativeDir\*" -Destination $NativeDest -Recurse -Force
}

# 3. Info.plist の生成
$InfoPlist = @"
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
    <string>$Version</string>
    <key>CFBundleVersion</key>
    <string>$Version</string>
    <key>LSMinimumSystemVersion</key>
    <string>10.9</string>
    <key>NSHighResolutionCapable</key>
    <true/>
    <key>NSSupportsAutomaticGraphicsSwitching</key>
    <true/>
</dict>
</plist>
"@
[System.IO.File]::WriteAllText((Join-Path $ContentsDir "Info.plist"), $InfoPlist, (New-Object System.Text.UTF8Encoding($false)))

# 4. ランチャースクリプトの生成 (LF改行必須)
$LauncherScript = @'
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
'@ -replace "`r`n", "`n"

$LauncherPath = Join-Path $MacOSDir "OculusJJ-Legacy"
[System.IO.File]::WriteAllText($LauncherPath, $LauncherScript, (New-Object System.Text.UTF8Encoding($false)))

# 5. JREのダウンロードと同梱
if ($IncludeJRE) {
    Write-Host "[3/4] Downloading and bundling Temurin Java 8 JRE (macOS x64)..." -ForegroundColor Yellow
    $JreUrl = "https://github.com/adoptium/temurin8-binaries/releases/download/jdk8u412-b08/OpenJDK8U-jre_x64_mac_hotspot_8u412b08.tar.gz"
    $TempArchive = Join-Path $OutputDir "temurin8_jre_mac.tar.gz"
    
    if (-not (Test-Path $TempArchive)) {
        Write-Host "Downloading JRE from GitHub Adoptium..." -ForegroundColor Cyan
        Invoke-WebRequest -Uri $JreUrl -OutFile $TempArchive
    }

    Write-Host "Extracting JRE into application bundle..." -ForegroundColor Cyan
    $ExtractTemp = Join-Path $OutputDir "jre_temp"
    if (Test-Path $ExtractTemp) { Remove-Item -Recurse -Force $ExtractTemp }
    New-Item -ItemType Directory -Force -Path $ExtractTemp | Out-Null
    
    # tar で展開
    tar -xzf $TempArchive -C $ExtractTemp
    
    # 展開されたディレクトリを探す
    $ExtractedSub = Get-ChildItem $ExtractTemp | Where-Object { $_.PSIsContainer } | Select-Object -First 1
    if ($ExtractedSub) {
        $SourceHome = Join-Path $ExtractedSub.FullName "Contents\Home"
        if (-not (Test-Path $SourceHome)) {
            $SourceHome = $ExtractedSub.FullName
        }
        New-Item -ItemType Directory -Force -Path $JreDir | Out-Null
        Copy-Item "$SourceHome\*" -Destination $JreDir -Recurse -Force
    }
    Remove-Item -Recurse -Force $ExtractTemp
} else {
    Write-Host "[3/4] Skipping JRE bundling..." -ForegroundColor Gray
}

# 6. 配布用アーカイブの作成 (Unix実行権限・シンボリックリンクを保持)
Write-Host "[4/4] Creating distribution archives with Unix permissions..." -ForegroundColor Yellow
$VersionedZipPath = Join-Path $OutputDir "OculusJJ-Legacy-v$Version-macOS.zip"
$VersionedTarPath = Join-Path $OutputDir "OculusJJ-Legacy-v$Version-macOS.tar.gz"
$ZipPath = Join-Path $OutputDir "OculusJJ-Legacy-macOS.zip"
$TarPath = Join-Path $OutputDir "OculusJJ-Legacy-macOS.tar.gz"
if (Test-Path $VersionedZipPath) { Remove-Item -Force $VersionedZipPath }
if (Test-Path $VersionedTarPath) { Remove-Item -Force $VersionedTarPath }
if (Test-Path $ZipPath) { Remove-Item -Force $ZipPath }
if (Test-Path $TarPath) { Remove-Item -Force $TarPath }

$ArchiveScript = Join-Path $RootDir "scripts\package_mac_archives.py"
$IconsDir = Join-Path $RootDir "src\main\resources\icons"
$PyArgs = @($ArchiveScript, "--app-dir", $AppDir, "--tar-gz", $VersionedTarPath, "--zip", $VersionedZipPath)
if (Test-Path $IconsDir) {
    $PyArgs += @("--icons-dir", $IconsDir)
}
if ($IncludeJRE -and (Test-Path (Join-Path $OutputDir "temurin8_jre_mac.tar.gz"))) {
    $PyArgs += @("--jre-tar", (Join-Path $OutputDir "temurin8_jre_mac.tar.gz"))
}
& python @PyArgs
if ($LASTEXITCODE -ne 0) {
    throw "Failed to create macOS archives with Unix permissions (exit code $LASTEXITCODE)"
}
Copy-Item -Force $VersionedZipPath $ZipPath
Copy-Item -Force $VersionedTarPath $TarPath

Write-Host "==========================================" -ForegroundColor Green
Write-Host " Build Complete! (v$Version)              " -ForegroundColor Green
Write-Host " Output: $AppDir" -ForegroundColor Green
Write-Host " Archive: $VersionedZipPath" -ForegroundColor Green
Write-Host " Tarball: $VersionedTarPath" -ForegroundColor Green
Write-Host " Legacy Archive: $ZipPath" -ForegroundColor Green
Write-Host " Legacy Tarball: $TarPath" -ForegroundColor Green
Write-Host "==========================================" -ForegroundColor Green
