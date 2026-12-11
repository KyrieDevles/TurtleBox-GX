// The web version: a browser app (Kotlin/JS) that uses the same engine as the Android app (:core).
plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

kotlin {
    js(IR) {
        moduleName = "turtlebox"
        browser {
            binaries.executable()
        }
        compilations.all {
            kotlinOptions {
                moduleKind = "plain"
            }
        }
    }
    sourceSets {
        val jsMain by getting {
            dependencies {
                implementation(project(":core"))
            }
        }
    }
}
