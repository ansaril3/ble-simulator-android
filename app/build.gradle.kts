plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.compose")
}

fun loadDotEnv(file: java.io.File): Map<String, String> {
  if (!file.exists()) return emptyMap()
  return file.readLines()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains("=") }
    .associate { line ->
      val idx = line.indexOf('=')
      line.substring(0, idx).trim() to line.substring(idx + 1).trim().trim('"')
    }
}

fun envOrDotEnv(key: String): String {
  val fromEnv = System.getenv(key)?.trim().orEmpty()
  if (fromEnv.isNotEmpty()) return fromEnv
  return loadDotEnv(rootProject.file(".env"))[key].orEmpty()
}

fun String.asBuildConfigLiteral(): String =
  "\"${replace("\\", "\\\\").replace("\"", "\\\"")}\""

android {
  namespace = "com.vv.air.blesimulator"
  compileSdk = 35

  defaultConfig {
    applicationId = "com.vv.air.blesimulator"
    minSdk = 26
    targetSdk = 35
    versionCode = 1
    versionName = "0.1.0"
    buildConfigField("String", "MQTT_USERNAME", envOrDotEnv("MQTT_USERNAME").asBuildConfigLiteral())
    buildConfigField("String", "MQTT_PASSWORD", envOrDotEnv("MQTT_PASSWORD").asBuildConfigLiteral())
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
      )
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  kotlinOptions {
    jvmTarget = "17"
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  packaging {
    resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
  }
}

dependencies {
  val composeBom = platform("androidx.compose:compose-bom:2024.10.00")
  implementation(composeBom)

  implementation("androidx.core:core-ktx:1.15.0")
  implementation("androidx.activity:activity-compose:1.9.3")
  implementation("androidx.compose.ui:ui")
  implementation("androidx.compose.ui:ui-tooling-preview")
  implementation("androidx.compose.material3:material3:1.3.1")
  implementation("androidx.compose.material:material-icons-extended")

  implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
  implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
  implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")

  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
  implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")

  debugImplementation("androidx.compose.ui:ui-tooling")
  debugImplementation("androidx.compose.ui:ui-test-manifest")
}

