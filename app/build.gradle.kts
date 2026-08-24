import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.nerva.app"
    compileSdk = 34

    // Signing Config — loaded from keystore.properties (NOT in VCS)
    val keystoreFile = rootProject.file("keystore.properties")
    val keyProps = if (keystoreFile.exists()) {
        Properties().apply { load(keystoreFile.inputStream()) }
    } else null

    // Signing configs (must be before buildTypes that reference them)
    signingConfigs {
        create("release") {
            if (keyProps != null) {
                storeFile = rootProject.file(keyProps["storeFile"]!!)
                storePassword = keyProps["storePassword"] as String
                keyAlias = keyProps["keyAlias"] as String
                keyPassword = keyProps["keyPassword"] as String
            }
        }
    }

    defaultConfig {
        applicationId = "com.nerva.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"

        // Vector drawable support for older devices
        vectorDrawables.useSupportLibrary = true

        // URL Config — accessible via BuildConfig.HOME_URL (configured via gradle.properties)
        buildConfigField("String", "HOME_URL", "\"${System.getenv("HOME_URL") ?: "http://10.0.2.2/nerva"}\"")
        buildConfigField("String", "APP_VERSION", "\"1.0.0\"")
        buildConfigField("Boolean", "IS_DEBUG", "true")
    }

    buildTypes {
        debug {
            isDebuggable = true
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            signingConfig = signingConfigs.getByName("debug")
        }

        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (keystoreFile.exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
        buildConfig = true
    }

    // Packaging
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        disable += "MissingApplicationIcon"
        abortOnError = false
    }
}

dependencies {
    implementation(libs.core.ktx)
    implementation(libs.appcompat)
    implementation(libs.swiperefreshlayout)
    implementation(libs.activity.ktx)

    testImplementation(libs.junit)
}