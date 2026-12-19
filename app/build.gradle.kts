import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreMap = mutableMapOf<String, String>().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.readLines(Charsets.UTF_8).forEach { raw ->
            val line = raw.trimStart('\uFEFF').trim()
            if (line.isNotEmpty() && !line.startsWith("#") && line.contains("=")) {
                val idx = line.indexOf('=')
                put(line.substring(0, idx).trim(), line.substring(idx + 1).trim())
            }
        }
    }
}

val releaseStoreFile = keystoreMap["storeFile"] ?: System.getenv("AD_STORE_FILE")
val releaseStorePassword = keystoreMap["storePassword"] ?: System.getenv("AD_STORE_PASSWORD")
val releaseKeyAlias = keystoreMap["keyAlias"] ?: System.getenv("AD_KEY_ALIAS")
val releaseKeyPassword = keystoreMap["keyPassword"] ?: System.getenv("AD_KEY_PASSWORD")
val hasReleaseSigning = !releaseStoreFile.isNullOrBlank()
    && !releaseStorePassword.isNullOrBlank()
    && !releaseKeyAlias.isNullOrBlank()
    && !releaseKeyPassword.isNullOrBlank()
    && file(releaseStoreFile).exists()

android {
    namespace = "me.zya.anotherdimension"
    compileSdk = 35
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "me.zya.anotherdimension"
        minSdk = 28 // Android 9.0 (Pie) and up
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
}
