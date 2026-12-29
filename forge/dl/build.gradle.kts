plugins { id("com.android.library"); id("org.jetbrains.kotlin.android") }

dependencies {
    api(project(":forge-core"))
    api(project(":forge-media"))
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
}
