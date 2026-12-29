import io.sentry.android.gradle.extensions.SentryPluginExtension

// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    id("com.android.library") version libs.versions.agp.get() apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.dagger.hilt) apply false
    alias(libs.plugins.jetbrains.jvm) apply false
    alias(libs.plugins.jetbrains.kotlin.android) apply false
    alias(libs.plugins.jetbrains.serialization) apply false
    alias(libs.plugins.kotlinter) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.android.dynamic.feature) apply false
    alias(libs.plugins.secrets.gradle) apply false
    alias(libs.plugins.sentry.android) apply false
}

// Keep the plugin and its SDK out of the sibling Forever app that uses the shared build script.
project(":realmdeck-vanilla") {
    pluginManager.withPlugin("com.android.application") {
        pluginManager.apply("io.sentry.android.gradle")
        extensions.configure<SentryPluginExtension>("sentry") {
            val uploadToken = providers.environmentVariable("SENTRY_AUTH_TOKEN").map(String::trim).filter(String::isNotEmpty)
            val uploadMapping = uploadToken.map { true }.orElse(false)
            org.set("realmdeck")
            projectName.set("realmdeck-vanilla")
            authToken.set(uploadToken)
            includeProguardMapping.set(uploadMapping)
            autoUploadProguardMapping.set(uploadMapping)
            includeSourceContext.set(false)
            tracingInstrumentation.enabled.set(false)
            includeDependenciesReport.set(false)
            telemetry.set(false)
            uploadNativeSymbols.set(false)
        }
    }
}

configurations.configureEach {
    resolutionStrategy.cacheChangingModulesFor(0, TimeUnit.SECONDS)
    resolutionStrategy.cacheDynamicVersionsFor(0, TimeUnit.SECONDS)
}
