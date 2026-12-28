import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Signing comes only from environment/CI secrets; no keystore is ever committed.
val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")

android {
    namespace = "com.blutheist.music"
    compileSdk = 35
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.blutheist.music"   // unchanged: installs over the old APK as an update
        minSdk = 26
        targetSdk = 35
        versionCode = 100
        versionName = "2.0.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        // Blutheist's Supabase project comes from CI secrets / the environment, never from the repo (a copy of this code
        // doesn't come wired to Blutheist's database). Accounts stay off, as in the original (config.ts ACCOUNTS_ENABLED = false).
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        buildConfigField("String", "SUPABASE_URL", q(System.getenv("BYTUNE_SUPABASE_URL") ?: ""))
        buildConfigField("String", "SUPABASE_ANON_KEY", q(System.getenv("BYTUNE_SUPABASE_KEY") ?: ""))
        buildConfigField("boolean", "ACCOUNTS_ENABLED", "false")
    }

    signingConfigs {
        if (ksPath != null) create("release") {
            storeFile = file(ksPath)
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ANDROID_KEY_ALIAS")
            keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true          // was false in the WebView build
            isShrinkResources = true        // was false in the WebView build
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (ksPath != null) signingConfig = signingConfigs.getByName("release")
            // CI's install check only (no key set): the minified APK signed with the debug key, never for publishing
            else if (System.getenv("BLUTHEIST_TEST_SIGN") == "1") signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    // AGP's built-in Kotlin takes its JVM target from targetCompatibility
    // media3's UnstableApi is a lint-level (androidx) marker, not a Kotlin opt-in one, so there is no compiler flag for it
    // a failing unit test names itself and its reason in the CI log
    testOptions.unitTests.all {
        it.testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.graphics)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.navigation)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.okhttp)
    implementation(libs.coroutines)
    implementation(libs.serialization.json)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore)
    implementation(libs.coil)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.core.ktx)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}
