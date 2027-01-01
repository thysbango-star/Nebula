plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.nebula.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nebula.assistant"
        minSdk = 26          // Android 8+ (newer features switch on where the phone has them)
        targetSdk = 35
        // Cloud builds number themselves so each new APK installs over the last one.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "3.6.$build"

        ndk {
            // Phones only (arm64): the x86_64 copy for emulators added 13 MB to every download.
            abiFilters += if (project.hasProperty("abiAll")) listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a")
        }
    }

    // The cloud build provides the signing key through GitHub secrets.
    val keystorePath = System.getenv("NEBULA_KEYSTORE")
    signingConfigs {
        if (keystorePath != null) {
            create("nebula") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("NEBULA_KEY_PASSWORD")
                keyAlias = "nebula"
                keyPassword = System.getenv("NEBULA_KEY_PASSWORD")
            }
        }
    }

    // API check (-PapiCheck): lists every call to an Android API newer than minSdk that isn't guarded.
    if (project.hasProperty("apiCheck")) {
        lint {
            checkOnly += setOf("NewApi", "InlinedApi")
            abortOnError = false
            textReport = true
            textOutput = file("stdout")
            checkDependencies = false
        }
    }

    buildTypes {
        release {
            signingConfig = if (keystorePath != null) signingConfigs.getByName("nebula")
                            else signingConfigs.getByName("debug")
            // Strip unused library code (the full icon set alone was ~35 MB). Names are kept (no obfuscation) so
            // crash reports stay readable and nothing that looks classes up by name can break.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }

    // The speech model files must stay uncompressed so the engine can read them from assets.
    androidResources { noCompress += listOf("onnx", "txt") }

    packaging { jniLibs { useLegacyPackaging = true } }

    // Pages shared with the desktop app (the Mood PLAY TV screen), served to TVs from the phone.
    sourceSets { getByName("main") { assets.srcDirs("src/main/assets", "../shared") } }

    // The notch film (app/src/test/.../NotchFilm.kt) renders every notch animation with Robolectric.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "4g"
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("nebula.film", if (project.hasProperty("film")) "1" else "0")
                it.systemProperty("nebula.filmDir", rootProject.layout.buildDirectory.dir("notch-film").get().asFile.absolutePath)
                it.systemProperty("nebula.ffmpeg", (project.findProperty("ffmpeg") ?: "").toString())
                it.systemProperty("nebula.filmLogos", (project.findProperty("filmLogos") ?: "").toString())
                it.testLogging { showStandardStreams = true }
            }
        }
    }
}

dependencies {
    // Offline wake word engine (sherpa-onnx, Apache 2.0), bundled locally.
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Nebula Beam: QR codes for Beam Link
    implementation("com.google.zxing:core:3.5.3")
    // Bump: phone-to-phone links for contact cards and photos (Bluetooth + Wi-Fi Direct, no internet needed)
    implementation("com.google.android.gms:play-services-nearby:19.3.0")
    // Play services brings an old Fragment library; the Activity Result APIs need 1.3 or newer.
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    // Nebula 3.6: Live (WebSocket to Gemini Live) and Camera Live
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.media:media:1.7.0") // Mood PLAY: repeat / shuffle on any music app's session

    // Only for recording the notch film on CI (not in the app).
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
}
