import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// One key signs both the APK and the .rpk (tools/gen-signing.sh); the band matches them by certificate.
val signingProps = Properties().apply {
    val f = rootProject.file("../keys/signing.properties")
    if (f.exists()) f.inputStream().use(::load)
}

// Bundle the signed band app so the phone can install it on the band itself.
val bandAssetsDir = layout.buildDirectory.dir("generated/bandAssets")
val copyBandRpk by tasks.registering(Copy::class) {
    from(rootProject.file("../band/dist")) {
        include("com.minavigate.app.release.*.rpk")
        rename { "band.rpk" }
    }
    into(bandAssetsDir)
}
// The phone map shows the same turn icons as the band (our own shapes, tools/gen-maneuver-icons.js).
val copyManeuverIcons by tasks.registering(Copy::class) {
    from(rootProject.file("../band/src/common/m")) { include("m*.png") }
    into(bandAssetsDir.map { it.dir("maneuvers") })
}
tasks.named("preBuild") { dependsOn(copyBandRpk, copyManeuverIcons) }

android {
    sourceSets["main"].assets.srcDir(bandAssetsDir)
    namespace = "com.minavigate.app"
    compileSdk = 35

    defaultConfig {
        // Must equal the "package" in band/src/manifest.json.
        applicationId = "com.minavigate.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        // MapLibre ships native code for every ABI (~60 MB APK); current Xiaomi phones are all arm64.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        if (signingProps.isNotEmpty()) {
            create("shared") {
                storeFile = rootProject.file(signingProps.getProperty("storeFile"))
                storeType = signingProps.getProperty("storeType")
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.findByName("shared") ?: signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("shared")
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
}

dependencies {
    implementation(project(":core"))
    // Xiaomi's own SDK for messages through Mi Fitness; not in the repo (gitignored), see docs/testing.md.
    implementation(files("libs/xms-wearable-lib_1.4_release.aar"))
    implementation(libs.kotlinx.coroutines.android)
    // Interactive map and band-tile snapshots, as G Navigation does (BSD-2).
    implementation(libs.maplibre.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}
