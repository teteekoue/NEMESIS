plugins {
  id("com.android.library")
}

android {
  namespace = "com.nemap.android"
  compileSdk = 36

  defaultConfig {
    minSdk = 26
  }

  buildFeatures {
    buildConfig = true
  }

  sourceSets {
    getByName("main") {
      java.directories.add("../nemapi/app/src/main/java")
      kotlin.directories.add("../nemapi/app/src/main/java")
      res.directories.add("../nemapi/app/src/main/res")
      assets.directories.add("../nemapi/app/src/main/assets")
      manifest.srcFile("src/main/AndroidManifest.xml")
    }
    getByName("test") {
      java.directories.add("../nemapi/app/src/test/java")
      kotlin.directories.add("../nemapi/app/src/test/java")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

dependencies {
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
  implementation("androidx.webkit:webkit:1.11.0")
  implementation("androidx.core:core-ktx:1.13.1")
  testImplementation("junit:junit:4.13.2")
}
