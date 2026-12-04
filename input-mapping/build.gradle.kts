plugins {
    alias(libs.plugins.android.library)
}

// The controls engine (mytop-project/tracker#618 C3) is mytop-project/mytop-input's :mapping, pinned as the
// vendor/mytop-input submodule and compiled here the way :runtime-common compiles that repository's :pads. Pure Kotlin,
// no Android types, so the same source builds for Enginehost and Pythia. This module stays as the Android build of it
// (its consumers keep `project(":input-mapping")`), and the library's own tests run here against the pin, which is the
// parity check that droidtop's behaviour did not change when the code moved (mytop-project/tracker#208, #960).
android {
    namespace = "dev.droidtop.mapping"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        minSdk = 26
    }

    sourceSets {
        getByName("main") {
            kotlin.srcDir("../vendor/mytop-input/mapping/src/main/kotlin")
        }
        getByName("test") {
            kotlin.srcDir("../vendor/mytop-input/mapping/src/test/kotlin")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation(libs.junit)
}

// AGP 9 built-in Kotlin uses the same bytecode target as Java.
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
