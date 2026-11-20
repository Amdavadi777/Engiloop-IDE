import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// Backend settings come from local.properties (never committed) or -P flags. Empty means
// the build runs without accounts or subscriptions and says so in the app.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun setting(key: String): String = (findProperty(key) as String?) ?: localProps.getProperty(key) ?: ""

android {
    namespace = "ai.engiloop.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "ai.engiloop.app"
        minSdk = 29 // Android 10, spec minimum
        targetSdk = 36 // Google Play requires API 36 for new apps and updates from 31 Aug 2026
        versionCode = 1
        versionName = "0.9.0"
        ndk { abiFilters += "arm64-v8a" } // the engine is only published for ARM64
        buildConfigField("String", "BACKEND_URL", "\"${setting("engiloop.backendUrl")}\"")
        buildConfigField("String", "BACKEND_ANON_KEY", "\"${setting("engiloop.backendAnonKey")}\"")
    }

    // Release signing comes from local.properties (never committed). Without it, release
    // builds are unsigned and Play App Signing can still be used with an upload key later.
    val storeFilePath = setting("engiloop.signing.storeFile")
    signingConfigs {
        if (storeFilePath.isNotEmpty()) create("release") {
            storeFile = file(storeFilePath)
            storePassword = setting("engiloop.signing.storePassword")
            keyAlias = setting("engiloop.signing.keyAlias")
            keyPassword = setting("engiloop.signing.keyPassword")
        }
    }

    buildTypes {
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        // proot and its loader must be extracted to nativeLibraryDir, the only app-owned
        // location Android 10+ lets us exec from.
        jniLibs.useLegacyPackaging = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Room schema history, so later migrations can be tested against real old schemas.
    ksp { arg("room.schemaLocation", "$projectDir/schemas") }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))

    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-service:2.9.1")
    implementation("androidx.work:work-runtime-ktx:2.10.2")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("com.android.billingclient:billing:8.0.0")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    testImplementation(kotlin("test"))
}
