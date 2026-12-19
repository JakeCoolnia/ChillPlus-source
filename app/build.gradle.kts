import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

// Release signing key lives outside the project (never committed):
//   %USERPROFILE%\.chillplus\chillplus-release.jks + keystore.properties
// Back both up — without them, updates can't be installed over the app.
val keystoreProps = File(System.getProperty("user.home"), ".chillplus/keystore.properties")
    .takeIf { it.isFile }
    ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

// -PupdaterTest builds a deliberately "older" copy (one version code lower, name "…-test")
// that also looks at GitHub pre-releases, to test the in-app updater end to end before
// a release is made public. Never published.
val updaterTest = providers.gradleProperty("updaterTest").isPresent
val releaseVersionCode = 8
val releaseVersionName = "0.3.4"

android {
    namespace = "com.chillplus.app"
    // Current AndroidX releases need API 37.2 to compile against; minSdk is what limits devices.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.chillplus.app"
        minSdk = 26
        targetSdk = 37
        versionCode = if (updaterTest) releaseVersionCode - 1 else releaseVersionCode
        versionName = if (updaterTest) "0.0.1-test" else releaseVersionName

        buildConfigField("String", "UPDATE_REPO", "\"JakeCoolnia/ChillPlus\"")
        buildConfigField("boolean", "UPDATE_INCLUDE_PRERELEASE", updaterTest.toString())
    }

    signingConfigs {
        if (keystoreProps != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Unsigned if the key isn't on this machine.
            signingConfig = signingConfigs.findByName("release")
            buildConfigField("boolean", "UPDATES_ENABLED", "true")
        }
        debug {
            // Test builds install next to the real app ("Chill+ dev") instead of clashing with it.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
            // A dev build is a different app, so release APKs can't update it.
            buildConfigField("boolean", "UPDATES_ENABLED", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.nordic.ble)
    implementation(libs.nordic.ble.ktx)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.accessibility.check)
    testImplementation(libs.roborazzi.junit.rule)
}
