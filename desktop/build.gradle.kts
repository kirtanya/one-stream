import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.0" apply false
    id("org.jetbrains.compose") version "1.12.2"
}

// :core is shared with the phone/TV build: give it its own output folder here so the two builds never write the
// same core/build at the same time.
project(":core").layout.buildDirectory.set(layout.buildDirectory.dir("core"))

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    // Video: libVLC (VLC.app in ~/Applications), frames drawn by Compose. No torrent library here, on purpose:
    // no BitTorrent traffic from the work Mac.
    implementation("uk.co.caprica:vlcj:4.12.1")
}

compose.desktop {
    application {
        mainClass = "com.kirtanya.reel.desktop.MainKt"
        // The work Mac's network goes through Netskope: the JVM needs the same truststore the Gradle build uses.
        // The TMDB token is read from a file at run time, never passed on the command line.
        val ts = System.getProperty("javax.net.ssl.trustStore")
        val tsPass = System.getProperty("javax.net.ssl.trustStorePassword")
        jvmArgs += listOfNotNull(
            ts?.let { "-Djavax.net.ssl.trustStore=$it" },
            tsPass?.let { "-Djavax.net.ssl.trustStorePassword=$it" },
            "-Donestream.tmdbKeyFile=${rootDir.parentFile.resolve("tmdb.key").absolutePath}",
        )
        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "One Stream"
            packageVersion = "1.0.0"
        }
    }
}
