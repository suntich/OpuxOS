pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "OpalDesk"
include(":bridge", ":helper", ":receiver")

// Explicit developer-only build. Never part of normal APK or official plugin publishing.
if (providers.gradleProperty("carplayLab").orNull == "true") {
    include(":carplay-lab")
    project(":carplay-lab").projectDir = file("plugins/carplay")
}



if (providers.gradleProperty("iccoaLab").orNull == "true") {
    include(":iccoa-lab")
    project(":iccoa-lab").projectDir = file("plugins/iccoa")
}

if (providers.gradleProperty("airplayLab").orNull == "true") {
    include(":airplay-lab")
    project(":airplay-lab").projectDir = file("plugins/airplay")
}
