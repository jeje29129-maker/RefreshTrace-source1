plugins { id("com.android.application") }
android {
    namespace = "local.refreshtrace"
    compileSdk = 34
    defaultConfig {
        applicationId = "local.refreshtrace"
        minSdk = 27
        targetSdk = 34
        versionCode = 4
        versionName = "0.4-pseudo165-experiment"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies { compileOnly("de.robv.android.xposed:api:82") }
