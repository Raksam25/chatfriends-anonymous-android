import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    // Enable once google-services.json is added:
    // alias(libs.plugins.google.services)
    // alias(libs.plugins.firebase.crashlytics)
}

// Secrets (Supabase URL / anon key, map tile key) live in local.properties, never committed.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secret(key: String, default: String = ""): String =
    (localProps.getProperty(key) ?: System.getenv(key) ?: default)

// Release signing: all four values must be present (local.properties or environment / CI secrets).
// The keystore itself must never be committed. Without them the release build is left UNSIGNED,
// which Play will reject at upload; that is intentional for CI verification builds.
val releaseSigningKeys = listOf("RELEASE_STORE_FILE", "RELEASE_STORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD")
val hasReleaseSigning = releaseSigningKeys.all { secret(it).isNotBlank() }

android {
    namespace = "com.rakeshsamant.chatfriends"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rakeshsamant.chatfriends"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "SUPABASE_URL", "\"${secret("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${secret("SUPABASE_ANON_KEY")}\"")
        buildConfigField("String", "MAP_TILE_URL", "\"${secret("MAP_TILE_URL")}\"")
        // Dating needs a working age-verification provider (see supabase/README.md). Off until one is wired up.
        buildConfigField("boolean", "DATING_ENABLED", (secret("DATING_ENABLED", "false") == "true").toString())
        buildConfigField("String", "PRIVACY_POLICY_URL", "\"${secret("PRIVACY_POLICY_URL")}\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(secret("RELEASE_STORE_FILE"))
                storePassword = secret("RELEASE_STORE_PASSWORD")
                keyAlias = secret("RELEASE_KEY_ALIAS")
                keyPassword = secret("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
            // Ship native symbols so Play Console can symbolicate native crashes (MapLibre etc.).
            ndk { debugSymbolLevel = "SYMBOL_TABLE" }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    lint {
        // Release builds fail on lint errors; warnings stay visible but do not block.
        checkReleaseBuilds = true
        abortOnError = true
        warningsAsErrors = false
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric needs the merged resources/manifest to compose real screens on the JVM.
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

// Lifecycle 2.11+ needs compileSdk 37 / AGP 9.1, which this project is deliberately not on yet.
// Something in the dependency tree asks for it transitively; keep the whole atomic group on the
// version the catalog pins. Remove this once the project moves to AGP 9 / compileSdk 37.
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "androidx.lifecycle") useVersion(libs.versions.lifecycle.get())
    }
}

// Never ship a release build that was compiled without its backend configuration: an empty
// SUPABASE_URL builds fine and then fails for every user. CI verification builds pass placeholders.
// (A task rather than taskGraph.whenReady so it stays compatible with the configuration cache.)
val missingReleaseConfig = listOf("SUPABASE_URL", "SUPABASE_ANON_KEY", "MAP_TILE_URL", "PRIVACY_POLICY_URL").filter { secret(it).isBlank() }
val verifyReleaseConfig by tasks.registering {
    val missing = missingReleaseConfig
    val signed = hasReleaseSigning
    val keys = releaseSigningKeys
    doLast {
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Release build is missing required configuration: ${missing.joinToString()}. " +
                    "Set them in local.properties or the environment.",
            )
        }
        if (!signed) {
            logger.warn("WARNING: no release signing config (${keys.joinToString()}); the artifact will be UNSIGNED and cannot be uploaded to Play.")
        }
    }
}
tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }
    .configureEach { dependsOn(verifyReleaseConfig) }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    implementation(libs.coil.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.datastore.preferences)

    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.auth)
    implementation(libs.supabase.realtime)
    implementation(libs.supabase.storage)
    implementation(libs.supabase.functions)
    implementation(libs.ktor.client.android)

    implementation(libs.play.services.location)
    implementation(libs.maplibre)

    implementation(libs.accompanist.permissions)

    // Firebase — enable with the google-services plugin once google-services.json exists:
    // implementation(platform(libs.firebase.bom))
    // implementation(libs.firebase.messaging)
    // implementation(libs.firebase.crashlytics)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
}
