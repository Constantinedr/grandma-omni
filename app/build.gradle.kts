plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.grandma.omni"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.grandma.omni"
        minSdk = 26
        targetSdk = 35
        // CI sets GITHUB_RUN_NUMBER, so every published APK has a higher version than the last.
        // CI also publishes it as version.txt, which the in-app update check compares against.
        val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
    }

    // One fixed key for EVERY build (debug and release, local and CI). Android only installs an
    // update over an existing app if the signature matches; with a random key per CI runner,
    // every new APK would need the old one uninstalled first, which wipes grandma's saved data.
    // The key file is NOT in git (the repo is public). CI restores it from the repository secret
    // OMNI_KEYSTORE_B64; locally it lives at app/omni-debug.keystore. Without it the build falls
    // back to the standard Android debug key (fine for trying things, but can't update the
    // phone's installed copy).
    val omniKeystore = file("omni-debug.keystore")
    signingConfigs {
        if (omniKeystore.exists()) {
            create("omni") {
                storeFile = omniKeystore
                storePassword = "android"
                keyAlias = "omni"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (omniKeystore.exists()) signingConfig = signingConfigs.getByName("omni")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (omniKeystore.exists()) "omni" else "debug")
        }
    }

    // blocklist/blocklist.txt at the repo root is packaged as the asset "blocklist.txt".
    sourceSets {
        getByName("main") {
            assets.srcDirs("src/main/assets", "../blocklist")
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
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.work:work-runtime-ktx:2.10.0")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for unit tests (android.jar only has stubs); used by the landline parser tests.
    testImplementation("org.json:json:20240303")
}
