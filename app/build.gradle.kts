import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.chaquo.python)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

val configuredNemesisAbis = project.findProperty("nemesisAbis")?.toString()
val supportedNemesisAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
val nemesisAbiFilters = if (!configuredNemesisAbis.isNullOrBlank()) {
  configuredNemesisAbis.split(",").map { it.trim() }.filter { it.isNotEmpty() }
} else {
  supportedNemesisAbis
}
if (nemesisAbiFilters.isEmpty() || !nemesisAbiFilters.all { supportedNemesisAbis.contains(it) }) {
  throw GradleException("nemesisAbis must be a comma-separated subset of: ${supportedNemesisAbis.joinToString(",")}")
}

android {
  namespace = "com.nemesis.apk"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.nemesis.apk"
    minSdk = 26
    targetSdk = 28
    ndk {
      abiFilters += nemesisAbiFilters
    }
    versionCode = 30
    versionName = "1.0.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  testBuildType = project.findProperty("nemesisTestBuildType")?.toString() ?: "debug"

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      // Default stays "upload" (existing keystores); CI may override with KEY_ALIAS.
      keyAlias = System.getenv("KEY_ALIAS") ?: "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
      // CI bundle (openssl) is PKCS12; keytool keystores stay JKS (default).
      System.getenv("KEYSTORE_TYPE")?.let { storeType = it }
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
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
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    buildConfig = true
  }

  lint {
    disable += "ExpiredTargetSdkVersion"
  }

  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
    resources {
      excludes += listOf("META-INF/versions/**", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    }
  }

  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

chaquopy {
  defaultConfig {
    version = "3.11"
    pip {
      install("requests==2.32.4")
      install(rootProject.file("third_party/python/pypdf-7.2.0-py3-none-any.whl").absolutePath)
    }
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
  androidTestImplementation("androidx.test:runner:1.6.2")
  androidTestImplementation("androidx.test.ext:junit:1.2.1")
  implementation(project(":nemapi-embedded"))
  implementation("com.github.mwiede:jsch:0.2.20")
  implementation("org.bouncycastle:bcprov-jdk18on:1.80")
  implementation("io.noties.markwon:core:4.6.2")
  implementation("io.noties.markwon:ext-tables:4.6.2")
  implementation("com.google.android.gms:play-services-auth:21.3.0")
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.firestore)
  implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  implementation(libs.kotlinx.coroutines.android)
  testImplementation(libs.junit)
  testImplementation(libs.androidx.core)
  testImplementation(libs.robolectric)
}
