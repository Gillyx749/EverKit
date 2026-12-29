plugins { id("com.android.library"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }

android { buildFeatures { compose = true } }

dependencies {
    listOf("core", "pdf", "media", "kit", "ocr", "dl").forEach { api(project(":forge-$it")) }
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    listOf("camera-camera2", "camera-lifecycle", "camera-view").forEach { implementation("androidx.camera:$it:1.5.3") }
}
