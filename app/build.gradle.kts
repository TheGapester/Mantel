plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

version = "1.4.0" // the only place the version lives; needs a CHANGELOG.md entry

// Android 15 itself, for the simulated tablet. Fetched here so tests never download anything.
val androidImage: Configuration by configurations.creating
val simulatedAndroid by tasks.registering(Sync::class) {
    from(androidImage)
    into(layout.buildDirectory.dir("simulated-android"))
}

android {
    namespace = "com.family.mantel"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.family.mantel"
        minSdk = 24
        targetSdk = 35
        versionCode = version.toString().split(".").fold(0) { code, part -> code * 100 + part.toInt() }
        versionName = version.toString()
    }
    // The key file itself is the secret: it is never committed (see .gitignore).
    // GitHub Actions restores it from the MANTEL_KEYSTORE secret for each release.
    signingConfigs {
        create("release") {
            storeFile = file("family.keystore")
            storePassword = "mantel-family"
            keyAlias = "mantel"
            keyPassword = "mantel-family"
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "shrink.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += setOf("META-INF/versions/**", "META-INF/*.md", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES", "org/bouncycastle/**") }
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.dependsOn(simulatedAndroid)
            it.systemProperty("robolectric.offline", "true")
            it.systemProperty("robolectric.dependency.dir", simulatedAndroid.get().destinationDir.path)
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.hierynomus:smbj:0.14.0")   // NAS (SMB 2 and 3)
    implementation("com.google.zxing:core:3.5.3")  // QR code

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    androidImage("org.robolectric:android-all-instrumented:15-robolectric-12650502-i7")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
