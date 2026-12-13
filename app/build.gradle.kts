import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.aboutlibraries.android)
}

// Release signing credentials: CI supplies them as env vars, local builds read
// them from local.properties (gitignored). Env wins so CI never picks up a
// stray local file.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// True when this Gradle invocation builds an Android App Bundle (bundleRelease / bundleDebug).
val isBundleBuild: Boolean = gradle.startParameter.taskNames.any {
    it.substringAfterLast(':').startsWith("bundle", ignoreCase = true)
}

fun signingCredential(envName: String, propName: String): String? =
    System.getenv(envName) ?: localProps.getProperty(propName)

android {
    namespace = "com.jodx.videomusic"
    compileSdk = 37

    // developer/ holds About.kt and the developer logo, easy to edit.
    sourceSets {
        getByName("main") {
            java.srcDir("../developer")
            kotlin.srcDir("../developer")
            assets.srcDir("../developer/logo")
        }
    }

    defaultConfig {
        applicationId = "com.jodx.videomusic.app"
        // Android 8.0. Anything below 33 only works because core library
        // desugaring is enabled below - NewPipe Extractor calls Java 10/11
        // methods (URLEncoder.encode(String, Charset) and friends) that the
        // platform did not gain until API 33.
        minSdk = 26
        targetSdk = 36
        versionCode = 73
        versionName = "1.73"
        manifestPlaceholders["appLabel"] = "@string/app_name"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    androidResources {
        // Keep transitive libraries from packaging every translation they
        // publish. JODX exposes exactly these locales in locales_config.xml;
        // unsupported library-only locales otherwise inflate resources.arsc
        // and can make Android imply that the whole app supports them.
        localeFilters += listOf(
            "en",
            "pt-rBR",
            "es",
            "fr",
            "de",
            "it",
            "nl",
            "sv",
            "cs",
            "ro",
            "el",
            "ru",
            "uk",
            "pl",
            "tr",
            "ar",
            "he",
            "fa",
            "hi",
            "th",
            "vi",
            "id",
            "ja",
            "ko",
            "zh-rCN",
            "zh-rTW",
        )
    }

    splits {
        abi {
            // ABI splits make several APKs per build. That is fine for assemble*, but an
            // Android App Bundle (bundleRelease) does its own per-ABI split, and AGP aborts
            // with "Multiple shrunk-resources files found ... disable building multiple APKs
            // when building an Android app bundle". So splits are off for bundle builds only.
            isEnable = !isBundleBuild
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }
    signingConfigs {
        // THE SIGNING KEY MUST NEVER CHANGE. Same keystore, same alias, same applicationId on every
        // release, or Android refuses to install the update over an existing install (the only way
        // out is uninstalling, which wipes the user's data). See CLAUDE.md invariant 12.
        // FIXED SIGNING KEY - DO NOT CHANGE (see SIGNING-DO-NOT-CHANGE.txt).
        //
        // SECURITY: credentials are never hardcoded here. CI supplies them as env vars
        // (JODX_KEYSTORE_PASSWORD / JODX_KEY_ALIAS / JODX_KEY_PASSWORD) and local builds
        // read them from a gitignored local.properties (see local.properties.example).
        // The keystore file itself (keystore/jodx.keystore) is also gitignored and is
        // never committed to this repository.
        create("release") {
            storeFile = file("${project.rootDir}/keystore/jodx.keystore")
            // Same env var names the CI workflow (.github/workflows/build.yml) already
            // exports as GitHub Secrets, so this works unchanged in CI and locally.
            storePassword = signingCredential("KEYSTORE_PASSWORD", "keystore.storePassword")
            keyAlias = signingCredential("KEY_ALIAS", "keystore.keyAlias") ?: "jodx"
            keyPassword = signingCredential("KEY_PASSWORD", "keystore.keyPassword")
        }
    }

    buildTypes {
        debug {
            // Same package (com.jodx.videomusic) and same name (JODX) as the
            // release build, so a debug install replaces the release app
            // instead of sitting beside it.
            //
            // Debug is built exactly like release, so everything that only works
            // or only runs in release (R8 shrinking and optimising, resource
            // shrinking, non-debuggable ART with the baseline profile, the
            // BuildConfig.DEBUG == false paths) works the same here. The release
            // key signs it when the signing credentials are present, so it also
            // updates over a release install; without them it falls back to the
            // standard debug key and still builds.
            // Same fixed key as release, so both install over each other.
            signingConfig = signingConfigs.getByName("release")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        // Load-bearing below API 33, not a nice-to-have. NewPipe Extractor
        // compiles against Java 10/11 library APIs that Android only shipped in
        // API 33 - java.net.URLEncoder.encode(String, Charset),
        // URLDecoder.decode(String, Charset) and
        // Collectors.toUnmodifiableList(). D8's built-in backports do not cover
        // those three, so without this every search throws NoSuchMethodError.
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            // Protobuf ships its schema sources for tooling; the generated
            // runtime messages in the APK do not read them.
            excludes += "/google/protobuf/*.proto"
        }
    }

    testOptions {
        unitTests {
            // android.util.Log is a stub in JVM unit tests and throws
            // "not mocked" on every call, so anything that logs through KLog -
            // which is most of data/ - could not be unit tested at all. Return
            // defaults instead of throwing.
            isReturnDefaultValues = true
        }
    }

}

androidComponents {
    onVariants(selector().all()) { variant ->
        // Direct-distribution APKs are the product here, so compress their DEX
        // payload instead of using AGP's minSdk-28+ mmap-oriented default.
        // Debug now matches release, so it gets the same DEX packaging.
        variant.packaging.dex.useLegacyPackaging.set(true)
    }
}

// AGP 9 removed the android.kotlinOptions {} block; Kotlin compiler settings live here now.
// The two opt-ins are load-bearing: the M3 Expressive APIs used across the UI layer
// (MaterialShapes, LoadingIndicator) are still experimental and will not compile without them.
kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api"
        )
    }
}

// Build info available via BuildConfig
android.defaultConfig.apply {
    // The repo whose latest GitHub release the update screen compares against. Set
    // GITHUB_REPO in local.properties or the environment to your own "user/repo";
    // without it the checker would look at upstream's releases instead of yours.
    run {
        val repoProps = Properties()
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { repoProps.load(it) }
        val repo = repoProps.getProperty("GITHUB_REPO") ?: System.getenv("GITHUB_REPO") ?: "ivorisnoob/Koda"
        buildConfigField("String", "GITHUB_REPO", "\"$repo\"")
    }
    buildConfigField("String", "GITHUB_USERNAME", "\"ivorisnoob\"")
    // Discord application used for the in-app Discord login (same one Meld uses).
    buildConfigField("Long", "DISCORD_APP_ID", "1447278780795064401L")
    // Last.fm application keys, read like Meld does: local.properties or the
    // environment (CI secrets). Empty means "ask the user for their own".
    run {
        val props = Properties()
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { stream -> props.load(stream) }
        val lastFmKey = props.getProperty("LASTFM_API_KEY") ?: System.getenv("LASTFM_API_KEY") ?: ""
        val lastFmSecret = props.getProperty("LASTFM_SECRET") ?: System.getenv("LASTFM_SECRET") ?: ""
        buildConfigField("String", "LASTFM_API_KEY", "\"$lastFmKey\"")
        buildConfigField("String", "LASTFM_SECRET", "\"$lastFmSecret\"")
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    // Real backdrop liquid glass (blur + lens refraction of the content behind).
    implementation(libs.kyant.backdrop)
    // HCT scheme generation; UI remains Compose Material 3 Expressive.
    implementation(libs.material.color.utilities)
    implementation(libs.androidx.media3.exoplayer)
    // DefaultMediaSourceFactory loads DashMediaSource / HlsMediaSource
    // reflectively and throws "Module missing for content type" without these.
    // Load-bearing: the NewPipe stream fallback returns a DASH manifest for
    // some videos and an HLS URL for every live stream, so a video player
    // without them dead-ends on "Source error" for exactly those.
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.session)
    // The GL pipeline behind ExoPlayer.setVideoEffects, which the opt-in
    // frame interpolation runs in. ExoPlayer finds it reflectively.
    implementation(libs.androidx.media3.effect)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.coil.compose)
    // The home screen widget. Compose-shaped (Glance), which is why the
    // widget can share the app's design language without RemoteViews XML.
    implementation(libs.androidx.glance.appwidget)
    // Bridges a Material 3 ColorScheme into Glance, so the widgets follow the
    // palette chosen in Settings instead of raw system dynamic color.
    implementation(libs.androidx.glance.material3)
    // The background upload check over the local subscriptions feed.
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.aboutlibraries.compose.m3)
    implementation(libs.androidx.graphics.shapes)
    implementation(libs.androidx.ui.text.google.fonts)
    implementation(libs.androidx.palette)

    // YouTube Music Integration
    implementation(libs.newpipe.extractor) {
        // NewPipe calls Rhino's core API directly; its optional javax.script
        // adapter has no call sites in either the extractor or JODX.
        exclude(group = "org.mozilla", module = "rhino-engine")
    }
    implementation(libs.okhttp)
    // Spotify integration (ported from Meld) talks to Spotify through Ktor.
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.kotlinx.coroutines.guava)
    // Local files may carry lyrics in ID3, Vorbis/FLAC, MP4 and other tag
    // formats. Keep that container-specific parsing out of the player.
    implementation(libs.jaudiotagger)

    testImplementation(libs.junit)
    testImplementation(libs.mockito.core)
    // A real org.json on the unit-test classpath, shadowing the Android stub.
    // `isReturnDefaultValues` makes every stubbed android.jar method return a
    // default rather than throw, which is what lets KLog run in JVM tests - but
    // org.json is stubbed the same way, so JSONObject/JSONArray silently parse
    // to nothing. Any parser in data/ is untestable without this.
    testImplementation(libs.json.unit.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
