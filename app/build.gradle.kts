import java.text.SimpleDateFormat
import java.util.Date
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The built files carry the app's name and version (kindly-0.2.0-release.apk), not Gradle's
// default "app-release.apk".
val appVersion = "0.3.0"

base {
    archivesName.set("kindly-$appVersion")
}

android {
    namespace = "dev.kindly.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.kindly.assistant"
        minSdk = 28
        targetSdk = 35
        versionCode = 3
        versionName = appVersion
        // The speaker model's engine ships native code per processor type; phones are arm64.
        ndk { abiFilters += "arm64-v8a" }
        // Shown in Settings. Blank in a release, so a release build stays the same whenever it is built.
        resValue("string", "build_stamp", "")
    }

    // The release key never lives in the repository. It is read from keystore.properties
    // (ignored by git) on the maintainer's machine, or from environment variables in the
    // automatic build. Without either, release builds are left unsigned.
    val signing = Properties().apply {
        val file = rootProject.file("keystore.properties")
        if (file.exists()) file.inputStream().use { load(it) }
    }
    fun secret(name: String, variable: String): String? =
        signing.getProperty(name)?.takeIf { it.isNotBlank() } ?: System.getenv(variable)?.takeIf { it.isNotBlank() }
    val releaseStore = secret("storeFile", "KINDLY_KEYSTORE_FILE")

    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = secret("storePassword", "KINDLY_KEYSTORE_PASSWORD")
                keyAlias = secret("keyAlias", "KINDLY_KEY_ALIAS")
                keyPassword = secret("keyPassword", "KINDLY_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // A test build says when it was built, so the one on a phone can be told from the one before it.
            resValue("string", "build_stamp", SimpleDateFormat("d MMM HH:mm").format(Date()))
        }
        release {
            // Unused code and resources are stripped, which makes the app much smaller. The rules
            // in proguard-rules.pro keep what is reached from native code.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("roborazzi.test.record", "true")
                // Optional: -PspeakerSamples=<folder with the model and sample recordings> runs the voice check.
                it.systemProperty("kindly.speakerSamples", (project.findProperty("speakerSamples") ?: "").toString())
                it.systemProperty("kindly.wakeClips", (project.findProperty("wakeClips") ?: "").toString())
                // Robolectric takes the Android runtimes from the folder Gradle filled, and does not go online itself.
                it.dependsOn("fetchRobolectricRuntimes")
                it.systemProperty("robolectric.offline", "true")
                it.systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-runtimes").get().asFile.absolutePath)
            }
        }
    }
    packaging {
        resources {
            // Libraries ship duplicate licence files; only one copy of each can be packed.
            excludes += setOf(
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/INDEX.LIST",
            )
        }
    }
}

// The screen tests run on Robolectric, which needs a copy of Android itself: two files of 150 to
// 200 MB. Left to itself Robolectric downloads them in the middle of a test run, with no second
// try, and one failed download fails every screen test. Gradle fetches them instead: it retries,
// checks them and keeps them between builds.
//
// The Android versions the tests run against (14 and 15), in the builds Robolectric 4.14.1 expects.
// Each is asked for on its own: asked for together, Gradle would keep only the newer one.
val robolectricRuntimes = listOf("14-robolectric-10818077-i7", "15-robolectric-12650502-i7").map { version ->
    configurations.detachedConfiguration(dependencies.create("org.robolectric:android-all-instrumented:$version")).apply { isTransitive = false }
}

tasks.register<Copy>("fetchRobolectricRuntimes") {
    from(robolectricRuntimes)
    into(layout.buildDirectory.dir("robolectric-runtimes"))
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    // Screen-lock check before settings that give the assistant more room.
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")


    // Web answers: OkHttp lets the tool connect only to the address it has just checked, and Jsoup reads a page's text.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.18.3")

    // Runs the on-phone speaker-recognition model ("only respond to my voice").
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")
    // The same engine for the Mac, so the model can be checked against real recordings in tests.
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.19.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Android's org.json is only a stub in local unit tests; this is the real one.
    testImplementation("org.json:json:20240303")

    // Screenshot tests: render the real screens to PNG files on a laptop, no phone needed.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.32.2")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.32.2")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
