/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

// AgentCore, built by Gradle on a Mac:
//
//   ./gradlew assembleDebug
//   adb install -r build/outputs/apk/debug/AgentCore-debug.apk
//   adb shell am start -a android.intent.action.MAIN -c android.intent.category.HOME
//
// Same src/, res/, assets/ and AndroidManifest.xml as the ROM's Soong build, minus Genie's
// two setup wizard pages (GenieWelcomeActivity, GenieSetupActivity). Those need
// setupcompat/setupdesign from the Android tree and run only in the setup wizard,
// after a factory reset, which also removes this build: the wizard always runs
// the ROM's own AgentCore. To try changes to them, build the ROM.
//
// Signed with the AOSP test platform key (gradle/fetch-platform-key.sh), so
// `adb install -r` replaces the system app on a test-keys (userdebug) ROM.
// `adb uninstall dev.agent.core` goes back to the system copy.

import java.util.Properties

plugins { alias(libs.plugins.android.application) }

// ---- trimmed copies of the shared sources ----

val setupPages = listOf("GenieSetupPage", "GenieSetupActivity", "GenieWelcomeActivity")
val trimmed = layout.buildDirectory.dir("generated/trimmed")

val trimSources by
    tasks.registering(Sync::class) {
        from("src")
        into(trimmed.map { it.dir("java") })
        exclude(setupPages.map { "dev/agent/core/$it.java" })
    }

val trimResources by
    tasks.registering(Sync::class) {
        from("res")
        into(trimmed.map { it.dir("res") })
        exclude("layout/genie_setup_*.xml")
        // GenieSetup's parent theme comes from setupdesign.
        filesMatching("values/styles.xml") { filter { if ("name=\"GenieSetup\"" in it) "" else it } }
    }

abstract class TrimManifest : DefaultTask() {
    @get:InputFile abstract val source: RegularFileProperty
    @get:OutputFile abstract val output: RegularFileProperty

    @TaskAction
    fun run() {
        val text = source.get().asFile.readText()
            // Soong reads the package name from this attribute; AGP refuses it
            // and takes the namespace instead.
            .replace(Regex("""\s+package="[^"]*""""), "")
            .replace(
                Regex("""<activity\s+android:name="\.(GenieWelcomeActivity|GenieSetupActivity)".*?</activity>""",
                    RegexOption.DOT_MATCHES_ALL),
                "",
            )
        output.get().asFile.writeText(text)
    }
}

val trimManifest by
    tasks.registering(TrimManifest::class) {
        source = file("AndroidManifest.xml")
        output = trimmed.map { it.file("AndroidManifest.xml") }
    }

tasks.named("preBuild") { dependsOn(trimSources, trimResources, trimManifest) }

// ---- system API stubs ----
// Soong compiles AgentCore with platform_apis. Here, public SDK classes that need
// system members are rebuilt from the SDK's own stub sources with those members
// added, compiled against android.jar, and put ahead of it (compile only).
// A new system API call needs a line here.

val platformDir: File = run {
    val props = Properties()
    file("local.properties").takeIf { it.exists() }?.inputStream()?.use { props.load(it) }
    val sdk = props.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        ?: throw GradleException("Android SDK not found: set sdk.dir in local.properties")
    file(sdk).resolve("platforms/android-37.0")
}

val stub = """{ throw new RuntimeException("Stub!"); }"""
// Line in the SDK stub source (start, trimmed) -> members to add right after it.
val stubPatches =
    mapOf(
        "public final class RoleManager {" to
            """
            public java.util.List<java.lang.String> getRoleHolders(java.lang.String roleName) $stub
            public void addRoleHolderAsUser(java.lang.String roleName, java.lang.String packageName, int flags, android.os.UserHandle user, java.util.concurrent.Executor executor, java.util.function.Consumer<java.lang.Boolean> callback) $stub
            """,
        "public class StatusBarManager {" to
            """
            public void disable(int what) $stub
            public void disable2(int what) $stub
            """,
        "public class NotificationManager {" to
            """
            public void setNotificationListenerAccessGranted(android.content.ComponentName listener, boolean granted) $stub
            """,
    )
val stubFiles =
    listOf(
        "android/app/role/RoleManager.java",
        "android/app/StatusBarManager.java",
        "android/app/NotificationManager.java",
    )

// Hidden classes that are not in the SDK at all, as whole stub sources.
val extraStubClasses =
    mapOf(
        "android/os/ServiceManager.java" to
            """
            package android.os;
            public final class ServiceManager {
                public static IBinder getService(String name) $stub
            }
            """,
        "com/android/internal/statusbar/IStatusBarService.java" to
            """
            package com.android.internal.statusbar;
            public interface IStatusBarService extends android.os.IInterface {
                void addTile(android.content.ComponentName component) throws android.os.RemoteException;
                abstract class Stub extends android.os.Binder implements IStatusBarService {
                    public static IStatusBarService asInterface(android.os.IBinder obj) $stub
                }
            }
            """,
    )

val extraStubSources by
    tasks.registering {
        val classes = extraStubClasses
        val out = layout.buildDirectory.dir("generated/system-stubs/extra")
        inputs.property("classes", classes)
        outputs.dir(out)
        doLast {
            classes.forEach { (path, src) ->
                out.get().file(path).asFile.apply {
                    parentFile.mkdirs()
                    writeText(src.trimIndent())
                }
            }
        }
    }

val stubSources by
    tasks.registering(Sync::class) {
        from(zipTree(platformDir.resolve("android-stubs-src.jar"))) { include(stubFiles) }
        into(layout.buildDirectory.dir("generated/system-stubs/src"))
        inputs.property("patches", stubPatches)
        val patches = stubPatches
        // The stub sources use annotations android.jar does not export.
        val hiddenAnnotation = Regex("""@(android\.annotation|androidx\.annotation)\.[\w.]+(\([^)]*\))?\s*""")
        filter { raw ->
            val line = raw.replace(hiddenAnnotation, "")
            val add = patches.entries.firstOrNull { line.trim().startsWith(it.key) }?.value
            if (add == null) line else line + "\n" + add.trimIndent()
        }
    }

val systemStubs by
    tasks.registering(JavaCompile::class) {
        source(stubSources, extraStubSources)
        classpath = files(platformDir.resolve("android.jar"))
        destinationDirectory = layout.buildDirectory.dir("generated/system-stubs/classes")
        sourceCompatibility = "17"
        targetCompatibility = "17"
    }

// A jar, not a folder: AGP renames class folders on the classpath, and the
// ordering below finds the stubs by their file name.
val systemStubsJar by
    tasks.registering(Jar::class) {
        from(systemStubs)
        archiveFileName = "system-stubs.jar"
        destinationDirectory = layout.buildDirectory.dir("generated/system-stubs")
    }

// AGP compiles with --system and passes android.jar on the classpath, so the
// stubs go first on the classpath to win over android.jar's copies.
tasks.withType<JavaCompile>().matching { it.name != "systemStubs" }.configureEach {
    doFirst {
        val cp = classpath
        classpath = cp.filter { it.name == "system-stubs.jar" } + cp.filter { it.name != "system-stubs.jar" }
    }
}

// ---- the app ----

android {
    namespace = "dev.agent.core"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "dev.agent.core"
        minSdk = 31
        targetSdk = 37
        // Soong gives platform apps the platform SDK version as their version
        // code. An update must not be lower than the system copy's.
        versionCode = (findProperty("agentcore.versionCode") as String?)?.toInt() ?: 37
        versionName = "gradle"
    }

    sourceSets.named("main") {
        manifest.srcFile(trimmed.get().file("AndroidManifest.xml").asFile)
        java.setSrcDirs(listOf(trimmed.get().dir("java").asFile))
        res.setSrcDirs(listOf(trimmed.get().dir("res").asFile))
        assets.setSrcDirs(listOf("assets"))  // tools.json
    }

    signingConfigs {
        create("platform") {
            storeFile = file(".gradle/platform-key/platform.p12")
            storePassword = "android"
            keyAlias = "platform"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("platform") }
        getByName("release") {
            optimization { enable = false }  // as in Android.bp
            signingConfig = signingConfigs.getByName("platform")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // AgentCore is a platform app: system uid, platform-only permissions.
        checkReleaseBuilds = false
    }
}

dependencies {
    compileOnly(files(systemStubsJar))
    implementation(libs.zxing.core)  // QrScanActivity
}
