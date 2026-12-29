plugins { id("com.android.library"); id("org.jetbrains.kotlin.android") }

// Language data is already dense; storing it as is lets it be copied out quickly.
android { androidResources { noCompress += "traineddata" } }

dependencies {
    api(project(":forge-core"))
    api(project(":forge-pdf"))
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
}
