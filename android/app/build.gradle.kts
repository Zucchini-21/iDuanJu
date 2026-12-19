plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Android 5.0 (API 21): every bundled library and native .so declares minSdk 21 or lower.
val MIN_SDK_VERSION = 21

android {
    // Local color-bar fixture is Debug-only; no sample media is added to a Release artifact.
    sourceSets.getByName("debug").assets.srcDir("../../STVTests/Fixtures")
    // Exact user collection supplied locally for native QA, never bundled in a release APK.
    sourceSets.getByName("androidTest").assets.srcDir(layout.buildDirectory.dir("generated/novel-qa-assets"))
    sourceSets.getByName("androidTest").assets.srcDir("../../STVTests/Fixtures")

    namespace = "app.iduanju"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.iduanju"
        minSdk = MIN_SDK_VERSION
        targetSdk = 35
        versionCode = 136
        versionName = "1.0.36-android"
        ndk { abiFilters += listOf("arm64-v8a") }
        // Never offer official-package updates to either isolated QA package.
        buildConfigField(
            "boolean",
            "IDJ_ISOLATED_QA",
            (providers.gradleProperty("idjIsolatedQa").orNull in listOf("true", "mac")).toString(),
        )
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    val localKeystore = rootProject.file("../local-plugins/iduanju-local.jks")
    val envKeystore = System.getenv("ANDROID_KEYSTORE_PATH")
    val hasDistributionKeystore = !envKeystore.isNullOrBlank() || localKeystore.isFile
    signingConfigs {
        create("distribution") {
            if (!envKeystore.isNullOrBlank()) {
                storeFile = file(envKeystore)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = "iduanju"
                keyPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            } else if (localKeystore.isFile) {
                storeFile = localKeystore
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: "iduanju-local-sign"
                keyAlias = "iduanju"
                keyPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: "iduanju-local-sign"
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (hasDistributionKeystore) "distribution" else "debug")
            when (providers.gradleProperty("idjIsolatedQa").orNull) {
                "true" -> {
                    // Fail closed: a QA upgrade must use the fixed CI key, never a debug/local fallback.
                    require(!envKeystore.isNullOrBlank() && file(envKeystore).isFile) {
                        "Isolated release QA requires ANDROID_KEYSTORE_PATH pointing to the fixed QA keystore"
                    }
                    require(!System.getenv("ANDROID_KEYSTORE_PASSWORD").isNullOrBlank()) {
                        "Isolated release QA requires ANDROID_KEYSTORE_PASSWORD"
                    }
                    applicationIdSuffix = ".legadoport"
                }
                "mac" -> applicationIdSuffix = ".legadoportmac"
            }
        }
        debug {
            // Opt-in parallel QA install; never re-sign/uninstall or overwrite the owner's existing app.
            when (providers.gradleProperty("idjIsolatedQa").orNull) {
                "true" -> applicationIdSuffix = ".legadoport"
                "mac" -> applicationIdSuffix = ".legadoportmac" // separate local signer; preserve existing QA/user apps
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Android 5.x lacks java.time / java.nio.file / collection default methods; D8 rewrites them (see desugar_jdk_libs_nio).
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true; compose = true }
    lint {
        // lifecycle 2.9.x lint detector crashes under AGP 8.7.3 Kotlin Analysis API
        disable += "NullSafeMutableLiveData"
        // minSdk 21 起 lintVital 对工程自带的 org.json 报 DuplicatePlatformClasses（APK 内的类优先于平台，运行时无影响），
        // 连同两条已在版本判断之后的常量内联警告一起记入基线；新增的问题仍会报出
        baseline = file("lint-baseline.xml")
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    // 推荐插件: the same .idjplugin bundles the iOS app ships (STV/Resources/Plugins), copied at build time
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/idj-assets"))
}
composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_compiler_config.conf"))
}
val copyBundledPlugins by tasks.registering {
    val srcDir = rootProject.file("../STV/Resources/Plugins")
    val outDir = layout.buildDirectory.dir("generated/idj-assets/plugins")
    outputs.dir(outDir)
    doLast {
        val dst = outDir.get().asFile
        dst.deleteRecursively()
        val files = srcDir.takeIf { it.isDirectory }?.listFiles { f -> f.isFile && f.name.endsWith(".idjplugin") }.orEmpty()
        if (files.isNotEmpty()) {
            dst.mkdirs()
            files.forEach { it.copyTo(dst.resolve(it.name), overwrite = true) }
        }
    }
}
val copySharedLicenses by tasks.registering(Sync::class) {
    from(rootProject.file("../STV/Resources/Licenses")) { include("HGCurrentPlayer-*", "Rhino-*", "legado-E-*", "FFmpeg-LGPL-2.1.txt") }
    into(layout.buildDirectory.dir("generated/idj-assets/licenses"))
}
tasks.named("preBuild") { dependsOn(copyBundledPlugins, copySharedLicenses) }
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui:1.9.4")
    implementation("androidx.compose.foundation:foundation:1.9.4")
    implementation("androidx.compose.animation:animation:1.9.4")
    implementation("androidx.compose.runtime:runtime:1.9.4")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    // Additional stream formats for live/M3U & video plugins: DASH / SmoothStreaming / RTSP / RTMP
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:1.5.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.5.1")
    implementation("androidx.media3:media3-datasource-rtmp:1.5.1")
    // OkHttp (HTTP/2) for player requests: some CDNs behind Cloudflare 403 HttpURLConnection (HTTP/1.1 only)
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    // Haze (Apache-2.0): backdrop blur for sticky bars/sheets
    implementation("dev.chrisbanes.haze:haze:1.5.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("wang.harlon.quickjs:wrapper-android:3.2.3")
    // JSON serialization for backup snapshots
    implementation("com.google.code.gson:gson:2.11.0")
    // Android TV 正式端（app.iduanju.ui.tv）：tv-material 1.0.x 与 Compose BOM 2024.12.01（Compose 1.7.6）兼容
    implementation("androidx.tv:tv-material:1.0.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}

// Same self-owned Legado port fixtures used by core JVM and iOS tests.
android.sourceSets.getByName("androidTest").assets.srcDir("../../shared/legado-port")
