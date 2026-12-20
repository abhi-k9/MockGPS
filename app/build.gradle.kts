plugins {
    alias(libs.plugins.android.application)
}

android {
    // R and BuildConfig live in the source namespace. Android installs the app under applicationId below.
    namespace = "dev.burixon.mockgps"
    val platform = providers.gradleProperty("mockgps.platform").get()
    compileSdk {
        version = release(platform.substringBefore('.').toInt()) {
            minorApiLevel = platform.substringAfter('.').toInt()
        }
    }
    buildToolsVersion = providers.gradleProperty("mockgps.buildTools").get()
    ndkVersion = providers.gradleProperty("mockgps.ndk").get()
    externalNativeBuild {
        ndkBuild { path = file("src/main/jni/Android.mk") }
    }

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "dev.abhik.mockgps"
        minSdk = 29
        targetSdk = 37
        versionCode = 24
        versionName = "0.8.12"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        debug {
            // The device checks only install on one CPU architecture. Ordinary builds
            // still package every ABI, and release builds ignore this property.
            providers.gradleProperty("mockgps.emulatorAbi").orNull?.let { abi ->
                require(abi in setOf("x86", "x86_64", "armeabi-v7a", "arm64-v8a")) {
                    "Unsupported emulator ABI: $abi"
                }
                ndk.abiFilters.add(abi)
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.drawerlayout)
    implementation(libs.material)

    implementation(libs.maplibre)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
