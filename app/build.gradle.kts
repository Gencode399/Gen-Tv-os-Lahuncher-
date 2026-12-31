plugins { id("com.android.application") }

val abis = mapOf(
    "arm64-v8a" to "aarch64-linux-android",
    "armeabi-v7a" to "armv7-linux-androideabi",
    "x86" to "i686-linux-android",
    "x86_64" to "x86_64-linux-android",
)
val keystore: String? = System.getenv("GEN_KEYSTORE")

android {
    namespace = "tv.gen.os"
    compileSdk = 36
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "tv.gen.os"
        minSdk = 28
        targetSdk = 36
        // The release workflow passes the tag as the version name and the run number as the code.
        versionName = System.getenv("GEN_VERSION") ?: "0.1.0"
        versionCode = System.getenv("GEN_BUILD")?.toInt() ?: 1
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += abis.keys }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
    }
    // The same core, native renderer and Cinema data layer ship as two installable products.
    // The phone package is deliberately different, so it never replaces the TV launcher.
    flavorDimensions += "device"
    productFlavors {
        create("tv") { dimension = "device" }
        create("phone") {
            dimension = "device"
            applicationId = "tv.gen.os.phone"
        }
    }
    externalNativeBuild { cmake { path = file("../native/cpp/CMakeLists.txt") } }

    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("GEN_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("GEN_KEY_ALIAS")
            keyPassword = System.getenv("GEN_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The release job signs with the real key; without it (local or smoke builds)
            // the debug key keeps the APK installable instead of unsigned.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        buildConfig = true
        aidl = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The launcher has its own language menu, so every language must stay in the APK.
    bundle { language { enableSplit = false } }
    lint { disable += listOf("MissingTranslation", "ExtraTranslation") }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // In-app QR scanning of the TV pairing code (decoding only; the camera is platform code).
    implementation("com.google.zxing:core:3.5.3")
    // Streaming index-v2 parser; unlike android.util.JsonReader it is also real in local JVM tests.
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.2")
    implementation("androidx.media3:media3-exoplayer-dash:1.11.2")
    implementation("androidx.media3:media3-ui:1.11.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}

/** Builds the Rust core for every ABI: cargo plus `rustup target add` for the triples above. */
val buildRust = tasks.register<Exec>("buildRust") {
    workingDir = file("../native/rust")
    commandLine(listOf("cargo", "build", "--release") + abis.values.flatMap { listOf("--target", it) })
    inputs.dir("../native/rust/src")
    inputs.file("../native/rust/Cargo.toml")
    outputs.files(abis.values.map { "../native/rust/target/$it/release/libgencore.a" })
}
tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }.configureEach { dependsOn(buildRust) }
