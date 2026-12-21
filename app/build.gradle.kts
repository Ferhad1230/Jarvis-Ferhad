plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val releaseKeystore: String? = System.getenv("KEYSTORE_PATH")

android {
    namespace = "com.jarvis.android"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.jarvis.android"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.2.1"
    }

    signingConfigs {
        // Yalnız CI/yerel mühitdə KEYSTORE_PATH verilibsə aktivdir.
        create("release") {
            if (releaseKeystore != null && file(releaseKeystore).exists()) {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Keystore yoxdursa debug açarı ilə imzala ki, APK quraşdırıla bilsin.
            signingConfig = if (releaseKeystore != null && file(releaseKeystore).exists())
                signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.core:core-ktx:1.13.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // BYOK açarlarının Android Keystore ilə şifrələnmiş saxlanması
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Kamera önizləməsi + kadr axını
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // QR skan (Google Play Services, əlavə kamera icazəsi tələb etmir)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
}
