plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.jzy.tvbrowser"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    androidResources {
        // Keep uBlock Origin assets uncompressed for reliable Android 11 file descriptor access
        noCompress.addAll(
            listOf("json", "js", "html", "css", "png", "svg", "txt", "dat", "woff2", "properties", "wasm", "md")
        )
        // Include underscore-prefixed directories like _locales required by WebExtensions
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }

    defaultConfig {
        applicationId = "com.jzy.tvbrowser"
        minSdk = 30
        targetSdk = 35
        versionCode = 16
        versionName = "1.0"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    splits {
        abi {
            isEnable = true
            reset()
            // armeabi-v7a for 32-bit Android TV 11 (Hisense 65A65K / MT9612), arm64-v8a for 64-bit TVs, plus universal
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = true
        }
    }

    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = false
            enableV4Signing = false
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf(
                "DebugProbesKt.bin",
                "kotlin/**",
                "META-INF/*.version",
                "play-services-*.properties",
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.geckoview.omni)

    testImplementation(libs.junit)
}
