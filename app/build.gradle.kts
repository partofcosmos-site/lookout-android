plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.partofcosmos.lookout"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.partofcosmos.lookout"
        minSdk = 26
        targetSdk = 36
        versionCode = 43
        versionName = "4.4.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("LOOKOUT_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank() && file(ksPath).exists()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("LOOKOUT_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LOOKOUT_KEY_ALIAS")
                keyPassword = System.getenv("LOOKOUT_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val ksPath = System.getenv("LOOKOUT_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank() && file(ksPath).exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.browser:browser:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    // Jetpack Media3 Transformer for native on-device trim, multi-cut, redaction & speed export
    val media3Version = "1.11.1"
    implementation("androidx.media3:media3-transformer:$media3Version")
    implementation("androidx.media3:media3-effect:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")
    implementation("androidx.media3:media3-muxer:$media3Version")

    // Shizuku optional zero-interruption capture (UID 2000)
    val shizukuVersion = "13.1.5"
    implementation("dev.rikka.shizuku:api:$shizukuVersion")
    implementation("dev.rikka.shizuku:provider:$shizukuVersion")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")

    // Networking & Coroutines
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Unit tests
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")
}

tasks.register("verifyNoActiveLookoutRecording") {
    doLast {
        if (project.findProperty("forceLookoutInstall") == "true") return@doLast
        val adb = android.adbExecutable.absolutePath
        val targetSerial = System.getenv("ANDROID_SERIAL")
        val serials = if (!targetSerial.isNullOrBlank()) listOf(targetSerial) else {
            runCatching {
                ProcessBuilder(adb, "devices").start().inputStream.bufferedReader().readLines()
                    .mapNotNull { Regex("^(\\S+)\\s+device(\\s|$)").find(it)?.groupValues?.get(1) }
            }.getOrDefault(emptyList())
        }
        for (s in serials) {
            val out = runCatching {
                ProcessBuilder(adb, "-s", s, "shell", "dumpsys", "activity", "services", "com.partofcosmos.lookout")
                    .redirectErrorStream(true).start().inputStream.bufferedReader().readText()
            }.getOrDefault("")
            if (out.contains("LookoutCaptureService") && out.contains("isForeground=true")) {
                throw GradleException(
                    "BLOCKED: Active/paused Lookout recording detected on $s. " +
                    "Stop the recording, target another device via ANDROID_SERIAL, or pass -PforceLookoutInstall=true."
                )
            }
        }
    }
}

tasks.configureEach {
    if (name.startsWith("install") && (name.endsWith("Debug") || name.endsWith("Release"))) {
        dependsOn("verifyNoActiveLookoutRecording")
    }
}
