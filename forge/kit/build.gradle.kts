plugins { id("com.android.library"); id("org.jetbrains.kotlin.android") }

dependencies {
    api(project(":forge-core"))
    implementation("androidx.exifinterface:exifinterface:1.4.1")
}
