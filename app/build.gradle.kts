import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Local-only settings (gitignored `local.properties`), like the owner's other apps. Environment variables win.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun localSetting(name: String): String? =
    providers.environmentVariable(name).orNull?.takeIf { it.isNotEmpty() }
        ?: localProps.getProperty(name)?.trim()?.takeIf { it.isNotEmpty() }

// Update trust comes from the build, never from a download. See docs/UPDATE_FORMAT.md.
val signerPattern = Regex("^[0-9a-f]{64}$")
val releaseSigners: String = (
    providers.gradleProperty("RELAY_RELEASE_CERT_SHA256").orNull ?: localSetting("RELAY_RELEASE_CERT_SHA256") ?: ""
    ).split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.joinToString(",")

fun debugSigner(): String = try {
    val keystore = File(System.getProperty("user.home"), ".android/debug.keystore")
    val store = KeyStore.getInstance(keystore, "android".toCharArray())
    val cert = store.getCertificate("androiddebugkey").encoded
    MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02x".format(it) }
} catch (error: Exception) {
    ""
}

// Signing material comes from the environment or the gitignored local.properties and is never logged.
fun signingEnv(name: String): String? = localSetting(name)
val keystorePath = signingEnv("RELAY_KEYSTORE_PATH")

android {
    namespace = "com.moltrax.relaytrax"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.moltrax.relaytrax"
        minSdk = 29
        targetSdk = 35
        versionCode = 11
        versionName = "0.1.10"
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = signingEnv("RELAY_KEYSTORE_PASSWORD")
                keyAlias = signingEnv("RELAY_KEY_ALIAS")
                keyPassword = signingEnv("RELAY_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            buildConfigField("String", "UPDATE_SIGNER_SHA256", "\"${debugSigner()}\"")
            buildConfigField("boolean", "UPDATE_ALLOW_DEBUG_SIGNER", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfigs.findByName("release")?.let { signingConfig = it }
            buildConfigField("String", "UPDATE_SIGNER_SHA256", "\"$releaseSigners\"")
            buildConfigField("boolean", "UPDATE_ALLOW_DEBUG_SIGNER", "false")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

val verifyReleaseSigner by tasks.registering {
    val signers = releaseSigners
    val requireSigning = providers.environmentVariable("RELAY_REQUIRE_SIGNING").orNull == "true"
    val signingPresent = listOf("RELAY_KEYSTORE_PATH", "RELAY_KEYSTORE_PASSWORD", "RELAY_KEY_ALIAS", "RELAY_KEY_PASSWORD")
        .all { signingEnv(it) != null }
    doLast {
        require(!requireSigning || signingPresent) { "Release signing material is missing; refusing to build" }
        val entries = signers.split(',').filter { it.isNotEmpty() }
        require(entries.size in 1..8 && entries.all { signerPattern.matches(it) }) {
            "RELAY_RELEASE_CERT_SHA256 must be one to eight comma-separated lowercase SHA-256 values"
        }
    }
}
tasks.matching { it.name in setOf("assembleRelease", "bundleRelease", "packageRelease") }
    .configureEach { dependsOn(verifyReleaseSigner) }

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:platform"))
    implementation(project(":core:data"))
    implementation(project(":core:security"))
    implementation(project(":core:ui"))
    implementation(project(":core:telegram"))
    implementation(project(":core:delivery"))
    implementation(project(":core:update"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(testFixtures(project(":core:domain")))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    testImplementation(testFixtures(project(":core:delivery")))
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
