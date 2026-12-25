import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun propOrEnv(key: String, defaultVal: String): String {
    return (project.findProperty(key) as String?)
        ?: localProps.getProperty(key)
        ?: System.getenv(key)
        ?: defaultVal
}

val enableR8 = propOrEnv("ENABLE_R8", "false").equals("true", ignoreCase = true)
val allAbis = propOrEnv("ALL_ABIS", "false").equals("true", ignoreCase = true)

android {
    namespace = "com.simpledriving.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.simpledriving.app"
        minSdk = 26
        targetSdk = 35
        versionCode = propOrEnv("APP_VERSION_CODE", "1").toIntOrNull() ?: 1
        versionName = propOrEnv("APP_VERSION_NAME", "1.0.0")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        if (!allAbis) {
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }

        val apiBaseUrl = propOrEnv("SIMPLE_DRIVING_API_URL", "https://simple-driving-kyiogobeya-oc.a.run.app/")
        val googleClientId = propOrEnv("GOOGLE_WEB_CLIENT_ID", "")
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleClientId\"")
    }

    val keystorePath = propOrEnv("KEYSTORE_FILE", "")
    signingConfigs {
        if (keystorePath.isNotBlank() && file(keystorePath).exists()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = propOrEnv("KEYSTORE_PASSWORD", "")
                keyAlias = propOrEnv("KEY_ALIAS", "simpledriving")
                keyPassword = propOrEnv("KEY_PASSWORD", "")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = enableR8
            isShrinkResources = enableR8
            if (signingConfigs.findByName("release") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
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
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Android for Cars App Library (Android Auto Navigation + Map Surface)
    val carAppVersion = "1.7.0"
    implementation("androidx.car.app:app:$carAppVersion")
    implementation("androidx.car.app:app-projected:$carAppVersion")

    // MapLibre Native Android SDK (vector map rendering + offline corridor tile cache)
    implementation("org.maplibre.gl:android-sdk:11.6.1")

    // Networking & Serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-kotlinx-serialization:2.11.0")

    // Local Persistence (Room for active round-trip & saved places + EncryptedSharedPreferences for JWTs)
    val roomVersion = "2.6.1"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Location & Native Google Sign-In (Credential Manager)
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
