plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}
android {
  namespace = "com.melodia"
  compileSdk { version = release(36) { minorApiLevel = 1 } }
  defaultConfig {
    applicationId = "com.melodia.app"
    minSdk = 24
    targetSdk = 36
    versionCode = 28
    versionName = "1.8"
  }
  signingConfigs {
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }
  signingConfigs {
    // Release key comes from CI secrets only. Never commit it. It is permanent: do not rotate.
    val ks = System.getenv("RELEASE_KEYSTORE")
    if (ks != null) {
      create("release") {
        storeFile = file(ks)
        storePassword = System.getenv("RELEASE_STORE_PASSWORD")
        keyAlias = System.getenv("RELEASE_KEY_ALIAS")
        keyPassword = System.getenv("RELEASE_STORE_PASSWORD")
      }
    }
  }
  defaultConfig {
    buildConfigField("String", "ACOUSTID_KEY", "\"\"")
  }
  buildTypes {
    debug { signingConfig = signingConfigs.getByName("debugConfig") }
    release {
      signingConfigs.findByName("release")?.let { signingConfig = it }
      ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures { compose = true; buildConfig = true }
  lint { abortOnError = false }
}
dependencies {
  // Prebuilt Chromaprint + FFmpeg for Android (arm64 included). No NDK needed.
  implementation("com.github.QuickLyric:fpcalc-android:1.0.2b")
  implementation("io.coil-kt:coil-compose:2.7.0")
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.kotlinx.coroutines.android)
  testImplementation(libs.junit)
  testImplementation(libs.json)
}
