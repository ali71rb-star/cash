plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

android {
    namespace = "com.abrothers.cashreader"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.abrothers.cashreader"
        minSdk = 26
        targetSdk = 34
        versionCode = 35
        versionName = "1.3"

        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        resourceConfigurations += listOf("en")
    }
    androidResources { noCompress += listOf("wav", "bin") }
    signingConfigs {
        create("cashreader") {
            storeFile = rootProject.file("signing/cashreader.jks")
            storePassword = "cashreader123"
            keyAlias = "cashreader"
            keyPassword = "cashreader123"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("cashreader") }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("cashreader")
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Model 2 runs on 64 bit phones only; leaving the 32 bit engine out saves several MB.
            excludes += listOf("lib/armeabi-v7a/libonnxruntime.so", "lib/armeabi-v7a/libonnxruntime4j_jni.so")
        }
        resources { excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
        }
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    lint { checkReleaseBuilds = false; abortOnError = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity:1.9.3")
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")

    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")
}
