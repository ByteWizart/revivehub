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
    defaultConfig {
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
    // Biblioteca nativa do NetherNet para Android, usada pelo processo Java do servidor Bedrock.
    // A versão tem de ser a mesma que o servidor (Nukkit PM1E) declara no pom.xml dele.
    implementation("dev.opencollab:libdatachannel-java-android:0.24.6.0-20261127.134949-15") { isTransitive = false }
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("org.tukaani:xz:1.9")
    implementation("com.github.mwiede:jsch:0.2.21")
}
