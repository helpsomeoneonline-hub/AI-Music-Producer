import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

/** Repo secret to build value. Scrambled only so it isn't plain text in the APK; that is not real protection. */
fun builtInKey(name: String): String {
    val k = (System.getenv(name) ?: "").trim().toByteArray()
    return Base64.getEncoder().encodeToString(ByteArray(k.size) { (k[it].toInt() xor (0x5A + it % 31)).toByte() })
}

android {
    namespace = "com.byso.musicproducer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.byso.musicproducer"
        minSdk = 26
        targetSdk = 35
        versionCode = runNumber
        versionName = "0.2.$runNumber"
        buildConfigField("String", "KEY_ASTRA", "\"${builtInKey("OPENAI_API_KEY")}\"")
        buildConfigField("String", "KEY_GEMINI", "\"${builtInKey("GEMINI_API_KEY")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val path = System.getenv("SIGNING_STORE_FILE")
            if (!path.isNullOrBlank()) {
                storeFile = file(path)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
                storeType = "pkcs12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Real phones only: keeps the download small.
            ndk { abiFilters += "arm64-v8a" }
            if (!System.getenv("SIGNING_STORE_FILE").isNullOrBlank())
                signingConfig = signingConfigs.getByName("release")
        }
        debug { ndk { abiFilters += listOf("arm64-v8a", "x86_64") } }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    lint { checkReleaseBuilds = false; abortOnError = false }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
    testOptions.unitTests.all {
        it.maxHeapSize = "2g"
        it.testLogging { showStandardStreams = true; events("passed", "failed", "skipped") }
    }
}

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.22.0")

    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
