// The sums of the owner's BudgetHQ app: plain Kotlin, tested without Android.
plugins { id("org.jetbrains.kotlin.jvm") }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    api("androidx.room:room-common-jvm:2.8.0") // annotations only
    testImplementation(libs.junit)
}
