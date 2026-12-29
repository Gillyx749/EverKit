plugins { id("com.android.library"); id("org.jetbrains.kotlin.android") }

dependencies {
    api(project(":forge-core"))
    api("com.tom-roush:pdfbox-android:2.0.27.0")
}
