import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.earix"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.earix.music"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-dev"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            // Extractor forks ship overlapping licence and metadata files;
            // none of them are needed at runtime.
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE",
                "/META-INF/LICENSE.txt",
                "/META-INF/LICENSE.md",
                "/META-INF/NOTICE",
                "/META-INF/NOTICE.txt",
                "/META-INF/NOTICE.md",
                "/META-INF/INDEX.LIST",
                "/META-INF/*.kotlin_module",
                "/META-INF/versions/**",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/*.kotlin_module",
                "META-INF/DEPENDENCIES",
            )
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// ---------------------------------------------------------------------------
// Home wallpaper assembly
// The supplied artwork is committed as base64 parts (artwork/earix_home_background
// .webp.b64.001-004) because binary commits are not possible from the workspace
// that produced it. This task rebuilds the drawable into the resource tree before
// every build, so the APK always carries the real image.
// ---------------------------------------------------------------------------
val homeWallpaperPartsDir = rootProject.file("../artwork")
val homeWallpaperDrawable = file("src/main/res/drawable-nodpi/earix_home_background.webp")

tasks.register("assembleHomeWallpaper") {
    description = "Rebuild earix_home_background.webp from its committed base64 parts."
    val parts = (homeWallpaperPartsDir.listFiles { f ->
        f.name.startsWith("earix_home_background.webp.b64.")
    })?.sortedBy { it.name }.orEmpty()
    inputs.files(parts)
    outputs.file(homeWallpaperDrawable)
    doLast {
        require(parts.size == 4) { "expected 4 wallpaper parts in artwork/, found " + parts.size }
        val encoded = parts.joinToString(separator = "") { it.readText().trim() }
        val bytes = Base64.getDecoder().decode(encoded)
        homeWallpaperDrawable.parentFile?.mkdirs()
        homeWallpaperDrawable.writeBytes(bytes)
        logger.lifecycle("assembleHomeWallpaper: wrote " + bytes.size + " bytes")
    }
}

// not `tasks.named("preBuild")`: AGP creates that task after evaluation.
tasks.matching {
    it.name == "preBuild" || (it.name.startsWith("merge") && it.name.endsWith("Resources"))
}.configureEach { dependsOn("assembleHomeWallpaper") }

dependencies {
    val media3 = "1.5.0"
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")

    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-datasource:$media3")
    // PlayerView for the brand intro clip.
    implementation("androidx.media3:media3-ui:$media3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Rust core (UniFFI). JNA is the only runtime dependency of the bindings.
    implementation("net.java.dev.jna:jna:5.14.0@aar")

    // YouTube Music catalogue + the three extraction tiers.
    implementation("com.github.maxrave-dev:PipePipeExtractor:f8982ca9e7")
    implementation("com.github.maxrave-dev:BravePipeExtractor:0fcaf19ecc")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.2")

    testImplementation("junit:junit:4.13.2")
}
