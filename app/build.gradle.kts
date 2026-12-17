plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.kaitai.ide"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kaitai.ide"
        minSdk = 24
        targetSdk = 35
        versionCode = 32
        versionName = "0.8.5"
    }

    signingConfigs {
        create("ci") {
            // 签名密钥:signing/markor.keystore(用户指定,长期使用);
            // KS_* 环境变量保留给将来接入 Actions Secrets 时覆盖
            storeFile = rootProject.file(
                System.getenv("KS_FILE") ?: "signing/markor.keystore")
            storeType = "pkcs12"
            storePassword = (System.getenv("KS_STORE_PASSWORD") ?: "")
                .ifEmpty { "dA1j-s3r4nt0KnJyANOHMIrAbRUEUK26" }
            keyAlias = (System.getenv("KS_ALIAS") ?: "").ifEmpty { "markor" }
            keyPassword = (System.getenv("KS_KEY_PASSWORD") ?: "")
                .ifEmpty { "dA1j-s3r4nt0KnJyANOHMIrAbRUEUK26" }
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
            signingConfig = signingConfigs.getByName("ci") // 固定签名:跨版本可覆盖安装
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.yaml:snakeyaml:2.2")
    testImplementation("junit:junit:4.13.2")
}
