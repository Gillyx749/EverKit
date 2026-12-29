// Screens from the owner's GillCentre and Burner apps, in Java as they were written. EverKit opens them through Features. The copy is changed here, not brought in again.
// The AI engine is llama.cpp, built by engine/build.sh.
plugins { id("com.android.library") }
android {
    namespace = "com.gillcentre"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig { minSdk = 29 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    lint { disable += setOf("SetTextI18n", "HardcodedText") }
}
dependencies { testImplementation(libs.junit) }
