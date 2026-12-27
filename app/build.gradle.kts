import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.nexa.ai"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nexa.ai"
        minSdk = 23
        targetSdk = 35
        versionCode = 3
        versionName = "2.1.0"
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
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // On-device face detection and camera pipeline (no cloud/API account required)
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("org.tensorflow:tensorflow-lite:2.17.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Download the pinned, Apache-2.0 Qualcomm MobileFaceNet model at build time.
// The model stays inside the APK and all inference runs on the device.
val prepareMobileFaceNet by tasks.registering {
    val assetsDir = layout.projectDirectory.dir("src/main/assets")
    val recognizer = assetsDir.file("face_recognizer.tflite")
    outputs.file(recognizer)
    doLast {
        val dir = assetsDir.asFile
        dir.mkdirs()
        val modelFile = recognizer.asFile
        if (!modelFile.exists()) {
            val zipFile = layout.buildDirectory.file("downloads/mobilefacenet.zip").get().asFile
            zipFile.parentFile.mkdirs()
            val url = URL("https://qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/mobile_facenet/releases/v0.70.0/mobile_facenet-tflite-float.zip")
            url.openStream().use { input -> zipFile.outputStream().use { input.copyTo(it) } }
            val digest = MessageDigest.getInstance("SHA-256").digest(zipFile.readBytes()).joinToString("") { "%02x".format(it) }
            check(digest == "110a1469df475c818a2b7f7744676f42160e0925367cb3b1a162460e37f2b0e7") { "MobileFaceNet archive checksum mismatch: $digest" }
            ZipInputStream(zipFile.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name.endsWith("/face_recognizer.tflite")) {
                        modelFile.outputStream().use { zip.copyTo(it) }
                    }
                    zip.closeEntry()
                }
            }
            check(modelFile.exists() && modelFile.length() == 3988392L) { "MobileFaceNet recognizer model missing or invalid" }
        }
    }
}
tasks.named("preBuild").configure { dependsOn(prepareMobileFaceNet) }
