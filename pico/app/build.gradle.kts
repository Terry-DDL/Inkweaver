import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

// The address of the design service in a release build: -PinkweaverAiUrl=https://... or INKWEAVER_AI_URL.
// Without one the release asks nobody. Debug builds always use the bridge of src/debug.
val aiUrl = providers.gradleProperty("inkweaverAiUrl").orElse(providers.environmentVariable("INKWEAVER_AI_URL"))
    .getOrElse("").trim().trimEnd('/')
require(aiUrl.isEmpty() || runCatching { URI(aiUrl) }.getOrNull().let {
    it != null && it.scheme == "https" && !it.host.isNullOrEmpty() && it.userInfo == null && it.query == null && it.fragment == null
}) { "inkweaverAiUrl must be a plain https:// address" }

// The owner's signing key stays outside the repository, for example in ~/.gradle/gradle.properties.
fun signing(name: String): String? = providers.gradleProperty("inkweaver$name").orNull
val storeFilePath = signing("StoreFile")

android {
    namespace = "dev.inkweaver.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.inkweaver.app"
        minSdk = 35
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // arm64 for the headset and the Mac emulator, x86_64 for the Windows emulator.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        if (storeFilePath != null) create("owner") {
            storeFile = file(storeFilePath)
            storePassword = signing("StorePassword")
            keyAlias = signing("KeyAlias")
            keyPassword = signing("KeyPassword")
        }
    }

    buildTypes {
        release {
            // Null leaves the release unsigned.
            signingConfig = signingConfigs.findByName("owner")
            resValue("string", "ai_bridge_url", "\"$aiUrl\"")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // The build for trying out (docs/release.md): the release code, not debuggable, so Android runs it at
        // full speed. The debug key installs it over the debug build; the design service is the local bridge.
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
            resValue("string", "ai_bridge_url", "\"http://127.0.0.1:8787\"")
        }
    }
    sourceSets.getByName("play").java.srcDir("src/release/java")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        // Test classes run beside each other, and the long ones also share their own loops among the cores.
        unitTests.all {
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 5)
            // tools/gate.sh measures many bodies and their worlds in one test.
            it.maxHeapSize = if (System.getenv("INKWEAVER_GATE") != null) "3g" else "2g"
            it.inputs.property("seed", System.getenv("INKWEAVER_GATE_SEED") ?: "")
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.spatial.bom))
    implementation(libs.spatial.core)
    implementation(libs.spatial.ui.platform)
    implementation(libs.spatial.ui.foundation)
    implementation(libs.spatial.ui.design)
    implementation(libs.spatial.ui.sense)
    implementation(libs.spatial.ui.tracking)
    debugImplementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    debugImplementation(libs.androidx.ui.tooling.preview)
}

configurations.all {
    resolutionStrategy {
        exclude("androidx.compose.ui", "ui")
        exclude("androidx.compose.ui", "ui-graphics")
        exclude("androidx.compose.ui", "ui-text")
        exclude("androidx.compose.foundation", "foundation")
    }
}
