import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.hyteck.bmwf07launcher"
    compileSdk = 34

    signingConfigs {
        // Local builds in restricted environments cannot rely on ~/.android/debug.keystore.
        // This file is git-ignored; GitHub Actions uses the standard debug keystore.
        val localKeystore = rootProject.file("debug.keystore")
        if (localKeystore.exists()) {
            create("localDebug") {
                storeFile = localKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    defaultConfig {
        applicationId = "com.hyteck.bmwf07launcher"
        minSdk = 26
        targetSdk = 34
        versionCode = 66
        versionName = "5.35"

        /**
         * v5.29 — the driver's Gemini key may be built in as the default, and it comes from
         * `local.properties` only.
         *
         * That file is gitignored (`.gitignore` line 3), so the repository and every commit carry
         * the reference and never the value; `BuildConfig.DEFAULT_GEMINI_API_KEY` is generated into
         * `build/` (also ignored) at assemble time. A blank value means "no built-in key", and the
         * settings screen's own key is then the only one — see
         * [com.hyteck.bmwf07launcher.ai.AiKey].
         */
        val localProps = rootProject.file("local.properties")
        val props = Properties()
        if (localProps.exists()) {
            localProps.inputStream().use { props.load(it) }
        }
        val geminiKey = props.getProperty("GEMINI_API_KEY", "").trim()
        buildConfigField(
            "String",
            "DEFAULT_GEMINI_API_KEY",
            "\"" + geminiKey.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        )
        // The build itself reports whether a built-in key exists, never the key.
        println("DEFAULT_GEMINI_API_KEY: " + (if (geminiKey.isBlank()) "not set" else "set (${geminiKey.length} chars)"))
    }

    /**
     * v4.0: two installations of the same launcher, because the virtual-display engine needs
     * platform privileges that an ordinary app cannot hold (see the CarCar analysis in README):
     *
     *  - `standard`  — no sharedUserId. Creates its trusted displays and injects touches through
     *                  Shizuku (adb shell identity), and falls back to the accessibility gesture
     *                  and the free-form engine. Installs on any phone/tablet, fold 8 included.
     *  - `systemuid` — `android:sharedUserId="android.uid.system"`, the way CarCar Launcher
     *                  ships. Direct DisplayManager / IWindowManager access. Only installs on a
     *                  unit whose ROM signs it with the platform key (the MEKEDE car unit).
     */
    flavorDimensions += "distribution"
    productFlavors {
        create("standard") {
            dimension = "distribution"
        }
        create("systemuid") {
            dimension = "distribution"
            // A separate application id, so both APKs can sit on the same unit without fighting
            // over one package (the sharedUid itself still requires the platform signature).
            applicationIdSuffix = ".systemuid"
            versionNameSuffix = "-systemuid"
        }
    }

    buildTypes {
        debug {
            if (rootProject.file("debug.keystore").exists()) {
                signingConfig = signingConfigs.getByName("localDebug")
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        // v5.8: the settings footer prints BuildConfig.VERSION_NAME instead of a typed v5.0.
        buildConfig = true
        // v3.4: Shizuku user service, so a shell-UID process can inject touch into the panes'
        // virtual displays (IShizukuControl.aidl).
        aidl = true
    }

    tasks.withType<Test>().configureEach {
        // The Robolectric runtime jar (android-all-instrumented) is fetched into the build
        // directory; the default location resolves to an unwritable "?" path here.
        systemProperty(
            "robolectric.dependency.dir",
            layout.buildDirectory.dir("robolectric").get().asFile.absolutePath
        )
        // /tmp on this machine is a 128 MB tmpfs, which is too small for the native runtime
        // extraction; keep the test's temp files beside the build output instead.
        systemProperty(
            "java.io.tmpdir",
            layout.buildDirectory.dir("test-tmp").get().asFile.absolutePath
        )
        val tmp = layout.buildDirectory.dir("test-tmp").get().asFile
        doFirst { tmp.mkdirs() }
        maxHeapSize = "2g"
    }

    testOptions {
        // The 2560×720 previews are rendered by real Android code (Robolectric's native
        // graphics, i.e. the framework's own Skia canvas) against the app's resources and fonts,
        // so a preview and the car screen are drawn by the same code path.
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        // sharedUserId is deprecated for new apps but is exactly what the platform-signed build
        // needs; CarCar Launcher ships the same way.
        disable += "SharedUidUsageByUid"
        // v5.29 — the AI holds no foreground service yet (the wake word is a later step), so the
        // microphone is used from the launcher's own activity and the warning about a missing
        // foreground service does not apply.
        disable += "ForegroundServicePermission"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // v3.4: Shizuku. The user service runs with the adb shell UID, which holds INJECT_EVENTS, so
    // it can hand touches to the two virtual displays (a normal app cannot).
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // Preview renderer (see app/src/test/.../PreviewRenderTest.kt). Test scope only — nothing of
    // this reaches the APK.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    // The native Skia runtime, pinned so the JVM test can draw real pixels.
    testRuntimeOnly("org.robolectric:nativeruntime-dist-compat:1.0.16")
}

/**
 * With two flavors Android Gradle Plugin no longer creates a single `lintDebug` task (the
 * candidates are `lintStandardDebug` and `lintSystemuidDebug`). This aggregate keeps the familiar
 * command working and lints both debug variants.
 */
tasks.register("lintDebug") {
    group = "verification"
    description = "Runs lint on every debug variant (standard and systemuid)."
    dependsOn("lintStandardDebug", "lintSystemuidDebug")
}
