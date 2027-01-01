plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.macam"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.macam"
        minSdk = 29
        targetSdk = 36
        versionCode = 21
        versionName = "0.21"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        externalNativeBuild { cmake { arguments += "-DANDROID_ARM_NEON=TRUE" } }
    }
    ndkVersion = "27.1.12297006"
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

android {
    buildFeatures { buildConfig = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "512m"   // environ le tas largeHeap d'un téléphone : le rendu 12 MP doit y tenir
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/")
        }
    }
}

dependencies {
    // Sélection des personnes (modèle embarqué dans l'APK, fonctionne hors ligne).
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    implementation("com.android.billingclient:billing:7.1.1")
    implementation("com.github.contentauth:c2pa-android:0.0.17")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.81")
    implementation("org.bouncycastle:bcprov-jdk18on:1.81")
    implementation("androidx.annotation:annotation:1.9.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
