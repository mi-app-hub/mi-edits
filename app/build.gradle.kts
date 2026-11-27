import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.jlees.miedits"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.jlees.miedits"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // 64-bit phones only: the bundled ffmpeg (ffmpeg/build.sh) is built for arm64-v8a, and 32-bit phones are old
        // budget models. The emulators used for testing are arm64 too
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) create("release") {
            storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        // installs next to the release app: separate package, name and data
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }

    // ffmpeg ships as jniLibs/arm64-v8a/libffmpeg.so and is run as a program, so Android must unpack it to the app's
    // native library folder at install (the only place Android 10+ lets an app run a program from). That needs the
    // libraries compressed in the APK (about half the download, too). For phones with 16 KB memory pages, unpacked
    // libraries need only their ELF segments 16 KB-aligned: ffmpeg/build.sh links ffmpeg so, and AndroidX's own are.
    // ponytail: ffmpeg run inside the app (a JNI library) would allow uncompressed, zip-aligned libraries instead
    packaging { jniLibs { useLegacyPackaging = true } }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED")
                // FfmpegBuildTest reads ffmpeg/build.sh's lists: a change there reruns the tests
                it.inputs.file(rootProject.file("ffmpeg/build.sh"))
            }
        }
    }
}

base.archivesName.set("mi-edits-${android.defaultConfig.versionName}")

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3:1.5.0-rc01")
    implementation("com.materialkolor:material-kolor:5.0.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    // the editors' live preview: playing a timeline of clips with their speed, colour and volume (editor/Preview.kt).
    // Exporting is ffmpeg's (media/). The transformer brings ExoPlayer with it
    val media3 = "1.11.1"
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.test:core:1.7.0")
}
