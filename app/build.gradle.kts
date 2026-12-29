plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// The test signing key lives outside the source tree. Every test build must use the
// same key, or Android refuses to install it over the previous one.
val testKey = System.getenv("EVERKIT_TEST_KEYSTORE")?.let(::File)?.takeIf { it.isFile }

android {
    namespace = "app.everkit"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "app.everkit"
        minSdk = 29 // Android 10, which the file engines need
        targetSdk = 36
        versionCode = 22
        versionName = "1.0.0-beta1"
        ndk { abiFilters += "arm64-v8a" } // every phone sold for years, and the engines are large
    }
    signingConfigs {
        if (testKey != null) create("everkitTest") {
            storeFile = testKey
            storePassword = "android"
            keyAlias = "everkit-test"
            keyPassword = "android"
        }
    }
    buildTypes {
        debug { if (testKey != null) signingConfig = signingConfigs.getByName("everkitTest") }
        release { isMinifyEnabled = false }
    }
    // The media programs run as separate processes, so Android has to unpack them. The .zip.so files are data.
    packaging {
        jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" }
        resources { excludes += setOf("META-INF/{AL2.0,LGPL2.1,DEPENDENCIES,LICENSE*,NOTICE*}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF") }
    }
    androidResources { noCompress += "traineddata" }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { unitTests.isIncludeAndroidResources = true }
    lint { abortOnError = true; disable += "UseAppTint" } // widgets are drawn by the home screen, which only knows android:tint
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(project(":forge-ui"))
    implementation(project(":budget"))
    implementation(project(":gillcentre"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.camera.camera2)
    implementation(libs.camera.view)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.test.core)
    testImplementation(libs.compose.ui.test)
    debugImplementation(libs.compose.ui.test.manifest)
}
