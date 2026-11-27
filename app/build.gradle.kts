plugins { id("com.android.application") }
android {
    namespace = "local.refreshtrace"
    compileSdk = 34
    defaultConfig {
        applicationId = "local.refreshtrace"
        minSdk = 27
        targetSdk = 34
        versionCode = 1
        versionName = "0.1-diagnostic"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies { compileOnly("de.robv.android.xposed:api:82") }
