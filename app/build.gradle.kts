plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "app.reviva.hub"
    compileSdk = 34
    ndkVersion = "27.2.12479018"
    // Só existe para o APK levar a libc++_shared.so, exigida pelo Java baixado para o Minecraft.
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    buildFeatures { buildConfig = true }
    defaultConfig {
        // Opcional: segredos do repositório, para o APK já sair com o cliente OAuth.
        buildConfigField("String", "GOOGLE_CLIENT_ID", "\"${System.getenv("GOOGLE_CLIENT_ID") ?: ""}\"")
        buildConfigField("String", "GOOGLE_CLIENT_SECRET", "\"${System.getenv("GOOGLE_CLIENT_SECRET") ?: ""}\"")
        applicationId = "app.reviva.hub"
        minSdk = 21
        // targetSdk 28 de propósito: permite executar binários dos servidores (etapas 2-4) no Android 10+
        targetSdk = 28
        versionCode = 5
        versionName = "0.5.0"
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_shared" } }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true } }
    // Pacotes embutidos já vêm comprimidos: guarda como estão (instala mais rápido).
    androidResources { noCompress += listOf("xz", "gz", "jar") }
    val debugKeystore = file("${rootDir}/debug.keystore")
    if (debugKeystore.exists()) {
        signingConfigs {
            create("debugConfig") {
                storeFile = debugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        buildTypes {
            debug {
                signingConfig = signingConfigs.getByName("debugConfig")
            }
        }
    }
}
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("org.tukaani:xz:1.9")
}
