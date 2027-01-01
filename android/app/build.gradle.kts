plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Apply Google Services plugin automatically when google-services.json is placed in app/
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.alssaedy.teledrive"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.alssaedy.teledrive"
        minSdk = 26
        targetSdk = 35
        versionCode = 57
        versionName = "2.0.2"

        // Can also be updated live from inside the app Settings -> Server URL
        buildConfigField("String", "API_BASE_URL", "\"https://tel-drive-botapp.vercel.app\"")
        // Wired from your existing Firebase / Google Cloud OAuth project
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"660284763942-pr71lc0rrmv0o7hakbrclr7dk0uoc7en.apps.googleusercontent.com\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"gen-lang-client-0262467357\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"1:660284763942:web:50ce6786b5fb4c41595be7\"")
        buildConfigField("String", "FIREBASE_API_KEY", "\"AIzaSyBw9mdRnIhEyzNBz3GXuCeu2wxqx628Les\"")
        buildConfigField("String", "FIREBASE_SENDER_ID", "\"660284763942\"")
        buildConfigField("String", "FIREBASE_STORAGE_BUCKET", "\"gen-lang-client-0262467357.firebasestorage.app\"")
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("NAQEL_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank() && file(ksPath).exists()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("NAQEL_KEYSTORE_PASS")
                keyAlias = System.getenv("NAQEL_KEY_ALIAS") ?: "naqel"
                keyPassword = System.getenv("NAQEL_KEY_PASS") ?: System.getenv("NAQEL_KEYSTORE_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val relKsPath = System.getenv("NAQEL_KEYSTORE_PATH")
            signingConfig = if (!relKsPath.isNullOrBlank() && file(relKsPath).exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-Xskip-metadata-version-check")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/*.kotlin_module",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1"
            )
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.2")

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // Full-power offline PDF engine (lossless JPEG pass-through, merge, split, rotate, text extraction)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Smart camera document scanner (auto-crop, perspective fix, multi-page JPEG)
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    // Jetpack Compose + Material 3 + Rounded Icons
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Background local phone downloads
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    // Networking & JSON
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")

    // On-device YouTube descrambling & real stream extraction (residential IP)
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.2")

    // Firebase (Spark Free Plan: Auth + Firestore + FCM)
    val firebaseBom = platform("com.google.firebase:firebase-bom:33.7.0")
    implementation(firebaseBom)
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-firestore-ktx")
    implementation("com.google.firebase:firebase-messaging-ktx")

    // Native Google Sign-In & Drive offline AuthorizationClient
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("com.google.android.gms:play-services-auth:21.3.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}

configurations.all {
    exclude(group = "com.google.firebase", module = "protolite-well-known-types")
}
