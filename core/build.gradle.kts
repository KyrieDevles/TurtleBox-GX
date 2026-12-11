// The shared engine: plain Kotlin used by the Android app (jvm) and the web app (js).
// Nothing here may use Android or Java-only APIs.
plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

kotlin {
    jvm {
        compilations.all { kotlinOptions.jvmTarget = "17" }
    }
    js(IR) {
        browser()
    }
    sourceSets {
        val commonMain by getting
    }
}
