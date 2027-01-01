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
        externalNativeBuild { cmake { arguments += "-DANDROID_ARM_NEON=TRUE" } }
    }
    ndkVersion = "27.1.12297006"
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" }
    }
    buildTypes {
        release {
            // R8 : retire le code et les ressources inutilisés (aucune fonction perdue ; règles dans proguard-rules.pro).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signature de test en attendant votre clé de publication.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    // Un APK par architecture (chacun complet pour son téléphone), plus un APK universel.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }
    packaging {
        // Fichiers de données d'algorithmes post-quantiques de BouncyCastle, jamais utilisés par Ma Cam.
        resources.excludes += listOf("org/bouncycastle/pqc/**", "META-INF/versions/9/OSGI-INF/**",
            // Bibliothèques JNA pour Windows, macOS et AIX (inutilisables sur Android), apportées par C2PA.
            "com/sun/jna/aix-*/**", "com/sun/jna/darwin-*/**", "com/sun/jna/win32-*/**")
        // x86 32 bits : jamais livré par Ma Cam (apporté seulement par une dépendance).
        jniLibs.excludes += "lib/x86/**"
        // Bibliothèques natives compressées dans l'APK : fichier bien plus léger à télécharger et à partager.
        jniLibs.useLegacyPackaging = true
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
