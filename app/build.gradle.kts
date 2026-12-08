plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Every build on GitHub gets a higher version number automatically,
// so phones see it as a new update.
val buildNumber = (System.getenv("IBRA_BUILD_NUMBER") ?: "1").toInt()

android {
    namespace = "com.ibraprogram.ibraandroid"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ibraprogram.ibraandroid"
        minSdk = 21
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        vectorDrawables.useSupportLibrary = true
        buildConfigField("String", "CATALOG_URL",
            "\"https://raw.githubusercontent.com/ibrata2/ibra-android/catalog/catalog.json\"")
        buildConfigField("String", "SITE_URL", "\"https://ibraprogram.netlify.app/\"")
        buildConfigField("String", "SOURCE_OWNER", "\"ibrata2\"")
        buildConfigField("String", "CONTROL_URL", "\"https://ibraprogram.netlify.app/api/android-store\"")
    }

    // One fixed key for every release, so updates always install over the old version.
    signingConfigs {
        create("ibra") {
            storeFile = rootProject.file("signing/ibra-android.jks")
            storePassword = "ibraprogram2026"
            keyAlias = "ibraprogram"
            keyPassword = "ibraprogram2026"
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("ibra")
        }
        debug {
            signingConfig = signingConfigs.getByName("ibra")
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil:2.7.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
