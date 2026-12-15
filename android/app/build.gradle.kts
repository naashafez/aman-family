plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Server URL: set AMAN_API_URL in the environment or in local.properties-style Gradle property.
val apiUrl: String = (project.findProperty("AMAN_API_URL") as String?)
    ?: System.getenv("AMAN_API_URL") ?: "https://api.amanfamily.app/"

// Optional Firebase Cloud Messaging (instant alerts and instant rule changes). Values come from the
// Firebase console (Project settings > Your apps); no google-services.json is committed. Empty = off.
// Every commit gets a higher version number, so phones can tell an update from the app they have.
val buildNumber: Int = (System.getenv("AMAN_VERSION_CODE")?.toIntOrNull()) ?: try {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD"); isIgnoreExitValue = true }
        .standardOutput.asText.get().trim().toInt()
} catch (e: Exception) { 0 }

fun fcm(name: String): String = (project.findProperty(name) as String?) ?: System.getenv(name) ?: ""

android {
    namespace = "com.amanfamily.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.amanfamily.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 2000 + buildNumber
        versionName = "2.1.$buildNumber"
        buildConfigField("String", "API_URL", "\"$apiUrl\"")
        // WebRTC ships native code per CPU type; 32-bit x86 phones do not exist in practice.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        buildConfigField("String", "FCM_PROJECT_ID", "\"${fcm("AMAN_FCM_PROJECT_ID")}\"")
        buildConfigField("String", "FCM_APP_ID", "\"${fcm("AMAN_FCM_APP_ID")}\"")
        buildConfigField("String", "FCM_API_KEY", "\"${fcm("AMAN_FCM_API_KEY")}\"")
        buildConfigField("String", "FCM_SENDER_ID", "\"${fcm("AMAN_FCM_SENDER_ID")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Release signing comes from environment variables in CI; nothing secret is stored in the repo.
        create("release") {
            val ks = System.getenv("AMAN_KEYSTORE_FILE")
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("AMAN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AMAN_KEY_ALIAS")
                keyPassword = System.getenv("AMAN_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (System.getenv("AMAN_KEYSTORE_FILE") != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        abortOnError = true
        warningsAsErrors = false
        disable += setOf("OldTargetApi", "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion",
            "Typos", "PluralsCandidate", "AppBundleLocaleChanges")
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    // Users switch language inside the app, so every language must ship in the bundle.
    bundle { language { enableSplit = false } }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(libs.firebase.messaging)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.datastore)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.webrtc)
    implementation(libs.osmdroid)
    implementation(libs.androidx.fragment)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
