/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

// Gradle build of AgentCore, for building and installing it from a Mac without
// the Android source tree. The ROM builds AgentCore with Soong (Android.bp); both
// use the same src/, res/ and AndroidManifest.xml. See build.gradle.kts.

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "AgentCore"

// The AOSP test platform key, into .gradle/platform-key/ (fetched once).
providers.exec { commandLine("bash", "gradle/fetch-platform-key.sh") }.result.get().assertNormalExitValue()
