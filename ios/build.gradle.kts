import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

val appVersion: String = Regex("""MARKETING_VERSION:\s*"?([^"\s]+)""")
    .find(file("App/project.yml").readText())?.groupValues?.get(1) ?: error("MARKETING_VERSION not found in ios/App/project.yml")

// Key for subtitle search on OpenSubtitles.com, from the same places as in the other builds: CI, or
// `opensubtitles.apiKey` in local.properties. Without it the app has no online subtitles.
val openSubtitlesKey: String = System.getenv("ELM_OPENSUBTITLES_KEY").orEmpty().trim().ifEmpty {
    val properties = Properties()
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use(properties::load)
    properties.getProperty("opensubtitles.apiKey").orEmpty().trim()
}
require(openSubtitlesKey.all { it.isLetterOrDigit() }) { "The OpenSubtitles key may only have letters and digits" }

// -Pelm.appStore=true makes the App Store variant, without recording (see AppModel.RECORDING).
val appStore: Boolean = providers.gradleProperty("elm.appStore").orNull == "true"

// Where the newest version is announced (see app/build.gradle.kts); the App Store updates its own apps.
val updateUrl: String = if (appStore) "" else System.getenv("ELM_UPDATE_URL").orEmpty().trim()
require(updateUrl.isEmpty() || updateUrl.startsWith("https://") && '"' !in updateUrl && '$' !in updateUrl) { "ELM_UPDATE_URL must be an https:// address" }

// The iPhone / iPad app: screens and logic here, the Swift shell (VLC, app start) in ios/App.
// The JVM target only runs the tests, which also draw the screens to pictures without a Mac.
kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "ElmShared"
            isStatic = true
            binaryOption("bundleId", "io.github.ta3hrj.elm.shared")
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(writeVersion())
            dependencies {
                implementation(project(":core"))
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.okio)
                implementation(libs.cmp.runtime)
                implementation(libs.cmp.foundation)
                implementation(libs.cmp.ui)
                implementation(libs.cmp.material3)
                implementation(libs.cmp.material.icons.extended)
                implementation(libs.coil3.compose)
            }
        }
        iosMain.dependencies {
            implementation(libs.coil3.network.ktor3)
            implementation(libs.ktor.client.darwin)
        }
        jvmTest.dependencies {
            implementation(kotlin("test-junit"))
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// The same task name as in the other modules.
tasks.register("test") { dependsOn("jvmTest") }

/** The version shown in About, and the key for the subtitle search. */
fun writeVersion(): TaskProvider<Task> = tasks.register("writeVersion") {
    val out = layout.buildDirectory.dir("generated/version")
    val version = appVersion
    val key = openSubtitlesKey
    val store = appStore
    val update = updateUrl
    inputs.property("version", version)
    inputs.property("key", key)
    inputs.property("store", store)
    inputs.property("update", update)
    outputs.dir(out)
    doLast {
        out.get().asFile.resolve("Version.kt").writeText("package io.github.ta3hrj.elm.mobile\n\nconst val APP_VERSION = \"$version\"\ninternal const val OPENSUBTITLES_KEY = \"$key\"\ninternal const val APP_STORE = $store\ninternal const val UPDATE_URL = \"$update\"\n")
    }
}

tasks.withType<Test>().configureEach {
    jvmArgs("-Duser.language=en", "-Duser.country=US")
    // ./gradlew :ios:jvmTest -Dshots=DIR draws the screens (and the app icon) to pictures there.
    System.getProperty("shots")?.let {
        systemProperty("shots", it)
        outputs.upToDateWhen { false }
    }
}
