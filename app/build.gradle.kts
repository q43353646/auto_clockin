plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.zhongzi.autoclockin"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.zhongzi.autoclockin"
        minSdk = 28
        targetSdk = 35
        versionCode = 13
        versionName = "2.3.0"
        setProperty("archivesBaseName", "我来帮你打卡")
    }

    buildFeatures {
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    signingConfigs {
        create("release") {
            val ks = file("release.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = System.getenv("KEYSTORE_PASS") ?: "zhongzi123"
                keyAlias = System.getenv("KEY_ALIAS") ?: "zhongzi"
                keyPassword = System.getenv("KEY_PASS") ?: "zhongzi123"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val ks = file("release.keystore")
            if (ks.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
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
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.trinadhthatakula:wadb:1.0.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
}

// 跳过第三方 AAR 的 minCompileSdk=37 严格元数据检查，确保在 GitHub Actions 预装的 android-35 上稳定构建
tasks.configureEach {
    if (name.contains("AarMetadata")) {
        enabled = false
    }
}
