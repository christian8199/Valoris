import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.io.File

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.valoris.kxpzqv"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      val keystoreFile = file(keystorePath)
      if (keystoreFile.exists()) {
        storeFile = keystoreFile
        storePassword = System.getenv("STORE_PASSWORD")
        keyAlias = "upload"
        keyPassword = System.getenv("KEY_PASSWORD")
      } else {
        val defaultDebugKeystore = file("${System.getProperty("user.home")}/.android/debug.keystore")
        val projectDebugKeystore = file("${rootDir}/debug.keystore")
        if (!projectDebugKeystore.exists() && defaultDebugKeystore.exists()) {
          try {
            defaultDebugKeystore.copyTo(projectDebugKeystore, overwrite = false)
          } catch (e: Exception) {
            // ignore
          }
        }
        if (!projectDebugKeystore.exists()) {
          try {
            projectDebugKeystore.parentFile?.mkdirs()
            val javaHome = System.getProperty("java.home")
            val keytool = File(javaHome, "bin/keytool").takeIf { it.exists() }
              ?: File(javaHome, "../bin/keytool").takeIf { it.exists() }
              ?: File("keytool")
            ProcessBuilder(
              keytool.absolutePath, "-genkey", "-v",
              "-keystore", projectDebugKeystore.absolutePath,
              "-storepass", "android",
              "-alias", "androiddebugkey",
              "-keypass", "android",
              "-keyalg", "RSA",
              "-keysize", "2048",
              "-validity", "10000",
              "-dname", "CN=Android Debug,O=Android,C=US"
            ).redirectErrorStream(true).start().waitFor()
          } catch (e: Exception) {
            // ignore
          }
        }
        storeFile = projectDebugKeystore
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
      }
    }
    create("debugConfig") {
      val defaultDebugKeystore = file("${System.getProperty("user.home")}/.android/debug.keystore")
      val projectDebugKeystore = file("${rootDir}/debug.keystore")
      if (!projectDebugKeystore.exists() && defaultDebugKeystore.exists()) {
        try {
          defaultDebugKeystore.copyTo(projectDebugKeystore, overwrite = false)
        } catch (e: Exception) {
          // ignore
        }
      }
      if (!projectDebugKeystore.exists()) {
        try {
          projectDebugKeystore.parentFile?.mkdirs()
          val javaHome = System.getProperty("java.home")
          val keytool = File(javaHome, "bin/keytool").takeIf { it.exists() }
            ?: File(javaHome, "../bin/keytool").takeIf { it.exists() }
            ?: File("keytool")
          ProcessBuilder(
            keytool.absolutePath, "-genkey", "-v",
            "-keystore", projectDebugKeystore.absolutePath,
            "-storepass", "android",
            "-alias", "androiddebugkey",
            "-keypass", "android",
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "10000",
            "-dname", "CN=Android Debug,O=Android,C=US"
          ).redirectErrorStream(true).start().waitFor()
        } catch (e: Exception) {
          // ignore
        }
      }
      if (projectDebugKeystore.exists()) {
        storeFile = projectDebugKeystore
      } else {
        try {
          val agpDebug = signingConfigs.getByName("debug")
          storeFile = agpDebug.storeFile
          storePassword = agpDebug.storePassword
          keyAlias = agpDebug.keyAlias
          keyPassword = agpDebug.keyPassword
          return@create
        } catch (e: Exception) {
          storeFile = projectDebugKeystore
        }
      }
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.biometric)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.fragment.ktx)
  // implementation(libs.androidx.glance.appwidget)
  // implementation(libs.androidx.glance.material3)
  // implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.converter.moshi)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
