plugins {
    id("com.android.application")
}

android {
    namespace = "eu.project_simple.adbautoenable"
    compileSdk = 36
    buildFeatures { buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }

    defaultConfig {
        applicationId = "io.github.keaneo.adbautoenable"
        // Wireless debugging was introduced in Android 11. Horizon OS targets Android 14.
        minSdk = 30
        targetSdk = 34
        versionCode = (project.findProperty("versionCode") as String? ?: "4").toInt()
        versionName = project.findProperty("versionName") as String? ?: "3.1.0-quest"
    }

    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("KEYSTORE_FILE") ?: "../keystore.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.13.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
