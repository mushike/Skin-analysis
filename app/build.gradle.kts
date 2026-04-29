plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.skindemo"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.skindemo"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.1.1"
    }
    aaptOptions {
        noCompress += "tflite"
    }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }

        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    applicationVariants.all {
        val variant = this

        outputs.all {
            val output = this as com.android.build.gradle.internal.api.ApkVariantOutputImpl

            val appName = "肤质分析"
            val versionName = variant.versionName
            val buildType = variant.buildType.name

            output.outputFileName = "${appName}_V${versionName}_${buildType}.apk"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.02"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    implementation("com.google.mediapipe:tasks-vision:0.10.26")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.25.1")
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
}
