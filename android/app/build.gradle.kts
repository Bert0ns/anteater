import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.baselineprofile)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.ktlint)
}

// Release and benchmark builds (or debug builds with -PgitVersion) take the latest release tag:
// "3.0.0", then "3.0.0-12-g687d204" after it, "-dirty" with local edits. Debug builds default to
// "dev" so edits and commits don't invalidate the configuration cache or manifest/test caches.
// Without git or the tags (a shallow checkout, a source archive) the build falls back to 0.1.0.
// sh keeps a missing git from failing the build: Gradle can't catch a process that does not start.
val gitVersionName: Provider<String> =
    providers
        .exec {
            commandLine("sh", "-c", "git describe --tags --match 'v*' --dirty 2>/dev/null || true")
        }.standardOutput.asText
        .map {
            it.trim().removePrefix("v").ifEmpty { "0.1.0" }
        }
val explicitVersionName: Provider<String> = providers.gradleProperty("versionName")
val useGitVersionOnDebug: Boolean = providers.gradleProperty("gitVersion").isPresent

android {
    namespace = "io.github.bert0ns.anteater"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.bert0ns.anteater"
        // -PapplicationIdSuffix=.heiccheck installs beside the app on the phone, for the device tests run by hand.
        applicationIdSuffix = providers.gradleProperty("applicationIdSuffix").orNull
        minSdk = 30 // Android 11: scoped storage rules and MANAGE_EXTERNAL_STORAGE (design §4, §9)
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The release workflow sets both from the version it publishes.
        versionCode = providers.gradleProperty("versionCode").orNull?.toInt() ?: 1
        versionName = explicitVersionName.orNull ?: "dev"
        // ONNX Runtime ships a 35 MB native library per ABI: only phones' is kept.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        // The release key, which the release workflow writes from repository secrets. Without it a
        // release build comes out unsigned, and Android refuses to install it.
        providers.environmentVariable("ANTEATER_KEYSTORE").orNull?.let { keystore ->
            create("release") {
                storeFile = file(keystore)
                storePassword = providers.environmentVariable("ANTEATER_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ANTEATER_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ANTEATER_KEYSTORE_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
        // The release build for measuring, installable without the release key (android/README.md). Its manifest adds profileable.
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // ProfileSeedTest runs the seed on the JVM. Only debug has unit tests, and no build for users has this folder.
    sourceSets.getByName("test").kotlin.directories += "src/nonMinifiedRelease/kotlin"
    // VideoMetadataDeviceTest reads the golden videos with the phone's parsers, which Robolectric lacks.
    sourceSets.getByName("androidTest").assets.directories += "../../fixtures/videos"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // Android 13 and later lists English and Italian under Apps, Anteater, Language.
    androidResources {
        generateLocaleConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true // Robolectric
        unitTests.all {
            // Robolectric reaches into FileDescriptor on SDK 37
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
            it.maxHeapSize = "1536m"
            it.maxParallelForks =
                providers
                    .gradleProperty("testForks")
                    .map(String::toInt)
                    .orElse((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4))
                    .get()
            // -PreadmeScreenshots makes ReadmeScreenshots write docs/screenshots and site/screenshots/{en,it} (android/README.md).
            if (providers.gradleProperty("readmeScreenshots").isPresent) {
                it.systemProperty(
                    "anteater.screenshots.dirs",
                    "${rootProject.file("../docs/screenshots").path},${rootProject.file("../site/screenshots/en").path}",
                )
                it.systemProperty("anteater.screenshots.it.dirs", rootProject.file("../site/screenshots/it").path)
                it.systemProperty("anteater.samples.dir", rootProject.file("../site/src/assets/samples").path)
                it.outputs.upToDateWhen { false }
            } else {
                it.exclude("**/ReadmeScreenshots*")
            }
            // -PuiGallery makes UiGallery write its images and index.md to /tmp/anteater-ui-gallery, or to the folder
            // given as -PuiGallery=<folder> (android/README.md).
            val gallery = providers.gradleProperty("uiGallery")
            if (gallery.isPresent) {
                it.systemProperty("anteater.gallery.dir", gallery.get().ifBlank { "/tmp/anteater-ui-gallery" })
                it.outputs.upToDateWhen { false }
            } else {
                it.exclude("**/UiGallery*")
            }
        }
    }

    lint {
        ignoreTestSources = true
        warningsAsErrors = true
        abortOnError = true
        // They say a newer release came out, which changes by the day, not with the code.
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
        // Anteater is for phones, so the APK leaves out ChromeOS's x86_64 (abiFilters above).
        disable += "ChromeOsAbiSupport"
        // A string without its Italian version fails the build (AGENTS.md).
        error += "MissingTranslation"
        // These only read XML layouts and View code, so they catch nothing in the Compose screens (the
        // Compose semantics tests do that). They are on in case a layout or a View ever appears.
        enable += setOf("ContentDescription", "LabelFor", "ClickableViewAccessibility", "KeyboardInaccessibleWidget", "SpUsage")
    }
}

// -PcomposeReports writes the Compose compiler's stability reports and metrics under
// app/build/compose_compiler, which android/README.md explains how to read.
if (providers.gradleProperty("composeReports").isPresent) {
    composeCompiler {
        reportsDestination = layout.buildDirectory.dir("compose_compiler")
        metricsDestination = layout.buildDirectory.dir("compose_compiler")
    }
}

// Pinned, so a plugin update cannot change the rules.
ktlint {
    version.set("1.5.0")
}

room {
    schemaDirectory("$projectDir/schemas")
}

// Generating needs a phone, so no build ever does it. The profile is committed (android/README.md).
baselineProfile {
    automaticGenerationDuringBuild = false
}

/** Downloads pinned files and checks their SHA-256, as lab/src/anteater_lab/models.py does. */
@CacheableTask
abstract class DownloadModel : DefaultTask() {
    /** File name to "url sha256". */
    @get:Input
    abstract val files: MapProperty<String, String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun download() {
        for ((name, source) in files.get()) {
            val (url, sha256) = source.split(" ")
            val target = outputDirectory.file(name).get().asFile
            if (target.exists() && sha256(target) == sha256) continue
            target.parentFile.mkdirs()
            val partial = File(target.path + ".part")
            URI(url).toURL().openStream().use { input -> partial.outputStream().use(input::copyTo) }
            check(sha256(partial) == sha256) { "$url: SHA-256 mismatch" }
            partial.renameTo(target)
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

@CacheableTask
abstract class CopyFiles : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val inputFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun copy() {
        outputDirectory.get().asFile.run {
            deleteRecursively()
            mkdirs()
        } // a renamed input must not leave its old copy in the APK
        for (file in inputFiles) file.copyTo(outputDirectory.file(file.name).get().asFile, overwrite = true)
    }
}

// Ships prompt embeddings generated in the lab, without committing them here.
val copyPromptEmbeddings = tasks.register<CopyFiles>("copyPromptEmbeddings") {
    inputFiles.from(rootProject.file("../lab/src/anteater_lab/prompt_embeddings.json"))
    outputDirectory.set(layout.buildDirectory.dir("generated/prompts"))
}

// The YuNet face detector with its license, which the lab already commits (230 KB): the app runs
// the same file.
val copyYuNet = tasks.register<CopyFiles>("copyYuNet") {
    inputFiles.from(
        rootProject.file("../lab/src/anteater_lab/assets/face_detection_yunet_2023mar.onnx"),
        rootProject.file("../lab/src/anteater_lab/assets/LICENSE.yunet"),
    )
    outputDirectory.set(layout.buildDirectory.dir("generated/yunet"))
}

// The MobileCLIP2-S0 image encoder, from the same revision and with the same SHA-256 as
// lab/src/anteater_lab/mobileclip.py, with its license. Packed in the APK, never committed.
val downloadMobileClip = tasks.register<DownloadModel>("downloadMobileClip") {
    files.put(
        "mobileclip2_s0/vision_model.onnx",
        "https://huggingface.co/plhery/mobileclip2-onnx/resolve/ba95759a5bdbaca53e9111e2550a76ec09c8fd9e/onnx/s0/vision_model.onnx " +
            "13d20ebfa8a8f63890eb2727fe4dc63009ff970f43e0f7d9d2ed999659f70c8a",
    )
    files.put(
        "mobileclip2_s0/LICENSE",
        "https://huggingface.co/apple/MobileCLIP2-S0/resolve/3136ea51c8ed56b9f9abfab04cb816735aaad6cb/LICENSE " +
            "30c59d255d2b4075ba11b81ce5aa0109c28d28138d66d52f7f5d8cbba814df8b",
    )
    outputDirectory.set(layout.buildDirectory.dir("generated/mobileclip"))
}

// PP-OCRv4 text detection, from the same revision and with the same SHA-256 as
// lab/src/anteater_lab/text.py. Packed in the APK as a resource, never committed.
val downloadPpocr = tasks.register<DownloadModel>("downloadPpocr") {
    files.put(
        "ppocr/ch_PP-OCRv4_det_infer.onnx",
        "https://huggingface.co/SWHL/RapidOCR/resolve/1cfba2e90fc938db55889873735088de210cc173/PP-OCRv4/ch_PP-OCRv4_det_infer.onnx " +
            "d2a7720d45a54257208b1e13e36a8479894cb74155a5efe29462512d42f49da9",
    )
    outputDirectory.set(layout.buildDirectory.dir("generated/ppocr"))
}

androidComponents {
    onVariants { variant ->
        if (!explicitVersionName.isPresent && (variant.name in setOf("release", "benchmark") || (variant.name == "debug" && useGitVersionOnDebug))) {
            variant.outputs.forEach { it.versionName.set(gitVersionName) }
        }
        // The baselineprofile plugin's build types go on a phone beside the real app, never over it.
        if (variant.name !in setOf("debug", "release", "benchmark")) variant.applicationId.set("io.github.bert0ns.anteater.profile")
        // The plugin points the source set of its build type at release's manifest, so this one has to be added here.
        if (variant.name == "nonMinifiedRelease") variant.sources.manifests.addStaticManifestFile("src/nonMinifiedRelease/AndroidManifest.xml")
        variant.sources.assets?.addGeneratedSourceDirectory(downloadMobileClip, DownloadModel::outputDirectory)
        variant.sources.resources?.addGeneratedSourceDirectory(downloadPpocr, DownloadModel::outputDirectory)
        variant.sources.resources?.addGeneratedSourceDirectory(copyPromptEmbeddings, CopyFiles::outputDirectory)
        variant.sources.resources?.addGeneratedSourceDirectory(copyYuNet, CopyFiles::outputDirectory)
    }
}

// Unit tests run the model on the JVM, which needs ONNX Runtime's desktop build instead.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.navigation.suite)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.exifinterface)
    implementation(libs.cryptohash)
    implementation(libs.work.runtime)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.transformer)
    implementation(libs.compose.material.icons)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.onnxruntime.android)
    implementation(libs.tracing)
    implementation(libs.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.work.testing)
    testImplementation(libs.onnxruntime.jvm)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.heifwriter)
}
