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
        versionCode = 30
        versionName = "0.8.3"
    }

    signingConfigs {
        create("ci") {
            // CI 从 Secrets 注入(MARKOR_KEYSTORE_BASE64 解码 + 密码/别名);
            // 缺省回退仓库内密钥(仅本地/过渡用)
            storeFile = rootProject.file(
                System.getenv("KS_FILE") ?: "signing/release.keystore.p12")
            storeType = "pkcs12"
            storePassword = (System.getenv("KS_STORE_PASSWORD") ?: "").ifEmpty { "kaitai2026" }
            keyAlias = (System.getenv("KS_ALIAS") ?: "").ifEmpty { "kaitai" }
            keyPassword = (System.getenv("KS_KEY_PASSWORD") ?: "").ifEmpty { "kaitai2026" }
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
