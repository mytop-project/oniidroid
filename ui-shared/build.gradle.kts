plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// The Compose pieces every droidtop surface draws alike (docs/SPEC.md 7k,
// "Notices"; mytop-project/tracker#485): the notice card and its palette. Gaming,
// Desktop, the companion and Standard (whose forked Launcher3 settings are
// Preference rows, through a ComposeView this module builds) all draw these,
// so none of them depends on another shell for them.
// The shared Gaming module's folder (settings.gradle.kts mounts it as :shell-gamepad; vendor/mytop-ui/gaming-ui unless
// -PgamingUiDir names another checkout).
val gamingUi: File = project(":shell-gamepad").projectDir

android {
    namespace = "dev.droidtop.ui.shared"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        minSdk = 26
    }

    sourceSets.getByName("main") {
        // Pinned shared source, like notices and trust in :runtime-common. JobLook is compiled by :runtime-common;
        // these two roots contain only the pure Compose components.
        kotlin.srcDir("../vendor/mytop-ui/components/src/commonMain/kotlin/dev/droidtop/shell")
        kotlin.srcDir("../vendor/mytop-ui/components/src/commonMain/kotlin/dev/droidtop/ui")
        // What a Gaming host hands the shared shell: its launcher and its library streams (dev.mytop.gaming).
        kotlin.srcDir("../vendor/mytop-ui/components/src/commonMain/kotlin/dev/mytop")
        // Devices, the paired-devices and pairing screen Pythia draws too (mytop-ui API.md "Devices", PRD-049,
        // mytop-project/tracker#1000, #1015). Its own source set in mytop-ui, so a JVM-only program doesn't compile it.
        kotlin.srcDir("../vendor/mytop-ui/components/src/devicesMain/kotlin")
        // The answer every Gaming host call gives (mytop-ui contract), which the shared shell's GamingHost speaks.
        kotlin.srcDir("../vendor/mytop-ui/contract/kotlin/src/commonMain/kotlin")
        // The Android adapters are the shared Gaming module's android-support (gaming-ui/README.md: ":ui-shared
        // compiles android-support/src/main/kotlin"), from the same checkout :shell-gamepad is mounted from.
        kotlin.srcDir(gamingUi.resolve("android-support/src/main/kotlin"))
        res.srcDir(gamingUi.resolve("android-support/src/main/res"))
    }
    sourceSets.getByName("test") {
        kotlin.srcDir(gamingUi.resolve("android-support/src/test/kotlin"))
    }

    buildFeatures {
        compose = true
    }

    // The semantics tests run under Robolectric, as :display's do.
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // The Notice model and NoticeColors live there, next to the theme mapping they derive from.
    api(project(":runtime-common"))
    // The text-entry slab (Slab, SlabView) that TextEntry hosts (docs/SPEC.md 4c, mytop-project/tracker#485 S7).
    api(project(":input-keyboard"))
    implementation(libs.androidx.core.ktx)
    // The contract's answers are JSON (the library only; no serialization plugin, as in mytop-ui).
    implementation(libs.kotlinx.serialization.json)
    // The design tokens and the theme palette (docs/SPEC.md, mytop-project/tracker#827 F1b): GamingTheme holds the palette
    // for its host's lifecycle.
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // The component set (mytop-project/tracker#827 F1b part 3): PadFocusHolder places the focus again on a return to its
    // window, and a catalog row's picture (CatalogGlyph) is drawn by the image loader, as it was in :shell-gamepad.
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.coil.compose)
    // StatusViews hosts the status readout in a window with no activity (Standard's taskbar, mytop-project/tracker#701): it
    // gives the ComposeView its own lifecycle and saved state, as InGameOverlays does in :app.
    implementation(libs.savedstate)
    implementation(libs.savedstate.ktx)
    // The settings renderer (mytop-project/tracker#827 F1b part 4): CatalogNavigator takes Back through the activity's back
    // dispatcher and opens Android's folder and document pickers, as it did in :shell-gamepad.
    implementation(libs.androidx.activity.compose)
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    // The three tone glyphs (circle i, triangle !, octagon !): Material Symbols, as the settings glyphs are.
    implementation(libs.androidx.compose.material.icons.extended)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}

// A failing check over the bundled themes names the theme and scheme in its message; print it in the CI log,
// where the HTML report is out of reach.
tasks.withType<Test>().configureEach {
    // NoticeThemesTest reads the bundled themes from the shared Gaming module's assets.
    systemProperty("gaming.ui.dir", gamingUi.absolutePath)
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// AGP 9 built-in Kotlin uses the same bytecode target as Java.
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
