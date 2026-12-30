import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

fun env(name: String): String? = providers.environmentVariable(name).orNull?.takeIf(String::isNotEmpty)

fun quoted(text: String): String = "\"$text\""

val repository = "igor-ganov/secret-manager"

android {
    namespace = "com.undeadliner.secret"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.undeadliner.secret"
        minSdk = 31
        targetSdk = 36
        versionCode = 8
        versionName = "0.6.0"
        buildConfigField("String", "SITE", quoted("https://secret.undeadliner.com"))
        buildConfigField("String", "ISSUER", quoted("https://auth.undeadliner.com"))
        /* The provider's client for programs, not for this application. */
        buildConfigField("String", "AGENT_CLIENT_ID", quoted("agent"))
        /* The page that adds a computer to the owner's terminal (AP-9): a variable of the release, without it no real one. */
        buildConfigField("String", "TERMINAL", quoted(env("TERMINAL_PAGE") ?: "https://terminal.example.test/connect"))
        buildConfigField("String", "REPOSITORY", quoted(repository))
        buildConfigField("String", "RELEASES", quoted("https://api.github.com/repos/$repository/releases?per_page=30"))
    }

    androidResources {
        localeFilters += listOf("en", "ru")
    }

    val releaseStore = env("ANDROID_KEYSTORE_BASE64")
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                val file = layout.buildDirectory.file("release.keystore").get().asFile
                file.parentFile.mkdirs()
                file.writeBytes(Base64.getMimeDecoder().decode(releaseStore))
                storeFile = file
                storePassword = env("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = env("ANDROID_KEY_ALIAS")
                keyPassword = env("ANDROID_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
        /* The release build talking to scripts/android/dev-vault.ts. */
        create("local") {
            initWith(getByName("release"))
            applicationIdSuffix = ".local"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "SITE", quoted("http://127.0.0.1:8799"))
            buildConfigField("String", "ISSUER", quoted("http://127.0.0.1:8798"))
            buildConfigField("String", "TERMINAL", quoted("http://localhost:8788/terminal/connect"))
            buildConfigField("String", "RELEASES", quoted("http://127.0.0.1:8799/dev/releases"))
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        warningsAsErrors = true
        /* New versions come by plan, not by breaking an unrelated build. */
        disable += listOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "OldTargetApi")
        /* Dates are written 2027-06-30. */
        disable += "TypographyDashes"
    }

    testOptions.unitTests.all {
        it.maxHeapSize = "512m"
        it.systemProperty("sealed.by.kotlin", layout.buildDirectory.file("sealed-by-kotlin.json").get().asFile.path)
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors = true
        optIn.addAll("androidx.compose.material3.ExperimentalMaterial3Api", "androidx.compose.foundation.layout.ExperimentalLayoutApi")
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.browser)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.runtime)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.unifiedpush.connector)
    implementation(libs.unifiedpush.fcm)
    implementation(libs.zxing)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
