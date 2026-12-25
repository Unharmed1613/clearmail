import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Machine-specific settings: SDK path, where the signing key and the Play bundles live.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "eu.clearmail.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "eu.clearmail.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // App signing key, for the Play bundle and the release APK; Google Play gets a copy.
        // Key and password are kept outside the repo: appSigning.keystoreProperties in local.properties
        // names the file with storeFile (relative to that file), passwords and alias.
        // Without that entry release builds are left unsigned.
        val releaseProps = localProperties.getProperty("appSigning.keystoreProperties")?.let { file(it) }
        if (releaseProps != null && releaseProps.exists()) {
            val p = Properties()
            releaseProps.inputStream().use { p.load(it) }
            create("release") {
                storeFile = releaseProps.resolveSibling(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
            // Own package id, so the debug build installs next to a store version.
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // The release build as R8 leaves it, installable for tests without the release key.
        create("minified") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".debug"
            matchingFallbacks += "release"
        }
    }

    // Same package id as debug, so the same app name.
    sourceSets.getByName("minified").res.directories.add("src/debug/res")

    // Migration tests start from the schemas of earlier versions.
    sourceSets.getByName("androidTest").assets.directories.add("schemas")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // For the version number on the info screen.
        buildConfig = true
    }

    androidResources { generateLocaleConfig = true }

    packaging {
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

ksp {
    arg("room.generateKotlin", "true")
    // Schema history in the repo, so later versions can test their migrations against it.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":mail-core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.navigation.compose)
    implementation(libs.androidx.webkit)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation(libs.work.runtime)
    implementation(libs.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.jsoup)

    constraints {
        // The migration test needs it, and tests run with the libraries of the app.
        implementation(libs.serialization.core)
    }

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.greenmail)
    // Android has these classes itself. In tests on the computer they are only stubs.
    testImplementation(libs.json)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.okhttp.tls)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.coroutines.test)
    androidTestImplementation(libs.mockwebserver)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.work.testing)
    debugImplementation(libs.compose.ui.test.manifest)
}

// Signed APK (apk/clearmail-release.apk, ignored by Git).
val copyReleaseApk = tasks.register<Copy>("copyReleaseApk") {
    from(layout.buildDirectory.dir("outputs/apk/release")) { include("*.apk") }
    into(rootProject.layout.projectDirectory.dir("apk"))
    rename { "clearmail-release.apk" }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(copyReleaseApk) }

// Copy the Play Store app bundle to playStore.bundleDir from local.properties, else to apk/,
// named with version name and code (clearmail-1.0-1.aab).
val copyReleaseBundle = tasks.register<Copy>("copyReleaseBundle") {
    from(layout.buildDirectory.dir("outputs/bundle/release")) { include("*.aab") }
    into(localProperties.getProperty("playStore.bundleDir")?.let { file(it) } ?: rootProject.file("apk"))
    rename { "clearmail-${android.defaultConfig.versionName}-${android.defaultConfig.versionCode}.aab" }
}
tasks.matching { it.name == "bundleRelease" }.configureEach { finalizedBy(copyReleaseBundle) }
