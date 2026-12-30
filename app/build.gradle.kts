plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kyriedevles.turtleboxgx"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kyriedevles.turtleboxgx"
        minSdk = 24
        targetSdk = 34
        versionCode = 2
        versionName = "0.2.0"
        // The commit this build comes from (CI sets GITHUB_SHA; empty for local builds), for the in-app update check.
        buildConfigField("String", "GIT_SHA", "\"${System.getenv("GITHUB_SHA") ?: ""}\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // One fixed key, so every build installs over the previous one.
    // It is committed to this public repo on purpose: this is a sideloaded hobby app, not a store release.
    signingConfigs {
        create("gx") {
            storeFile = file("gx-debug.p12")
            storePassword = "android"
            keyAlias = "gx"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("gx")
        }
        release {
            signingConfig = signingConfigs.getByName("gx")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // The bundled layout zip is already compressed; storing it as is keeps the APK build fast and the copy simple.
    androidResources {
        noCompress += listOf("zip")
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // The render check draws real cards with Robolectric; it only runs in its own CI job (RENDER_LAYOUT).
                if (System.getenv("RENDER_LAYOUT") == null) test.exclude("**/RenderCheckTest*")
                test.maxHeapSize = "3g"
            }
        }
    }
}

dependencies {
    implementation(project(":core"))
    // Cut out subject: a small library; Google Play services downloads the model.
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
