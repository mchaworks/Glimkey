plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "dev.pillboard.keyboard"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.glimkey.keyboard"
        minSdk = 26
        targetSdk = 35
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = System.getenv("APP_VERSION") ?: "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // fixed key committed in the repo: every CI build is signed the same, so new builds update the old one instead of "conflicting"
    signingConfigs {
        create("glimkey") {
            storeFile = file("glimkey.jks")
            // the public key above is the fallback so existing installs keep updating; set GLIMKEY_KS_PASS / GLIMKEY_KEY_PASS
            // (CI secrets) together with a private keystore to stop anyone else from signing a "Glimkey update"
            storePassword = System.getenv("GLIMKEY_KS_PASS") ?: "glimkey"
            keyAlias = "glimkey"
            keyPassword = System.getenv("GLIMKEY_KEY_PASS") ?: "glimkey"
        }
    }
    buildTypes {
        // same code as debug, but not debuggable: ART optimises it fully, so the keyboard runs smoother and lighter
        release {
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("glimkey")
        }
    }
    lint { checkReleaseBuilds = false }
}
dependencies {
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")        // opening: system icon-grow + our logo flight into the header capsule
    implementation("com.github.QWEA0:liquidglass:v2.0.11")
}
