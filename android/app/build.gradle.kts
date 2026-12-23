import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}


// 签名信息不写进仓库：从环境变量或 android/local.properties 读取
// （local.properties 已被 .gitignore 忽略，不会提交）
val localSigningProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingValue(propName: String, envName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: localSigningProps.getProperty(propName)?.takeIf { it.isNotBlank() }

val fishchatStoreFilePath = signingValue("fishchat.storeFile", "FISHCHAT_STORE_FILE") ?: "fishchat-signing.jks"
val fishchatStorePwd = signingValue("fishchat.storePassword", "FISHCHAT_STORE_PASSWORD")
val fishchatKeyAlias = signingValue("fishchat.keyAlias", "FISHCHAT_KEY_ALIAS") ?: "fishchat"
val fishchatKeyPwd = signingValue("fishchat.keyPassword", "FISHCHAT_KEY_PASSWORD")

android {
    namespace = "com.fishchat.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.fishchat.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 12
        versionName = "1.11.0"
    }

    signingConfigs {
        create("fishchat") {
            storeFile = rootProject.file(fishchatStoreFilePath)
            storePassword = fishchatStorePwd
            keyAlias = fishchatKeyAlias
            keyPassword = fishchatKeyPwd
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("fishchat")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fishchat")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

