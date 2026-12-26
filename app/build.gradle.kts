plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.compose")
}
android {
  namespace = "id.web.azx.nsfile"
  compileSdk = 35
  defaultConfig {
    applicationId = "id.web.azx.nsfile"
    minSdk = 26
    targetSdk = 35
    versionCode = 12
    versionName = "2.8"
  }
  buildFeatures { compose = true }
  signingConfigs {
    create("release") {
      // Kredisi dari variabel lingkungan (CI) atau local.properties; tanpa itu pakai kunci debug.
      val ks = System.getenv("NSFILE_STORE") ?: "keystore.jks"
      val pass = System.getenv("NSFILE_PASS") ?: ""
      if (pass.isNotEmpty() && File(ks).exists()) {
        storeFile = File(ks)
        storePassword = pass
        keyAlias = System.getenv("NSFILE_ALIAS") ?: "nsfile"
        keyPassword = pass
      } else {
        storeFile = signingConfigs.getByName("debug").storeFile
        storePassword = signingConfigs.getByName("debug").storePassword
        keyAlias = signingConfigs.getByName("debug").keyAlias
        keyPassword = signingConfigs.getByName("debug").keyPassword
      }
    }
  }
  buildTypes {
    release {
      // Build release jauh lebih mulus daripada debug untuk Compose.
      isMinifyEnabled = true
      isShrinkResources = true
      signingConfig = signingConfigs.getByName("release")
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  splits {
    abi {
      isEnable = true
      reset()
      include("arm64-v8a", "armeabi-v7a", "x86_64")
      isUniversalApk = true
    }
  }
  lint {
    checkReleaseBuilds = false
    // `gradle lintDebug` hanya memeriksa pemanggilan API yang tidak ada di Android lama.
    checkOnly += "NewApi"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  kotlinOptions { jvmTarget = "17" }
  packaging {
    // Helper libnsd.so harus diekstrak ke disk supaya bisa dijalankan oleh shell ADB / root.
    jniLibs { useLegacyPackaging = true }
    resources { excludes += "META-INF/versions/**" }
  }
}
dependencies {
  implementation(platform("androidx.compose:compose-bom:2024.12.01"))
  implementation("androidx.compose.material3:material3")
  implementation("androidx.activity:activity-compose:1.9.3")
  implementation("androidx.core:core-ktx:1.15.0")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
  implementation("dev.chrisbanes.haze:haze:1.3.1")
  implementation("org.tukaani:xz:1.10")
  // Pratinjau Markdown (CommonMark + tabel, coret, daftar tugas).
  implementation("org.commonmark:commonmark:0.24.0")
  implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
  implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.24.0")
  implementation("org.commonmark:commonmark-ext-task-list-items:0.24.0")
  // Klien ADB (pairing + TLS). Versi BouncyCastle disamakan dengan yang dipakai libadb.
  implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
  implementation("org.conscrypt:conscrypt-android:2.5.3")
  implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
}

// Gagal lebih awal dengan pesan jelas kalau core Rust belum dibangun.
tasks.matching { it.name == "preBuild" }.configureEach {
  val helper = file("src/main/jniLibs/arm64-v8a/libnsd.so")
  doFirst { require(helper.exists()) { "Core Rust belum dibangun. Jalankan rust/build.sh (Windows: rust\\build.ps1)." } }
}
