plugins {
    alias(libs.plugins.android.application)
}

fun computeVersionCode(versionName: String): Int {
    val clean = versionName.trim().removePrefix("v").removePrefix("V")
    val parts = clean.split(".").map { segment ->
        segment.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
    }
    val major = parts.getOrElse(0) { 1 }
    val minor = parts.getOrElse(1) { 0 }
    val patch = parts.getOrElse(2) { 0 }
    return (major * 10_000 + minor * 100 + patch).coerceAtLeast(1)
}

val resolvedVersionName: String = providers.gradleProperty("versionName")
    .orElse(providers.environmentVariable("VERSION_NAME"))
    .map { it.trim().removePrefix("v").removePrefix("V") }
    .filter { it.isNotEmpty() }
    .orElse("1.2.0")
    .get()

val resolvedVersionCode: Int = providers.gradleProperty("versionCode")
    .orElse(providers.environmentVariable("VERSION_CODE"))
    .map { it.trim().toIntOrNull() }
    .orNull ?: computeVersionCode(resolvedVersionName)

// GitHub "owner/repo" whose Releases the in-app updater follows. Empty turns the updater off.
// This customised build defaults to off: official releases are signed with a different key and
// would replace the custom features. Pass -PupdateRepo=you/your-fork to follow your own releases.
val updateRepo: String = providers.gradleProperty("updateRepo")
    .orElse(providers.environmentVariable("UPDATE_REPO"))
    .orElse("")
    .get()
    .trim()

val keystoreFilePath: String? = providers.gradleProperty("keystoreFile")
    .orElse(providers.environmentVariable("KEYSTORE_FILE"))
    .orNull
    ?.takeIf { it.isNotBlank() }

val keystorePasswordValue: String? = providers.gradleProperty("keystorePassword")
    .orElse(providers.environmentVariable("KEYSTORE_PASSWORD"))
    .orNull
    ?.takeIf { it.isNotBlank() }

val keyAliasValue: String? = providers.gradleProperty("keyAlias")
    .orElse(providers.environmentVariable("KEY_ALIAS"))
    .orNull
    ?.takeIf { it.isNotBlank() }

val keyPasswordValue: String? = providers.gradleProperty("keyPassword")
    .orElse(providers.environmentVariable("KEY_PASSWORD"))
    .orNull
    ?.takeIf { it.isNotBlank() }

val resolvedKeystoreFile = keystoreFilePath?.let { path ->
    listOf(file(path), rootProject.file(path)).firstOrNull { it.exists() }
}

val isReleaseTaskRequested = gradle.startParameter.taskNames.any {
    it.contains("release", ignoreCase = true)
}

if (keystoreFilePath != null && isReleaseTaskRequested) {
    require(resolvedKeystoreFile != null) {
        "KEYSTORE_FILE '$keystoreFilePath' was set, but the file does not exist."
    }
    require(!keystorePasswordValue.isNullOrBlank() && !keyAliasValue.isNullOrBlank() && !keyPasswordValue.isNullOrBlank()) {
        "KEYSTORE_FILE was set, but KEYSTORE_PASSWORD, KEY_ALIAS, or KEY_PASSWORD is missing. Refusing to fall back to debug signing."
    }
}

val hasReleaseSigning = resolvedKeystoreFile != null &&
    keystorePasswordValue != null &&
    keyAliasValue != null &&
    keyPasswordValue != null

android {
    namespace = "com.glassdock.launcher"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.glassdock.launcher"
        minSdk = 25
        targetSdk = 37
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        buildConfigField("String", "GITHUB_REPO", "\"$updateRepo\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = resolvedKeystoreFile
                storePassword = keystorePasswordValue
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "src/main/keepRules/rules.keep"
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.activity)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
