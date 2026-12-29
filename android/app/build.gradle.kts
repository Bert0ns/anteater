import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.baselineprofile)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.ktlint)
}

// The version every build carries, so local, CI and F-Droid builds of a commit agree (android/README.md, Release).
val appVersion = Properties().apply { rootProject.file("version.properties").inputStream().use(::load) }

android {
    namespace = "io.github.bert0ns.anteater"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    defaultConfig {
        applicationId = "io.github.bert0ns.anteater"
        // -PapplicationIdSuffix=.heiccheck installs beside the app on the phone, for the device tests run by hand.
        applicationIdSuffix = providers.gradleProperty("applicationIdSuffix").orNull
        minSdk = 30 // Android 11: scoped storage rules and MANAGE_EXTERNAL_STORAGE (design §4, §9)
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = appVersion.getProperty("versionCode").toInt()
        versionName = appVersion.getProperty("versionName")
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
    // Beside the videos at the root of the assets, so its file is durations.json, not expected.json.
    sourceSets.getByName("androidTest").assets.directories += "../../fixtures/audio"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true // the version, for the diagnostic report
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
            // The CI log is all there is of a failed run, and the short format leaves the message out.
            it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            // The C library keeps a memory pool for each of many threads, which Robolectric's bitmaps fill: two pools
            // instead cut a test JVM from about 4 GB to 3.
            it.environment("MALLOC_ARENA_MAX", "2")
            it.maxParallelForks =
                providers
                    .gradleProperty("testForks")
                    .map(String::toInt)
                    .orElse((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4))
                    .get()
            // What the tests read outside this project. Undeclared, a change to only these files would take the old
            // result from the build cache.
            it.inputs.files(
                rootProject.fileTree("../fixtures"),
                rootProject.fileTree("../lab/src/anteater_lab") { include("folders.py", "index.py", "ranker.py", "screens.py") },
                fileTree("schemas"),
            ).withPropertyName("filesReadByTests").withPathSensitivity(PathSensitivity.RELATIVE)
            // CI runs the tests in two jobs: -PtestPart=ui takes the package `ui` and -PtestPart=rest every other class.
            // Each part is the complement of the other, so a new test is always in one. Without it, all of them run.
            when (val part = providers.gradleProperty("testPart").orNull) {
                null -> Unit
                "ui" -> it.include("io/github/bert0ns/anteater/ui/**")
                "rest" -> it.exclude("io/github/bert0ns/anteater/ui/**")
                else -> error("-PtestPart must be ui or rest, not '$part'")
            }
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
                val folder = File(gallery.get().ifBlank { "/tmp/anteater-ui-gallery" })
                require(folder.isAbsolute && folder.parentFile != null) {
                    "-PuiGallery needs an absolute folder other than the root, not '$folder'"
                }
                it.systemProperty("anteater.gallery.dir", folder.path)
                it.outputs.upToDateWhen { false }
                // A run starts from an empty gallery, so an image of a scene that was removed does not stay. Only the
                // images an earlier run wrote go, each named by its entry, and its index: nothing else in the folder is touched.
                it.doFirst {
                    folder.resolve(".meta").listFiles { file -> file.isFile && file.name.endsWith(".png.txt") }?.forEach { entry ->
                        folder.resolve(entry.nameWithoutExtension).delete()
                        entry.delete()
                        folder.resolve("index.md").delete()
                    }
                }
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

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_stability.conf"))
    // -PcomposeReports writes the Compose compiler's stability reports and metrics under
    // app/build/compose_compiler, which android/README.md explains how to read.
    if (providers.gradleProperty("composeReports").isPresent) {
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

/**
 * Downloads pinned files and checks their SHA-256, as lab/src/anteater_lab/models.py does. With
 * [offlineDirectory] set it copies them from there instead, checked the same way, and never
 * touches the network (android/README.md, "Offline builds").
 */
@CacheableTask
abstract class DownloadModel : DefaultTask() {
    /** File name to "url sha256". */
    @get:Input
    abstract val files: MapProperty<String, String>

    /** Holds the files at the same names as in [files]. */
    @get:Optional
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val offlineDirectory: DirectoryProperty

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
            val offline = offlineDirectory.orNull?.asFile
            if (offline == null) {
                URI(url).toURL().openStream().use { input -> partial.outputStream().use(input::copyTo) }
            } else {
                val source = File(offline, name)
                check(source.isFile) { "$name is not in $offline (anteater.modelsDir): download $url" }
                source.copyTo(partial, overwrite = true)
            }
            check(sha256(partial) == sha256) {
                partial.delete()
                "$name from ${offline ?: url}: SHA-256 mismatch"
            }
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

// -Panteater.modelsDir=<dir> takes the downloaded models from <dir> (the same names as under
// build/generated, such as ppocr/ch_PP-OCRv4_det_infer.onnx) instead of the network, for an
// offline build such as F-Droid's.
tasks.withType<DownloadModel>().configureEach {
    offlineDirectory.set(layout.dir(providers.gradleProperty("anteater.modelsDir").map { rootProject.file(it) }))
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

// The PE-Core-T16 image encoder, which lab/scripts/convert_pe_core.py makes, from a release of this
// repository that holds only the model. The same URL and SHA-256 as lab/src/anteater_lab/pe_core.py.
val downloadPeCore = tasks.register<DownloadModel>("downloadPeCore") {
    files.put(
        "pe_core_t16_256.onnx",
        "https://github.com/Bert0ns/anteater/releases/download/model-pe-core-t16-256-v1/pe_core_t16_256.onnx " +
            "0a93699306d6d9f6856057750300c640d633218022f6bc9e8621f64ac6bae295",
    )
    outputDirectory.set(layout.buildDirectory.dir("generated/pecore"))
}

/**
 * Generates the bundled open-source notice asset (`licenses.json`) for all runtime dependencies and
 * ML models, plus the licenses of PE-Core and PP-OCRv4 beside their files (docs/design.md §5, §8).
 */
@CacheableTask
abstract class GenerateLicenses : DefaultTask() {
    @get:Input
    abstract val components: ListProperty<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val yunetLicense: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val apache2License: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mitLicense: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val xxHashLicense: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val bricolageLicense: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val onnxRuntimeJar: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val resourcesDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val apacheText = apache2License.get().asFile.readText().trim()
        val apacheTerms = apacheText.substringBefore("APPENDIX: How to apply").trim()
        val mitBody = mitLicense.get().asFile.readText().trim()
        val yunetText = yunetLicense.get().asFile.readText().trim()
        val xxHashText = xxHashLicense.get().asFile.readText().trim()
        val peCoreText = buildString {
            appendLine("Copyright (c) Meta Platforms, Inc. and affiliates.")
            appendLine("Changed for Anteater: the image encoder alone, exported to ONNX at 256 px with its weights rounded to 16 bits.")
            appendLine()
            append(apacheTerms)
        }
        val ppocrText = buildString {
            appendLine("Copyright (c) 2016 PaddlePaddle Authors. All Rights Reserved.")
            appendLine("ONNX conversion by RapidOCR, Copyright (c) 2021 RapidOCR Authors. All rights reserved.")
            appendLine()
            append(apacheTerms)
        }
        val cryptohashText = buildString {
            appendLine("Copyright 2021-2024 Appmattus Limited")
            appendLine()
            appendLine(apacheTerms)
            appendLine()
            appendLine("---")
            appendLine()
            append(xxHashText)
        }
        val onnxThirdPartyText = ZipFile(onnxRuntimeJar.get().asFile).use { zip ->
            val entry = checkNotNull(zip.getEntry("ThirdPartyNotices.txt")) {
                "ThirdPartyNotices.txt missing from ${onnxRuntimeJar.get().asFile}"
            }
            zip.getInputStream(entry).bufferedReader().use { it.readText() }
                .replace("\r\n", "\n")
                .trim()
        }

        val licenses = linkedMapOf(
            "apache-2.0" to ("Apache License 2.0" to apacheText),
            "ppocr-apache-2.0" to ("Apache License 2.0" to ppocrText),
            "cryptohash" to ("Apache License 2.0 & BSD 2-Clause" to cryptohashText),
            "onnxruntime-mit" to ("MIT License" to "Copyright (c) Microsoft Corporation.\n\n$mitBody"),
            "onnxruntime-third-party" to ("Third-Party Notices" to onnxThirdPartyText),
            "checker-qual-mit" to ("MIT License" to "Copyright 2004-present by the Checker Framework developers.\n\n$mitBody"),
            "yunet-mit" to ("MIT License" to yunetText),
            "pe-core-apache-2.0" to ("Apache License 2.0" to peCoreText),
            "bricolage-ofl" to ("SIL Open Font License 1.1" to bricolageLicense.get().asFile.readText().trim()),
        )

        val entries = mutableListOf<Map<String, String>>()
        entries += mapOf(
            "id" to "pe-core-t16",
            "name" to "PE-Core-T16",
            "detail" to "Meta (image encoder, converted to ONNX)",
            "kind" to "model",
            "license" to "pe-core-apache-2.0",
        )
        entries += mapOf(
            "id" to "ppocr-v4",
            "name" to "PaddleOCR (PP-OCRv4)",
            "detail" to "Baidu / RapidOCR",
            "kind" to "model",
            "license" to "ppocr-apache-2.0",
        )
        entries += mapOf(
            "id" to "yunet",
            "name" to "YuNet",
            "detail" to "OpenCV Zoo / Shiqi Yu",
            "kind" to "model",
            "license" to "yunet-mit",
        )

        entries += mapOf(
            "id" to "bricolage-grotesque",
            "name" to "Bricolage Grotesque",
            "detail" to "The Bricolage Grotesque Project Authors",
            "kind" to "font",
            "license" to "bricolage-ofl",
        )

        val parsed = components.get().map { coord ->
            val parts = coord.split(":")
            check(parts.size == 3) { "Unexpected component coordinate: $coord" }
            Triple(parts[0], parts[1], parts[2])
        }
        val coordSet = parsed.toSet()

        for ((group, module, version) in parsed) {
            if (module.endsWith("-bom") || version.contains("empty-to-avoid-conflict")) continue
            if (module.endsWith("-android") || module.endsWith("-jvm") || module.endsWith("-common")) {
                val base = module.substringBeforeLast('-')
                if (Triple(group, base, version) in coordSet) continue
            }
            val licenseKey = licenseKeyFor(group, module, version)
            entries += mapOf(
                "id" to "$group:$module",
                "name" to "$group:$module",
                "detail" to version,
                "kind" to "library",
                "license" to licenseKey,
            )
            if (group == "com.microsoft.onnxruntime" && module == "onnxruntime-android") {
                entries += mapOf(
                    "id" to "com.microsoft.onnxruntime:onnxruntime-third-party",
                    "name" to "ONNX Runtime third-party notices",
                    "detail" to version,
                    "kind" to "library",
                    "license" to "onnxruntime-third-party",
                )
            }
        }

        val json = buildString {
            append("{\n  \"licenses\": {\n")
            licenses.entries.forEachIndexed { idx, (key, pair) ->
                val comma = if (idx + 1 < licenses.size) "," else ""
                append("    ").append(jsonString(key)).append(": {\"name\": ")
                append(jsonString(pair.first)).append(", \"text\": ")
                append(jsonString(pair.second)).append("}").append(comma).append('\n')
            }
            append("  },\n  \"entries\": [\n")
            entries.forEachIndexed { idx, entry ->
                val comma = if (idx + 1 < entries.size) "," else ""
                append("    {")
                entry.entries.forEachIndexed { fIdx, (k, v) ->
                    if (fIdx > 0) append(", ")
                    append(jsonString(k)).append(": ").append(jsonString(v))
                }
                append("}").append(comma).append('\n')
            }
            append("  ]\n}\n")
        }

        val assetOut = outputDirectory.file("licenses.json").get().asFile
        assetOut.parentFile.mkdirs()
        assetOut.writeText(json)

        outputDirectory.file("pe_core_t16_256.LICENSE").get().asFile.writeText("$peCoreText\n")

        val ppocrLicenseOut = resourcesDirectory.file("ppocr/LICENSE").get().asFile
        ppocrLicenseOut.parentFile.mkdirs()
        ppocrLicenseOut.writeText("$ppocrText\n")
    }

    private fun licenseKeyFor(group: String, module: String, version: String): String = when {
        group == "com.microsoft.onnxruntime" -> "onnxruntime-mit"
        group == "org.checkerframework" -> "checker-qual-mit"
        group == "androidx" || group.startsWith("androidx.") -> "apache-2.0"
        group == "org.jetbrains" || group.startsWith("org.jetbrains.") -> "apache-2.0"
        group == "io.coil-kt.coil3" -> "apache-2.0"
        group == "com.appmattus.crypto" -> "cryptohash"
        group == "com.squareup.okio" -> "apache-2.0"
        group == "com.google.accompanist" -> "apache-2.0"
        group == "com.google.guava" -> "apache-2.0"
        group == "com.google.errorprone" -> "apache-2.0"
        group == "com.google.j2objc" -> "apache-2.0"
        group == "com.google.code.findbugs" && module == "jsr305" -> "apache-2.0"
        group == "org.jspecify" -> "apache-2.0"
        else -> error("Unknown license for runtime dependency $group:$module:$version; add it to GenerateLicenses in android/app/build.gradle.kts")
    }

    private fun jsonString(value: String): String = buildString(value.length + 16) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}

val onnxRuntimeNotices = configurations.create("onnxRuntimeNotices") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

val generateLicenses = tasks.register<GenerateLicenses>("generateLicenses") {
    yunetLicense.set(rootProject.layout.projectDirectory.file("../lab/src/anteater_lab/assets/LICENSE.yunet"))
    apache2License.set(layout.projectDirectory.file("licenses/Apache-2.0.txt"))
    mitLicense.set(layout.projectDirectory.file("licenses/MIT.txt"))
    xxHashLicense.set(layout.projectDirectory.file("licenses/xxHash-BSD-2-Clause.txt"))
    bricolageLicense.set(layout.projectDirectory.file("licenses/OFL-Bricolage.txt"))
    onnxRuntimeJar.set(layout.file(onnxRuntimeNotices.elements.map { it.single().asFile }))
    outputDirectory.set(layout.buildDirectory.dir("generated/licenses/assets"))
    resourcesDirectory.set(layout.buildDirectory.dir("generated/licenses/resources"))
}

androidComponents {
    onVariants { variant ->
        // The baselineprofile plugin's build types go on a phone beside the real app, never over it.
        if (variant.name !in setOf("debug", "release", "benchmark")) variant.applicationId.set("io.github.bert0ns.anteater.profile")
        // The plugin points the source set of its build type at release's manifest, so this one has to be added here.
        if (variant.name == "nonMinifiedRelease") variant.sources.manifests.addStaticManifestFile("src/nonMinifiedRelease/AndroidManifest.xml")
        if (variant.name == "release") {
            generateLicenses.configure {
                components.set(
                    provider {
                        variant.runtimeConfiguration.incoming.resolutionResult.allComponents
                            .mapNotNull { it.id as? ModuleComponentIdentifier }
                            .map { "${it.group}:${it.module}:${it.version}" }
                            .distinct()
                            .sorted()
                    },
                )
            }
        }
        variant.sources.assets?.addGeneratedSourceDirectory(downloadPeCore, DownloadModel::outputDirectory)
        variant.sources.assets?.addGeneratedSourceDirectory(generateLicenses, GenerateLicenses::outputDirectory)
        variant.sources.resources?.addGeneratedSourceDirectory(downloadPpocr, DownloadModel::outputDirectory)
        variant.sources.resources?.addGeneratedSourceDirectory(generateLicenses, GenerateLicenses::resourcesDirectory)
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
    implementation(libs.core.splashscreen)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.exifinterface)
    implementation(libs.heifwriter)
    implementation(libs.glance.appwidget)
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
    onnxRuntimeNotices(libs.onnxruntime.jvm)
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
}
