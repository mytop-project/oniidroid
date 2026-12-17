plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.droidtop.net"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 26 }
    buildFeatures { buildConfig = true }
    val revision = System.getenv("VERSION_REVISION") ?: "0"
    defaultConfig { buildConfigField("String", "VERSION_NAME", "\"0.2.0-dev.$revision\"") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets {
        getByName("main") {
            // droidtop's native library for both ABIs (docs/SPEC.md 7o): native/, over the shared
            // libraries, built by build-scripts/build-agent-lib.sh.
            jniLibs.srcDir("agent/jniLibs")
            // How a browser check is recognised and what passing one earns, shared with Enginehost (vendor/mytop-net,
            // docs/SPEC.md 12a, mytop-project/tracker#751): here and not in :runtime-common, which depends on this module.
            kotlin.srcDir("../vendor/mytop-net/sitecheck/src/main/kotlin")
            // The GitHub client droidtop and Enginehost share (vendor/mytop-net :net, mytop-project/tracker#194): GitHubAuth, which
            // decides per hop where the person's token may go, is that module's; dev.droidtop.net.GitHubAuth calls it.
            kotlin.srcDir("../vendor/mytop-net/net/src/main/kotlin")
        }
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines)
    // The download engine (docs/SPEC.md 12a), built from source: mytop-project/mytop-android, a submodule. It carries
    // mytop-downloads's neutral types too (the job model, the request and status types), so they reach every module that
    // depends on this one, and no other module compiles that library's sources.
    api(project(":aria2-engine"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    // org.json is a throwing stub in android.jar; the KDE Connect reply parsers' tests need the real one.
    testImplementation(libs.json.v20240303)
    testImplementation(libs.kotlinx.coroutines.test)
}

// AGP 9 built-in Kotlin uses the same bytecode target as Java.
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
