import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
}

android {
  namespace = "com.example"
  compileSdk = 35

  defaultConfig {
    applicationId = "com.aistudio.wifihub.vqwzpk"
    minSdk = 29
    targetSdk = 35
    versionCode = 1
    versionName = "1.0"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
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
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.okhttp)
  // implementation(libs.okhttp.sse)

  ksp(libs.androidx.room.compiler)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  debugImplementation(libs.androidx.compose.ui.tooling)
}

@DisableCachingByDefault(because = "Atomically publishes built APK to root DRANDI directory")
abstract class AtomicPublishApkTask : DefaultTask() {
  @get:InputDirectory
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val sourceDir: DirectoryProperty

  @get:OutputFile
  abstract val destinationApk: RegularFileProperty

  @TaskAction
  fun publish() {
    val srcDir = sourceDir.get().asFile
    val apk =
      srcDir
        .listFiles { file -> file.isFile && file.extension == "apk" }
        ?.sortedByDescending { it.lastModified() }
        ?.firstOrNull()
        ?: return
    val destFile = destinationApk.get().asFile
    destFile.parentFile?.mkdirs()
    val tempFile = destFile.resolveSibling("${destFile.name}.tmp")
    Files.copy(apk.toPath(), tempFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
    Files.move(
      tempFile.toPath(),
      destFile.toPath(),
      StandardCopyOption.REPLACE_EXISTING,
      StandardCopyOption.ATOMIC_MOVE,
    )
  }
}

// Automatically copy built Debug/Release APKs into rootProject/DRANDI with stable filenames
val drandiDir = rootProject.layout.projectDirectory.dir("DRANDI")

val copyDebugApkToDrandi by tasks.registering(AtomicPublishApkTask::class) {
  sourceDir.set(layout.buildDirectory.dir("outputs/apk/debug"))
  destinationApk.set(drandiDir.file("WiFiHub-debug.apk"))
}

val copyReleaseApkToDrandi by tasks.registering(AtomicPublishApkTask::class) {
  sourceDir.set(layout.buildDirectory.dir("outputs/apk/release"))
  destinationApk.set(drandiDir.file("WiFiHub-release.apk"))
}

tasks.configureEach {
  when (name) {
    "assembleDebug" -> finalizedBy(copyDebugApkToDrandi)
    "assembleRelease" -> finalizedBy(copyReleaseApkToDrandi)
  }
}
