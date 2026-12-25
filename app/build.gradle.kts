plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val propVersionCode = (project.findProperty("VERSION_CODE") as String?)?.toIntOrNull() ?: 5
val propVersionName = (project.findProperty("VERSION_NAME") as String?)?.takeIf { it.isNotBlank() } ?: "1.4.0"

val ciKeystorePath = System.getenv("BAROKEY_KEYSTORE_PATH")
val localDebugKeystore = file("${System.getProperty("user.home")}/.android/debug.keystore")
val resolvedKeystoreFile = when {
    !ciKeystorePath.isNullOrBlank() && file(ciKeystorePath).exists() -> file(ciKeystorePath)
    localDebugKeystore.exists() -> localDebugKeystore
    else -> null
}

android {
    namespace = "com.barokey.keyboard"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.barokey.keyboard"
        minSdk = 26
        targetSdk = 35
        versionCode = propVersionCode
        versionName = propVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("barokey") {
            if (resolvedKeystoreFile != null) {
                storeFile = resolvedKeystoreFile
                storePassword = System.getenv("BAROKEY_STORE_PASSWORD") ?: "android"
                keyAlias = System.getenv("BAROKEY_KEY_ALIAS") ?: "androiddebugkey"
                keyPassword = System.getenv("BAROKEY_KEY_PASSWORD") ?: "android"
            }
        }
    }

    buildTypes {
        debug {
            if (resolvedKeystoreFile != null) {
                signingConfig = signingConfigs.getByName("barokey")
            }
        }
        release {
            isMinifyEnabled = false
            if (resolvedKeystoreFile != null) {
                signingConfig = signingConfigs.getByName("barokey")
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
