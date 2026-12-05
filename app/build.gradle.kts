plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.hyperlauncher.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hyperlauncher.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.2.1"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
            val abiOverride = providers.gradleProperty("hyperlauncher.abis").orNull
            if (!abiOverride.isNullOrBlank()) {
                val abis = abiOverride.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (abis.isNotEmpty()) {
                    abiFilters.clear()
                    abiFilters += abis
                }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}
