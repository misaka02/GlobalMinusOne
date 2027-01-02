import java.io.File
import java.util.Properties
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeFeatureFlag
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.example.globalminusone"
    compileSdk = 37

    val localProps = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.isFile) f.inputStream().use(::load)
    }
    fun publicClientIdField(envKey: String, propKey: String, fallback: String): String {
        val raw = System.getenv(envKey)?.trim()?.takeIf { it.isNotEmpty() }
            ?: localProps.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallback
        val escaped = raw.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }

    val baseApplicationId = "com.example.globalminusone"
    val configuredAppIdSuffix = providers.gradleProperty("gmo.applicationIdSuffix").orNull?.trim().orEmpty()
    require(configuredAppIdSuffix.isEmpty() || Regex("^(\\.[a-z][a-z0-9_]*)+$").matches(configuredAppIdSuffix)) {
        "Invalid gmo.applicationIdSuffix='$configuredAppIdSuffix': must be empty or dot-prefixed lowercase segments (e.g. .dev)"
    }
    val resolvedApplicationId = baseApplicationId + configuredAppIdSuffix
    val appLabelSuffix = if (configuredAppIdSuffix.isNotEmpty()) {
        " " + configuredAppIdSuffix.trimStart('.').split('.').joinToString(" ") { seg ->
            seg.replaceFirstChar { ch -> ch.uppercase() }
        }
    } else {
        ""
    }

    defaultConfig {
        applicationId = resolvedApplicationId
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 205
        versionName = "3.0.2"
        resValue("string", "app_name", "全局负一屏$appLabelSuffix")
        resValue("string", "accessibility_service_label", "全局负一屏增强服务$appLabelSuffix")
        resValue("string", "tile_label", "全局负一屏$appLabelSuffix")
        resValue("string", "shortcut_settings_long", "打开全局负一屏设置$appLabelSuffix")
        resValue("string", "share_to_stash_label", "暂存到负一屏中转站$appLabelSuffix")
        resValue("string", "media_listener_label", "全局负一屏媒体信息读取$appLabelSuffix")
        buildConfigField(
            "String",
            "GITHUB_DEFAULT_CLIENT_ID",
            publicClientIdField("GMO_GITHUB_CLIENT_ID", "gmo.github.clientId", "Ov23liya2ArIiN0mycli")
        )
        buildConfigField(
            "String",
            "GDRIVE_DEFAULT_CLIENT_ID",
            publicClientIdField(
                "GMO_GDRIVE_CLIENT_ID",
                "gmo.gdrive.clientId",
                "86741780323-b78baqp88d60utuj19kpd3uqilca10ku.apps.googleusercontent.com"
            )
        )
    }

    androidResources {
        localeFilters += listOf("zh")
    }

    val releaseSigningProps = Properties().apply {
        val propFile = rootProject.file("release-signing.properties")
        if (propFile.isFile) propFile.inputStream().use(::load)
    }
    val signingStorePath = releaseSigningProps.getProperty("storeFile")
        ?: System.getenv("GMO_SIGNING_STORE_FILE")
    val signingStorePass = releaseSigningProps.getProperty("storePassword")
        ?: System.getenv("GMO_SIGNING_STORE_PASSWORD")
    val signingKeyAlias = releaseSigningProps.getProperty("keyAlias")
        ?: System.getenv("GMO_SIGNING_KEY_ALIAS")
    val signingKeyPass = releaseSigningProps.getProperty("keyPassword")
        ?: System.getenv("GMO_SIGNING_KEY_PASSWORD")
    val hasCustomReleaseSigning = !signingStorePath.isNullOrBlank() &&
        !signingStorePass.isNullOrBlank() &&
        !signingKeyAlias.isNullOrBlank() &&
        !signingKeyPass.isNullOrBlank()

    val compatibleDebugKeystore = System.getenv("GMO_COMPAT_DEBUG_KEYSTORE")
        ?.takeIf { it.isNotBlank() }
        ?.let(::File)
        ?.takeIf { it.isFile }

    signingConfigs {
        if (compatibleDebugKeystore != null) {
            getByName("debug") {
                storeFile = compatibleDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        if (hasCustomReleaseSigning) {
            create("release") {
                storeFile = File(signingStorePath!!).let {
                    if (it.isAbsolute) it else rootProject.file(signingStorePath)
                }
                storePassword = signingStorePass
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasCustomReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = false
        buildConfig = true
        resValues = true
        shaders = false
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/androidx/**/LICENSE.txt",
                "/META-INF/*.kotlin_module",
                "/META-INF/version-control-info.textproto",
                "/kotlin/**",
                "DebugProbesKt.bin"
            )
        }
    }
}

kotlin {
    jvmToolchain(17)
}

tasks.withType<KotlinCompile>().configureEach {
    if (name.contains("Release", ignoreCase = true)) {
        compilerOptions.freeCompilerArgs.addAll(
            "-Xno-param-assertions",
            "-Xno-call-assertions",
            "-Xno-receiver-assertions"
        )
    }
}

composeCompiler {
    includeSourceInformation = false
    includeTraceMarkers = false
    featureFlags.add(ComposeFeatureFlag.OptimizeNonSkippingGroups)
    if (providers.environmentVariable("GMO_COMPOSE_METRICS").orNull == "1" ||
        providers.gradleProperty("enableComposeCompilerReports").orNull == "true"
    ) {
        val outDir = layout.buildDirectory.dir("compose-metrics")
        reportsDestination.set(outDir)
        metricsDestination.set(outDir)
    }
}

// Keep the forked test JVM small alongside the in-process Kotlin compiler inside the guard.
tasks.withType<Test>().configureEach {
    minHeapSize = "32m"
    maxHeapSize = "256m"
    maxParallelForks = 1
    systemProperty("http.keepAlive", "false")
    jvmArgs("-XX:+UseSerialGC", "-XX:MaxMetaspaceSize=128m", "-XX:ReservedCodeCacheSize=64m", "-XX:ActiveProcessorCount=2")
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    // Offline-pinned Google RE2/J 1.8; provenance and license: third_party/re2j-1.8/.
    implementation(files("libs/re2j-1.8.jar"))
    // Compile-only Xposed API 82 ABI stub (provided at runtime by LSPosed; never packaged).
    compileOnly(files("libs/xposed-api-82-stub.jar"))
    testImplementation(files("libs/xposed-api-82-stub.jar"))

    // Pinned upstream sources/artifacts and reproducible local libsu build; see third_party/.
    implementation(fileTree("../third_party/shizuku-13.1.5") { include("*.aar") })
    implementation(fileTree("../third_party/libsu-6.0.0/local-build/output") { include("libsu-*-locally-built.aar") })

    // Core Android dependencies
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    // Arch Components & Serialization
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.savedstate.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.serialization.json)

    // Compose UI & Material3 (without bloated material-icons-extended)
    implementation(libs.androidx.compose.ui)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    // Tooling & Tests
    debugImplementation(libs.androidx.compose.ui.tooling)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
}
