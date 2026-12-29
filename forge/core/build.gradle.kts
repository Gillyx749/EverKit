plugins { id("com.android.library"); id("org.jetbrains.kotlin.android"); id("com.google.devtools.ksp") }

dependencies {
    api("androidx.core:core-ktx:1.17.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    api("androidx.room:room-runtime:2.8.0")
    api("androidx.room:room-ktx:2.8.0")
    ksp("androidx.room:room-compiler:2.8.0")
}
