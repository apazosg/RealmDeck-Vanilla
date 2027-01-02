import java.util.Properties
import java.io.FileInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.dagger.hilt)
    alias(libs.plugins.jetbrains.kotlin.android)
    alias(libs.plugins.jetbrains.serialization)
    alias(libs.plugins.kotlinter)
    alias(libs.plugins.ksp)
    alias(libs.plugins.secrets.gradle)
}

// Prefer client-specific signing; preserve existing local installations during migration.
val signingRoot = if (file("keystores/keystore.properties").isFile) projectDir else rootProject.file("app")
val keystorePropertiesFile = signingRoot.resolve("keystores/keystore.properties")
val keystoreProperties: Properties? = if (keystorePropertiesFile.exists()) {
    Properties().apply {
        load(FileInputStream(keystorePropertiesFile))
    }
} else null
val assistantEnabled = providers.gradleProperty("assistantEnabled").map(String::toBoolean).getOrElse(true)
val vanillaClient = project.name == "realmdeck-vanilla"
val sharedApp = rootProject.file(if (vanillaClient) "app" else "../realmdeck-vanilla/app")

android {
    namespace = "app.gamenative"
    compileSdk = 36

    // https://developer.android.com/ndk/downloads
    ndkVersion = "27.3.13750724"

    signingConfigs {
        create("release") {
            if (keystoreProperties != null) {
                storeFile = signingRoot.resolve(keystoreProperties["storeFile"].toString())
                storePassword = keystoreProperties["storePassword"].toString()
                keyAlias = keystoreProperties["keyAlias"].toString()
                keyPassword = keystoreProperties["keyPassword"].toString()
            }
        }
    }

    defaultConfig {
        applicationId = if (vanillaClient) "app.realmdeck.vanilla" else "app.realmdeck.forever"

        minSdk = 26

        manifestPlaceholders["screenOrientation"] = "sensorLandscape"
        buildConfigField("boolean", "XR_BUILD", "false")
        buildConfigField("boolean", "ASSISTANT_ENABLED", assistantEnabled.toString())
        buildConfigField("boolean", "VANILLA_CLIENT", vanillaClient.toString())
        if (vanillaClient) {
            val dsnFile = File(System.getProperty("user.home"), ".config/sentry/realmdeck-vanilla.dsn")
            manifestPlaceholders["sentryDsn"] = providers.fileContents(layout.file(providers.provider { dsnFile }).get())
                .asText.map(String::trim).getOrElse("")
        }

        versionCode = 280
        versionName = "0.5.0-beta.10"

        buildConfigField("boolean", "GOLD", "false")
        val iconValue = if (vanillaClient) "@mipmap/ic_launcher" else "@mipmap/ic_launcher_alt"
        val iconRoundValue = if (vanillaClient) "@mipmap/ic_launcher_round" else "@mipmap/ic_launcher_alt_round"
        manifestPlaceholders.putAll(
            mapOf(
                "icon" to iconValue,
                "roundIcon" to iconRoundValue,
                "appLabel" to if (vanillaClient) "@string/vanilla_title" else "@string/forever_title",
            ),
        )

        ndk {
            //abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a"))
        }

        resourceConfigurations += listOf("en", "es")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        proguardFiles(
            // getDefaultProguardFile("proguard-android-optimize.txt"),
            getDefaultProguardFile("proguard-android.txt"),
            sharedApp.resolve("proguard-rules.pro"),
        )
    }

    flavorDimensions += "androidApi"
    productFlavors {
        create("modern") {
            dimension = "androidApi"
            minSdk = 29
            targetSdk = 36
            ndk.abiFilters += listOf("arm64-v8a")
            buildConfigField("boolean", "MODERN_ANDROID", "true")
            buildConfigField("String", "PRELOAD_BIONIC_SO", "\"libredirect-bionic-wx.so\"")
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName(if (keystoreProperties != null) "release" else "debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName(if (keystoreProperties != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    androidResources {
        // Previously staged ZIPs are untracked and may still exist in older checkouts.
        ignoreAssetsPatterns.addAll(listOf("panvk-mali.zip", "panvk-mali-beta17.zip"))
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/DebugProbesKt.bin"
            excludes += "/junit/runner/smalllogo.gif"
            excludes += "/junit/runner/logo.gif"
            excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
        jniLibs {
            // 'extractNativeLibs' was not enough to keep the jniLibs and
            // the libs went missing after adding on-demand feature delivery
            useLegacyPackaging = true
        }
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "4g"
                it.testLogging { events("started", "failed") }
            }
        }
    }

    lint {
        // Locale files ship full AndroidX appcompat (abc_*) translations that aren't in the
        // default locale. These extra translations are harmless and pre-existing; without this
        // the release-only lintVital pass fails on 150+ ExtraTranslation errors.
        disable += "ExtraTranslation"
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile(sharedApp.resolve("src/main/AndroidManifest.xml"))
            java.srcDir(sharedApp.resolve("src/main/java"))
            res.srcDir(sharedApp.resolve("src/main/res"))
            assets.srcDir(sharedApp.resolve("src/main/assets"))
            jniLibs.srcDir(sharedApp.resolve("src/main/jniLibs"))
            if (!vanillaClient) assets.srcDir(rootProject.file("realmdeck-go/assets"))
        }
        getByName("modern") {
            setRoot(sharedApp.resolve("src/modern").path)
            if (vanillaClient) manifest.srcFile(project.file("src/modern/AndroidManifest.xml"))
        }
        for (name in listOf("test", "androidTest", "testModern")) {
            val sourceSet = maybeCreate(name)
            sourceSet.setRoot(sharedApp.resolve("src/$name").path)
            val moduleTests = project.file("src/$name/java")
            if (moduleTests.isDirectory) sourceSet.java.srcDir(moduleTests)
        }
    }

    kotlinter {
        ignoreFormatFailures  = false
    }

}

dependencies {
    if (vanillaClient) implementation(project(":realmdeck-core"))
    else implementation("app.realmdeck:realmdeck-core:local")
    implementation(libs.okhttp)
    implementation("com.google.mlkit:genai-speech-recognition:1.0.0-beta1")

    // Winlator
    implementation(libs.bundles.winlator)
    implementation(libs.zstd.jni) { artifact { type = "aar" } }
    implementation(libs.xz)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.bundles.compose)
    debugImplementation(libs.androidx.ui.tooling)

    // Support
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.work.runtime)
    implementation(libs.datastore.preferences)
    implementation(libs.jetbrains.kotlinx.json)
    implementation(libs.kotlin.coroutines)
    implementation(libs.timber)

    // Hilt
    implementation(libs.bundles.hilt)

    // KSP (Hilt)
    ksp(libs.bundles.ksp)


    // Memory Leak Detection
    // debugImplementation("com.squareup.leakcanary:leakcanary-android:3.0-alpha-8")

    // Testing
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.mockk)
    testImplementation(libs.androidx.ui.test.junit4)
    testImplementation(libs.zstd.jni)
    testImplementation(libs.orgJson)
    testImplementation(libs.mockwebserver)
}
