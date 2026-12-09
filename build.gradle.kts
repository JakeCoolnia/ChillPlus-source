plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.roborazzi) apply false
}

// Keep the (large, fast-changing) build output out of the project folder, so file-sync
// tools (OneDrive, Dropbox…) don't churn through it: it goes to %LOCALAPPDATA%/ChillPlus/build.
System.getenv("LOCALAPPDATA")?.let { local ->
    val outRoot = File(local, "ChillPlus/build")
    allprojects {
        layout.buildDirectory.set(File(outRoot, project.name))
    }
}
