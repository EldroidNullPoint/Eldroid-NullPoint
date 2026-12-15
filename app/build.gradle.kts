plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.jetbrainsKotlinAndroid)
    alias(libs.plugins.googleServices)
}

android {
    namespace = "com.example.eldroid_nullpoint"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.eldroid_nullpoint"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("smartdock") {
            storeFile = file("../smartdock-signing.jks")
            storePassword = "smartdock123"
            keyAlias = "smartdock"
            keyPassword = "smartdock123"
        }
    }

    buildTypes {
        debug {
            // Dedicated SmartDock signing key (unique SHA-1 for the new Firebase project)
            signingConfig = signingConfigs.getByName("smartdock")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("smartdock")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    buildFeatures {
        viewBinding = true
    }
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)

    // Firebase
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth.ktx)
    implementation(libs.firebase.firestore.ktx)

    // Google Sign-In
    implementation(libs.play.services.auth)

    // Background due-date checks for FR-06 reminders
    implementation(libs.androidx.work.runtime.ktx)

    // Image loading — decodes Base64 data-URLs from the admin dashboard
    implementation(libs.glide)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
