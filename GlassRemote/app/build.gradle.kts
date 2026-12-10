plugins {
    alias(libs.plugins.android.application)
}

// The Fire TV setup screen installs Glass Dock from this bundled APK. Build Glass Dock first
// (../GlassDock: gradlew assembleRelease); this copies its output into the app's assets.
val bundleGlassDockApk by tasks.registering(Copy::class) {
    from(rootProject.file("../GlassDock/app/build/outputs/apk/release/app-release.apk"))
    into(layout.projectDirectory.dir("src/main/assets"))
    rename { "glassdock.apk" }
}

android {
    namespace = "com.glassdock.remote"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.glassdock.remote"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"
    }

    buildTypes {
        release {
            // Kept unminified: dadb (the ADB client) is small and this avoids R8 keep-rule surprises.
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    packaging {
        resources {
            excludes += setOf("META-INF/*.kotlin_module", "META-INF/versions/**")
        }
    }
}

tasks.named("preBuild") { dependsOn(bundleGlassDockApk) }

dependencies {
    implementation(libs.dadb)
    testImplementation(libs.junit)
}
