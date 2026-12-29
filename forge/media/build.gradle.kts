plugins { id("com.android.library"); id("org.jetbrains.kotlin.android") }

dependencies {
    api(project(":forge-core"))
    api("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}

// Extra libraries for FFmpeg; made by native.py.
android { sourceSets["main"].jniLibs.srcDir("native") }
