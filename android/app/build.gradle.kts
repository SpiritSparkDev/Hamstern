plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "app.hamstern"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.hamstern"
        minSdk = 26
        targetSdk = 36
        versionCode = 16
        versionName = "0.12.0"
    }

    signingConfigs {
        // Gemeinsamer Test-Schlüssel, damit sich Test-APKs aus der CI und von jedem Rechner
        // übereinander installieren lassen. Für echte Releases kommt ein eigener, geheimer Schlüssel.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // Klein genug zum Verschicken. Für einen Emulator: ./gradlew assembleDebug -Pabi=x86_64
            ndk { abiFilters += providers.gradleProperty("abi").getOrElse("arm64-v8a") }
            // Lässt nur Ungenutztes aus großen Bibliotheken weg, siehe debug-rules.pro.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "debug-rules.pro")
        }
        release {
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // Native Bibliotheken komprimiert ablegen, das halbiert ihre Größe beim Herunterladen.
        jniLibs.useLegacyPackaging = true
        // Tabellen für Post-Quanten-Verfahren, kommen über PdfBox mit und werden nie gebraucht.
        resources.excludes += "org/bouncycastle/pqc/**"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("roborazzi.test.record", "true")
                it.maxHeapSize = "3g"
                it.maxParallelForks = 2
                // Gegen einen echten Server zählt nur ein echter Lauf. Aus dem Build-Cache käme das Ergebnis eines anderen
                // Serverstands, und hamstern-export.json würde fehlen.
                if (providers.environmentVariable("HAMSTERN_TEST_SERVER").isPresent) it.outputs.upToDateWhen { false }
            }
        }
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.zxing.cpp)
    implementation(libs.qrcodegen)
    implementation(libs.pdfbox)
    implementation(libs.tesseract)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    debugImplementation(libs.compose.test.manifest)
}
