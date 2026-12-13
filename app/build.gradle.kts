import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.roadalert"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.roadalert"
        minSdk = 26
        targetSdk = 34
        versionCode = 57
        versionName = "3.14.1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    androidResources { noCompress += listOf("bin", "onnx", "pack") }
    packaging { jniLibs { excludes += listOf("lib/x86/libonnxruntime.so", "lib/x86/libsherpa-onnx-*.so",
        "lib/armeabi-v7a/libonnxruntime.so", "lib/armeabi-v7a/libsherpa-onnx-*.so",
        "lib/x86_64/libonnxruntime.so", "lib/x86_64/libsherpa-onnx-*.so") } }

    val keyFile = rootProject.file("signing/roadalert.jks")
    val keyProps = Properties().apply { rootProject.file("signing/signing.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
    val haveKey = keyFile.exists() && keyProps.getProperty("storePassword") != null
    if (keyFile.exists() && !haveKey) throw GradleException("signing/roadalert.jks is here but signing/signing.properties isn't: create it with storePassword, keyAlias and keyPassword (not committed).")
    signingConfigs {
        if (haveKey) create("personal") {
            storeFile = keyFile
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias", "roadalert")
            keyPassword = keyProps.getProperty("keyPassword", keyProps.getProperty("storePassword"))
        }
    }
    buildTypes {
        debug { if (haveKey) signingConfig = signingConfigs.getByName("personal") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (haveKey) "personal" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
}

dependencies {
    implementation("org.maplibre.gl:android-sdk-opengl:13.8.0")
    implementation("org.tukaani:xz:1.10")
    implementation(files("libs/sherpa-onnx-1.12.21.aar"))
    testImplementation("junit:junit:4.13.2")
}
