plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

android {
    namespace = "com.smartheritage.kit"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.smartheritage.kit"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0-offline"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Target SM8650 / Snapdragon 64-bit ARM devices (eliminates ~13.4 MB of unused x86/x86_64/armeabi-v7a .so)
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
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

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // Keep binary citypack assets, GLB models & compiled QNN/ONNX models uncompressed for mmap
        noCompress += listOf("onnx", "data", "glb", "db", "bin", "dlc")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":core:thermal"))
    implementation(project(":core:orchestrator"))
    implementation(project(":core:citypack"))
    implementation(project(":core:input_source"))
    implementation(project(":core:ai_runtime"))
    implementation(project(":feature:georag"))
    implementation(project(":feature:timelens_ar"))
    implementation(project(":feature:voice_guide"))
    implementation(project(":feature:camera_ar"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
}
