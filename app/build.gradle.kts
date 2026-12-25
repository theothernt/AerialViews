import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.google.services)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.android.junit5)
    alias(libs.plugins.firebase.crashlytics)
    alias(libs.plugins.firebase.perf)
    alias(libs.plugins.spotless)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.neilturner.aerialviews"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    var betaVersion = ""
    val keyProps = loadProperties("secrets.properties")
    defaultConfig {
        applicationId = "com.neilturner.aerialviews"
        minSdk = 24 // Android v7
        targetSdk = 37
        versionCode = 162
        versionName = "1.9.2"
        betaVersion = "-beta3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        manifestPlaceholders["analyticsCollectionEnabled"] = false
        manifestPlaceholders["crashlyticsCollectionEnabled"] = false
        manifestPlaceholders["performanceCollectionEnabled"] = false

        // The runtime test config receiver is disabled unless the build opts in with -PtestConfig=true.
        // This keeps it out of distributed builds while still allowing a local release build to be
        // driven from adb, for example when verifying R8 shrunk builds against a real server.
        val testConfigEnabled = (project.findProperty("testConfig") as String?)?.toBooleanStrictOrNull() ?: false
        manifestPlaceholders["testConfigReceiverEnabled"] = testConfigEnabled
        // Lets on-device benchmarks collect their timing marks from release builds, which are the
        // only builds worth measuring. Distributed builds never set -PtestConfig=true.
        buildConfigField("boolean", "TEST_CONFIG", testConfigEnabled.toString())

        val openWeather = keyProps.getProperty("openWeatherDebug", "")
        buildConfigField("String", "OPEN_WEATHER", "\"$openWeather\"")
        buildConfigField("String", "BUILD_TIME", "\"${System.currentTimeMillis()}\"")
        // Only the GitHub build may update itself; the store flavors must not ship the code.
        buildConfigField("boolean", "UPDATES_ENABLED", "false")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        compose = true
    }

    lint {
        abortOnError = false
    }

    dependenciesInfo {
        // Disables dependency metadata when building APKs (required by F-Droid / reproducible builds)
        includeInApk = false
      }
      
    testOptions {
        unitTests {
            // Compose overlay tests run on Robolectric, which needs the real resources
            isIncludeAndroidResources = true
        }
    }

    bundle {
        // Trying this fix for reported crashes
        // https://stackoverflow.com/questions/50471888/android-app-bundle-introduces-resource-not-found-crash-in-android-app
        density {
            @Suppress("UnstableApiUsage")
            enableSplit = false
        }
        // App bundle (not APK) should contain all languages so 'locale switch'
        // feature works on Play Store and Amazon Appstore builds
        // https://stackoverflow.com/a/54862243/247257
        language {
            @Suppress("UnstableApiUsage")
            enableSplit = false
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
            isMinifyEnabled = false
            // isPseudoLocalesEnabled = true

            // The performance plugin instruments every OkHttp call in the app, which turns the
            // unit tests into a minefield of unmocked Android calls. Debug builds do not need
            // the automatic network metrics, and skipping them also speeds up the build.
            extensions.configure<com.google.firebase.perf.plugin.FirebasePerfExtension> {
                setInstrumentationEnabled(false)
            }
        }
        release {
            optimization {
                enable = true
            }
            // isDebuggable = true

            val openWeather = keyProps.getProperty("openWeather", "")
            buildConfigField("String", "OPEN_WEATHER", "\"$openWeather\"")

            manifestPlaceholders["analyticsCollectionEnabled"] = true
            manifestPlaceholders["crashlyticsCollectionEnabled"] = true
            manifestPlaceholders["performanceCollectionEnabled"] = true
        }
    }

    packaging {
        resources {
            resources {
                excludes.add("META-INF/INDEX.LIST")
                excludes.add("META-INF/LICENSE")
                excludes.add("META-INF/NOTICE")
                excludes.add("META-INF/*.kotlin_module")
                // libadb and the BouncyCastle jars all ship an identical licence file
                excludes.add("META-INF/LICENSE.md")
            }
        }
    }

    signingConfigs {
        create("release") {
            val releaseProps = loadProperties("signing/release.properties")
            storeFile = (releaseProps["storeFile"] as String?)?.takeIf { it.isNotBlank() }?.let { file(it) }
            storePassword = releaseProps["storePassword"] as String?
            keyAlias = releaseProps["keyAlias"] as String?
            keyPassword = releaseProps["keyPassword"] as String?
        }
        create("legacy") {
            val releaseProps = loadProperties("signing/legacy.properties")
            storeFile = (releaseProps["storeFile"] as String?)?.takeIf { it.isNotBlank() }?.let { file(it) }
            storePassword = releaseProps["storePassword"] as String?
            keyAlias = releaseProps["keyAlias"] as String?
            keyPassword = releaseProps["keyPassword"] as String?
        }
    }

    val hasReleaseSigning = hasValidSigningProps("signing/release.properties")
    val hasLegacySigning = hasValidSigningProps("signing/legacy.properties")

    flavorDimensions += "version"
    productFlavors {
        create("github") {
            if (hasLegacySigning) {
                signingConfig = signingConfigs.getByName("legacy")
            }
            dimension = "version"
            buildConfigField("boolean", "UPDATES_ENABLED", "true")
        }
        create("beta") {
            if (hasLegacySigning) {
                signingConfig = signingConfigs.getByName("legacy")
            }
            dimension = "version"
            isDefault = true
            versionNameSuffix = betaVersion
        }
        create("googleplay") {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            dimension = "version"
        }
        create("googleplaybeta") {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            dimension = "version"
            versionNameSuffix = betaVersion
        }
        create("amazon") {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            dimension = "version"
        }
        create("fdroid") {
            if (hasLegacySigning) {
                signingConfig = signingConfigs.getByName("legacy")
            }
            dimension = "version"

            // The F-Droid flavor leaves the Firebase libraries out (see firebaseFlavors below), so
            // the performance plugin must not rewrite network calls to classes that aren't there.
            extensions.configure<com.google.firebase.perf.plugin.FirebasePerfExtension> {
                setInstrumentationEnabled(false)
            }
        }
    }

    // Using this method https://stackoverflow.com/a/30548238/247257
    sourceSets {
        getByName("github").kotlin.directories.add("src/common/java")
        getByName("beta").kotlin.directories.add("src/common/java")
        getByName("googleplay").kotlin.directories.add("src/common/java")
        getByName("googleplaybeta").kotlin.directories.add("src/common/java")
        getByName("amazon").kotlin.directories.add("src/common/java")
        getByName("fdroid").kotlin.directories.add("src/fdroid/java")
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

spotless {
    kotlin {
        target("src/**/*.kt")
        ktlint()
        trimTrailingWhitespace()
        endWithNewline()
    }
    format("misc") {
        target("**/*.md", "**/.gitignore")
        trimTrailingWhitespace()
        endWithNewline()
    }
}

dependencies {
    // Support all favors except F-Droid
    val firebaseFlavors = listOf(
        "github", "beta", "googleplay", "googleplaybeta", "amazon"
    )
    firebaseFlavors.forEach { flavor ->
        "${flavor}Implementation"(platform(libs.firebase.bom))
        "${flavor}Implementation"(libs.bundles.firebase)
    }

    implementation(libs.bundles.kotlin)
    implementation(libs.bundles.androidx)

    // Compose - screensaver overlay, loading and progress UI
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.runtime)
    implementation(libs.compose.material3)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.activity.compose)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.bundles.flowbus)
    implementation(libs.bundles.kotpref)
    implementation(libs.bundles.coil)
    implementation(libs.bundles.retrofit)

    implementation(libs.bundles.ktor)
    implementation(libs.room3.runtime)
    ksp(libs.room3.compiler)
    implementation(libs.sqlite.framework)
    implementation(libs.bundles.exoplayer)
    implementation(libs.media3.container)
    implementation(libs.smbj)
    implementation(libs.metadata.extractor)

    // ADB client, used to grant this app WRITE_SECURE_SETTINGS and WRITE_SETTINGS so it can make
    // itself the default screensaver. libadb speaks the ADB wire protocol directly over a socket,
    // which is the only way to do this from an app. BouncyCastle supplies the RSA/X.509 primitives
    // that AndroidKeyStore and the stock JCE provider lack. The legacy bcprov-jdk15to18 that libadb
    // drags in is excluded because it clashes with the jdk18on provider smbj already uses.
    implementation(libs.libadb.android) {
        exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
    }
    implementation(libs.bouncycastle.bcprov)
    implementation(libs.bouncycastle.bcpkix)

    implementation(libs.timber)
    implementation(libs.slf4j.simple)

    debugImplementation(libs.leakcanary)

    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.mockk)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.sqlite.bundled.jvm)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
    testRuntimeOnly(libs.junit.jupiter.engine)

    // Compose UI tests. createComposeRule() is a JUnit 4 rule and Robolectric's runner is JUnit 4,
    // so the vintage engine is needed alongside Jupiter on the JUnit Platform.
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit.junit)
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.vintage.engine)
    debugImplementation(libs.compose.ui.test.manifest)

    implementation(libs.profileinstaller)
    implementation(libs.tracing)
    "baselineProfile"(project(":baselineprofile"))
    implementation(project(":projectivyapi"))

    coreLibraryDesugaring(libs.desugar.jdk.libs)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        events("started", "skipped", "passed", "failed")
        showStandardStreams = true
    }
}

fun loadProperties(fileName: String): Properties {
    return Properties().apply {
        val propertiesFile = rootProject.file(fileName)
        if (propertiesFile.exists()) {
            load(FileInputStream(propertiesFile))
        }
    }
}

fun hasValidSigningProps(fileName: String): Boolean =
    loadProperties(fileName)
        .getProperty("storeFile")
        ?.trim()
        ?.isNotEmpty() == true