import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) load(f.inputStream())
}

// Short git commit the build was cut from — shown next to the version and used by the beta updater to
// tell whether the rolling "dev" prerelease is a different build than the one running. Configuration-cache
// safe via providers.exec; falls back to "unknown" outside a git checkout (e.g. a source tarball).
val gitSha: String = providers.exec {
    commandLine("git", "rev-parse", "--short", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim() }.orElse("unknown").get().ifBlank { "unknown" }

android {
    namespace = "com.applemusicktv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.applemusicktv"
        minSdk = 23
        targetSdk = 35
        versionCode = 7
        versionName = "2.1"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // Set your proxy server IP here
        // Proxy server URL. Set `proxyBaseUrl` in local.properties (gitignored)
        // to your machine's LAN IP, e.g. http://192.168.1.50:3000/. Falls back
        // to the Android-emulator host loopback. Also overridable in the Dev menu.
        val proxyBaseUrl = localProps.getProperty("proxyBaseUrl") ?: "http://10.0.2.2:3000/"
        buildConfigField("String", "PROXY_BASE_URL", "\"$proxyBaseUrl\"")
        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")
        // Spicy Lyrics CLIENT key (sl_pk_…) for standalone/no-PC lyrics. Shippable by design, but kept
        // in local.properties (gitignored) so it's not committed. Blank → standalone falls to Apple.
        val spicyKey = localProps.getProperty("spicyLyricsClientKey") ?: ""
        buildConfigField("String", "SPICY_LYRICS_KEY", "\"$spicyKey\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }


    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // A committed, stable debug keystore so EVERY build — local and CI — is signed with the
    // same key. Without it, Gradle auto-generates a throwaway ~/.android/debug.keystore per
    // machine/CI-run, so each APK is signed differently and Android refuses to update in place
    // ("App not installed" / the in-app updater fails). This is a DEBUG keystore: it uses
    // Android's universal public password ("android") and cannot publish to Play — safe to commit.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        // Release variant signed with the same committed debug keystore, so a release APK
        // installs OVER a debug build in place (same signature) — used for on-device
        // release testing and the CI release artifact. Not Play-publishable (by design).
        getByName("release") {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // lintVitalRelease crashes with IncompatibleClassChangeError (AGP lint vs Kotlin
    // analysis API mismatch) on AppleMusicApp.kt — release packaging only. Unit tests
    // still run in CI via :app:test.
    lint {
        checkReleaseBuilds = false
    }

    packaging {
        resources {
            // Kuromoji's IPADIC dictionary (~33MB of .bin) is NOT shipped in the APK — it's downloaded
            // on demand (JapaneseDictionaryPack) when the user turns on Japanese pronunciation. We keep
            // only the kuromoji classes; the dictionary binaries are excluded from packaging.
            excludes += listOf(
                "com/atilika/kuromoji/ipadic/*.bin",
                "com/atilika/kuromoji/ipadic/compile/**",
                "META-INF/*.md",
                "META-INF/*.txt",
                "META-INF/NOTICE*",
                "META-INF/LICENSE*",
                "META-INF/DEPENDENCIES",
                // BouncyCastle multi-release manifests collide with other deps' at merge time.
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/MANIFEST.MF",
            )
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)

    // TV
    implementation("androidx.tv:tv-foundation:1.0.0")
    implementation("androidx.tv:tv-material:1.0.0")

    // Compose
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")

    // Lifecycle
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.8.1")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")

    // Media3
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    // FFmpeg audio decoder extension, built from media3 1.4.1 source for armeabi-v7a.
    // Native lib lives in src/main/jniLibs; these are just the FfmpegAudioRenderer
    // classes. Gives on-device HE-AAC decoding that matches the proxy (kills chop).
    implementation(files("libs/media3-ffmpeg.jar"))

    // Network
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-moshi:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.1")
    ksp("com.squareup.moshi:moshi-kotlin-codegen:1.15.1")

    // Images
    implementation("io.coil-kt:coil-compose:2.7.0")
    // Kuromoji (IPADIC) for Japanese kanji → reading romanization. The classes ship in the APK but the
    // ~33MB dictionary .bin are excluded (see packaging{} above) and downloaded on demand from Maven
    // Central by JapaneseDictionaryPack when the user enables Japanese pronunciation.
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")

    // Gson — used by the ported Spicy renderer's AudioAnalysis (kawarp background beat data).
    implementation("com.google.code.gson:gson:2.11.0")

    // Palette (artwork → accent color)
    implementation("androidx.palette:palette-ktx:1.0.0")

    // AppCompat (for theme)
    implementation("androidx.appcompat:appcompat:1.7.0")

    // DI
    implementation("com.google.dagger:hilt-android:2.56")
    ksp("com.google.dagger:hilt-compiler:2.56")

    debugImplementation("androidx.compose.ui:ui-tooling")
}

