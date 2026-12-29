import com.android.build.gradle.LibraryExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// The FileForge modules leave these to the project they are in.
subprojects {
    if (name.startsWith("forge-")) {
        plugins.withId("com.android.library") {
            extensions.configure<LibraryExtension> {
                namespace = "com.fileforge.${project.name.removePrefix("forge-")}"
                compileSdk = 36
                buildToolsVersion = "36.0.0"
                defaultConfig { minSdk = 29 }
                compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
            }
        }
        plugins.withId("org.jetbrains.kotlin.android") {
            extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension> { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
            dependencies { add("testImplementation", "junit:junit:4.13.2") }
        }
    }
}
