plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.noizelabs.pocketserver"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.noizelabs.pocketserver"
        minSdk = 26; targetSdk = 35; versionCode = 100 + (System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 0); versionName = rootProject.file("VERSION").readText().trim()
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.p12"); storeType = "pkcs12"
            storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android"
        }
    }
    buildFeatures { compose = true }
    packaging { jniLibs { useLegacyPackaging = true; excludes += "**/liblitertlm_jni.so" }; resources { excludes += "META-INF/DEPENDENCIES" } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(project(":deepx"))
    implementation("org.apache.ftpserver:ftpserver-core:1.2.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.documentfile:documentfile:1.0.1")
}
