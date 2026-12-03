plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "studio.vici.teilen"
    compileSdk = 36

    defaultConfig {
        applicationId = "vici.studio.link"
        minSdk = 26
        targetSdk = 36
        versionCode = 100 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "1.0"
        buildConfigField("String", "SERVER_URL", "\"https://br-rapid-wildflower-bgysk6mq-teilen.compute.c-9.eu-central-1.aws.neon.tech\"")
    }

    signingConfigs {
        create("release") {
            storeFile = file("../teilen.jks")
            storePassword = System.getenv("TEILEN_STORE_PASS") ?: "teilen-vici-2026"
            keyAlias = "teilen"
            keyPassword = System.getenv("TEILEN_KEY_PASS") ?: "teilen-vici-2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
}
