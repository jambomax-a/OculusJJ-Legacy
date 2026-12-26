plugins {
    java
    application
}

group = "com.oculus"
version = "0.8.5"

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

// HOROS-20240407参照: weasis-core-img:4.12.2

repositories {
    mavenLocal()
    mavenCentral()
    // dcm4cheリポジトリ
    maven {
        url = uri("https://www.dcm4che.org/maven2/")
    }
    // Weasisリポジトリ (GitHub - master)
    maven {
        url = uri("https://raw.githubusercontent.com/nroduit/mvn-repo/master/")
        metadataSources {
            artifact()
        }
    }
    // Weasisリポジトリ (releases)
    maven {
        url = uri("https://raw.githubusercontent.com/nroduit/mvn-repo/master/releases")
        metadataSources {
            artifact()
        }
    }
    // JitPack
    maven {
        url = uri("https://jitpack.io")
    }
}

dependencies {
    // DICOM processing
    implementation("org.dcm4che:dcm4che-core:5.34.1")
    implementation("org.dcm4che:dcm4che-image:5.34.1")
    implementation("org.dcm4che:dcm4che-imageio:5.34.1")
    implementation("org.dcm4che:dcm4che-imageio-rle:5.34.1")
    implementation("org.weasis.core:weasis-core-img:4.12.2")
    implementation("org.dcm4che:dcm4che-net:5.34.1")
    // Pure Java ImageIO codecs (Java 8 fallback for JPEG / JPEG Lossless / JPEG2000)
    implementation("com.twelvemonkeys.imageio:imageio-jpeg:3.10.1")
    implementation("com.github.jai-imageio:jai-imageio-core:1.4.0")
    implementation("com.github.jai-imageio:jai-imageio-jpeg2000:1.4.0")
    // JmDNS Bonjour service discovery
    implementation("org.jmdns:jmdns:3.6.1")
    // SwingX (TreeTable support for HOROS-like outline view)
    implementation("org.swinglabs.swingx:swingx-all:1.6.5-1")
    // Database (Java 8 & Legacy OS X dyld compatible)
    implementation("org.xerial:sqlite-jdbc:3.41.2.2")
    // Logging (Java 8 compatible Logback 1.2.x)
    implementation("org.slf4j:slf4j-api:1.7.36")
    implementation("ch.qos.logback:logback-classic:1.2.13")
    // JSON/YAML processing
    implementation("com.fasterxml.jackson.core:jackson-databind:2.16.1")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.16.1")
    // GPU / Windowing (LWJGL 3) - Windows & macOS natives
    val lwjglVersion = "3.2.3"
    implementation("org.lwjgl", "lwjgl", lwjglVersion)
    implementation("org.lwjgl", "lwjgl-opengl", lwjglVersion)
    implementation("org.lwjgl", "lwjgl-glfw", lwjglVersion)
    implementation("org.lwjgl", "lwjgl-jawt", lwjglVersion)
    runtimeOnly("org.lwjgl", "lwjgl", lwjglVersion, classifier = "natives-windows")
    runtimeOnly("org.lwjgl", "lwjgl-opengl", lwjglVersion, classifier = "natives-windows")
    runtimeOnly("org.lwjgl", "lwjgl-glfw", lwjglVersion, classifier = "natives-windows")
    runtimeOnly("org.lwjgl", "lwjgl", lwjglVersion, classifier = "natives-macos")
    runtimeOnly("org.lwjgl", "lwjgl-opengl", lwjglVersion, classifier = "natives-macos")
    runtimeOnly("org.lwjgl", "lwjgl-glfw", lwjglVersion, classifier = "natives-macos")
    implementation("org.lwjglx:lwjgl3-awt:0.1.8")
    // Testing
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.1")
}

application {
    mainClass.set("com.oculus.jj.OculusJJApp")
    applicationDefaultJvmArgs = listOf(
        "-Xmx8g",
        "-Dsun.java2d.d3d=false",
        "-Dsun.java2d.opengl=false",
        "-Dapple.laf.useScreenMenuBar=true",
        "-Dcom.apple.mrj.application.apple.menu.about.name=OculusJJ"
    )
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(8)
}

tasks.withType<Javadoc>().configureEach {
    options.encoding = "UTF-8"
}

// ============================================================
// Linux 自己完結配布物（JRE バンドル、Java インストール不要）
// ============================================================
tasks.register<Copy>("distLinuxCopyJARs") {
    dependsOn("jar")
    from(tasks.jar, configurations.runtimeClasspath)
    destinationDir = file("build/linux-dist/OculusJJ/lib")
}

tasks.register<Exec>("distLinux") {
    dependsOn("distLinuxCopyJARs")
    executable = "./scripts/build-linux-dist.sh"
    args = listOf("build/linux-dist")
}

tasks.register<Tar>("distLinuxTar") {
    dependsOn("distLinux")
    archiveBaseName = "OculusJJ-0.8.5-linux-x64"
    archiveVersion = ""
    compression = Compression.GZIP
    from("build/linux-dist")
    destinationDirectory.set(file("build/distributions"))
    // jlink 済みなので不要な除外は最小限に
    exclude("**/docs")
    exclude("**/man")
    exclude("**/include")
}
