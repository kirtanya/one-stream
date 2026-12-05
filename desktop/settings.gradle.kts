// One Stream for Mac (docs/MAC_APP_PLAN.md). Its own Gradle build on purpose: the phone/TV build (../settings.gradle.kts)
// is shared by several sessions, so adding a module there would make every one of their builds resolve Compose Desktop.
// Run from the repo root: ./gradlew -p desktop run
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "OneStreamMac"
include(":core")
project(":core").projectDir = file("../core")
