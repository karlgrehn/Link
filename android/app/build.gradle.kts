plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystore: String? = System.getenv("LINKED_KEYSTORE")

android {
    namespace = "studio.vici.teilen"
    compileSdk = 36

    defaultConfig {
        applicationId = "vici.studio.link"
        minSdk = 26
        targetSdk = 36
        versionCode = 110 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "1.$versionCode"
        buildConfigField("String", "SERVER_URL", "\"https://br-rapid-wildflower-bgysk6mq-teilen.compute.c-9.eu-central-1.aws.neon.tech\"")
    }

    signingConfigs {
        // Schlüssel und Passwort kommen nur aus der Umgebung (GitHub-Secrets), nie aus dem Repo.
        if (!keystore.isNullOrBlank()) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("LINKED_KEYSTORE_PASSWORD")
            keyAlias = "linked"
            keyPassword = System.getenv("LINKED_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Ohne Schlüssel (Probebau) mit dem Debug-Schlüssel: installierbar, aber nie ein Update der echten App.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
