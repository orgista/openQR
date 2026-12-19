import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val versionProperties = Properties().apply {
    val versionFile = project.file("version.properties")
    versionFile.inputStream().use { load(it) }
}

val configuredVersionCode = providers.gradleProperty("appVersionCode").orNull?.toIntOrNull()
    ?: versionProperties.getProperty("VERSION_CODE").toInt()
val configuredVersionName = providers.gradleProperty("appVersionName").orNull
    ?: versionProperties.getProperty("VERSION_NAME")

val openQrKeystoreFile = providers.environmentVariable("OPENQR_KEYSTORE_FILE")
val openQrKeystorePass = providers.environmentVariable("OPENQR_KEYSTORE_PASS")
val openQrKeyAlias = providers.environmentVariable("OPENQR_KEY_ALIAS")
val openQrKeyPass = providers.environmentVariable("OPENQR_KEY_PASS")

// -PopenqrUnsignedRelease=true builds the release APK without signing it, so the store key
// can stay on the machine that holds it: sign the output there with apksigner (v2), then
// verify the certificate. Without the property a release build must be signed here.
val unsignedRelease = providers.gradleProperty("openqrUnsignedRelease").orNull == "true"

android {
    namespace = "com.orgista.openqr"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.orgista.openqr"
        minSdk = 34
        versionCode = configuredVersionCode
        versionName = configuredVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    // One codebase, two stores with conflicting target requirements:
    // Meta's passthrough-camera guidance pins Quest builds at targetSdk 34,
    // while Google Play requires new mobile submissions to target 36+
    // (enforced since 2026-08-31). The flavor picks the ceiling per channel.
    flavorDimensions += "distribution"
    productFlavors {
        create("quest") {
            dimension = "distribution"
            targetSdk = 34
            // Quest headsets are arm64 only, and the Store requires 64-bit binaries.
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
        create("play") {
            dimension = "distribution"
            targetSdk = 36
        }
    }

    signingConfigs {
        create("release") {
            val keystorePath = openQrKeystoreFile.orNull
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = openQrKeystorePass.orNull
                keyAlias = openQrKeyAlias.orNull
                keyPassword = openQrKeyPass.orNull
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (unsignedRelease) null else signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // Release-style build signed with the debug key: same R8 and resource shrinking as
        // release, installable beside the Store app. Declared after release on purpose:
        // initWith copies release as it is configured at this point.
        create("managed") {
            initWith(getByName("release"))
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    lint {
        // These stay pinned intentionally until Meta's passthrough-camera guidance and
        // the project compileSdk move beyond API 34.
        disable += setOf("GradleDependency", "ObsoleteSdkInt", "OldTargetApi")
        // The quest flavor is arm64 only on purpose (see the flavor's abiFilters).
        disable += "ChromeOsAbiSupport"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("com.meta.metavrx:metavrx-bom:1.2026.0.0"))
    implementation("com.meta.metavrx.uiset:uiset-compose-compat")

    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.google.zxing:core:3.5.4")

    testImplementation("junit:junit:4.13.2")
}

val verifyOpenQrReleaseSigning by tasks.registering {
    group = "verification"
    description = "Fails release builds unless the OpenQR upload keystore inputs are configured."

    onlyIf("release signing is done elsewhere (-PopenqrUnsignedRelease=true)") { !unsignedRelease }

    doLast {
        val requiredEnv = listOf(
            "OPENQR_KEYSTORE_FILE",
            "OPENQR_KEYSTORE_PASS",
            "OPENQR_KEY_ALIAS",
            "OPENQR_KEY_PASS",
        )
        val missing = requiredEnv.filter { providers.environmentVariable(it).orNull.isNullOrBlank() }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "OpenQR release signing is not configured. Missing environment variables: " +
                    missing.joinToString(", "),
            )
        }

        val keystore = file(openQrKeystoreFile.get())
        if (!keystore.isFile) {
            throw GradleException(
                "OpenQR release keystore does not exist or is not a file: ${keystore.absolutePath}",
            )
        }
    }
}

tasks.configureEach {
    // Flavor-qualified variants (prePlayReleaseBuild, bundleQuestRelease, …)
    // must hit the same guard as the aggregate release tasks.
    if (name.matches(Regex("pre\\w*ReleaseBuild|assemble\\w*Release|bundle\\w*Release|package\\w*Release"))) {
        dependsOn(verifyOpenQrReleaseSigning)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}
