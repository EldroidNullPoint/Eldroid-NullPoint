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

    // smartdock-signing.jks is intentionally NOT committed (keystores are secrets
    // and are git-ignored). When the file is present (the SmartDock maintainer
    // machine, or a teammate who received it privately) builds are signed with
    // it so the registered SHA-1 matches Firebase. On a fresh clone without the
    // file we fall back to the standard Android debug keystore so the project
    // still builds; Google Sign-In then requires adding that machine's debug
    // SHA-1 to Firebase.
    val smartdockKeystore = rootProject.file("smartdock-signing.jks")
    signingConfigs {
        if (smartdockKeystore.exists()) {
            create("smartdock") {
                storeFile = smartdockKeystore
                storePassword = "smartdock123"
                keyAlias = "smartdock"
                keyPassword = "smartdock123"
            }
        }
    }

    buildTypes {
        debug {
            if (smartdockKeystore.exists()) {
                signingConfig = signingConfigs.getByName("smartdock")
            }
        }
        release {
            isMinifyEnabled = false
            if (smartdockKeystore.exists()) {
                signingConfig = signingConfigs.getByName("smartdock")
            }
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
