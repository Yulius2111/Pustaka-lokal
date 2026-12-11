plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    // namespace = paket KataKlik supaya R (ic_srt) tetap ditemukan oleh kode KataKlik
    namespace = "com.stremio.v3"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.yulius.posterlib"
        minSdk = 26
        targetSdk = 34
        versionCode = 401
        versionName = "4.0.0"
        // Hanya ARM 64-bit (Tecno Megapad). LibVLC + libtorrent membawa banyak ABI kalau tidak dibatasi.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        create("v3") {
            storeFile = file("stremio-v3.keystore")
            storePassword = "stremiov3"
            keyAlias = "stremiov3"
            keyPassword = "stremiov3"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false   // jlibtorrent (SWIG/JNI) dan LibVLC tidak boleh di-shrink
            signingConfig = signingConfigs.getByName("v3")
        }
        getByName("debug") { signingConfig = signingConfigs.getByName("v3") }
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += setOf("META-INF/*.version", "META-INF/AL2.0", "META-INF/LGPL2.1") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions {
        jvmTarget = "17"
    }
}
dependencies {
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-37")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-37")
    implementation("androidx.activity:activity-ktx:1.9.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("androidx.core:core-ktx:1.13.1")
    // Player KataKlik
    // Mesin torrent native (libtorrent). Build tanpa Rust/vcpkg: hanya AAR prebuilt dari Maven Central.
    implementation("com.frostwire:jlibtorrent:1.2.0.18")
    implementation("com.frostwire:jlibtorrent-android-arm64:1.2.0.18")
}
