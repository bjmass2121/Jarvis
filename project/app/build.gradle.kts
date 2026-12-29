plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

val signingPassword = providers.environmentVariable("KS_PASS").orNull?.takeIf { it.isNotBlank() }
val signingStore = file("../jarvis.keystore")
val releaseSigningAvailable = signingPassword != null && signingStore.isFile

android {
    namespace = "com.bhupendra.jarvis"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.bhupendra.jarvis"
        minSdk = 26
        targetSdk = 34
        versionCode = (project.findProperty("verCode") as String?)?.toInt() ?: 1
        versionName = "1.${project.findProperty("verCode") ?: 0}"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    signingConfigs {
        if (releaseSigningAvailable) {
            create("rel") {
                storeFile = signingStore
                storePassword = signingPassword
                keyAlias = "jarvis"
                keyPassword = signingPassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseSigningAvailable) signingConfig = signingConfigs.getByName("rel")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

tasks.configureEach {
    if (name == "packageRelease" || name == "assembleRelease" || name == "bundleRelease") {
        doFirst {
            check(releaseSigningAvailable) {
                "Release signing is unavailable. Set KS_PASS and restore the original project/jarvis.keystore before building a distributable release."
            }
        }
    }
}

dependencies {
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.android.gms:play-services-tasks:18.2.0")
    testImplementation("junit:junit:4.13.2")
}
