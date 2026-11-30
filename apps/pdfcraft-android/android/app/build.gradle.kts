import java.security.MessageDigest
import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The Rust half of the app: this Gradle project is the android/ folder of the `pdfcraft-android`
// crate (apps/pdfcraft-android), which sits in the PdfCraft cargo workspace two folders up.
val cargoWorkspaceDir: File = rootDir.parentFile.parentFile.parentFile
val rustAbis: List<String> =
    providers.gradleProperty("pdfcraft.abis").getOrElse("arm64-v8a").split(',').map { it.trim() }.filter { it.isNotEmpty() }
val minApi = 29

// The app's version: gradle.properties' pdfcraft.version, or the version tag's when the release
// workflow builds a release. The version code follows from it (0.0.1-beta → 101, 0.0.1-beta.2 →
// 102, 0.0.1 → 199, 0.1.0-beta → 10001), so a pre-release comes before its release and every
// release before the next version's pre-releases; times ten plus the ABI of a one-ABI build
// (armeabi-v7a 1, arm64-v8a 2, x86_64 3; 0 for several), so each APK of a release has its own code
// (F-Droid needs that).
val appVersion: String = providers.gradleProperty("pdfcraft.version").get()
val appVersionCode: Int = run {
    val m = requireNotNull(Regex("""(\d+)\.(\d+)\.(\d+)(-[0-9A-Za-z-]+?(\.(\d+))?)?""").matchEntire(appVersion)) {
        "pdfcraft.version $appVersion is not a version like 1.2.3, 1.2.3-beta or 1.2.3-beta.4"
    }
    val (major, minor, patch) = m.groupValues.subList(1, 4).map { it.toInt() }
    val pre = if (m.groupValues[4].isEmpty()) null else m.groupValues[6].toIntOrNull() ?: 1
    val base = if (major >= 2000) {
        // Calendar version YEAR.MONTH.N (Batna, Steps and Kabar's scheme, since 2026.11.32): N counts
        // releases; the channel (beta, stable) is the GitHub release's flag, not part of the number.
        // 2026.11.32 -> 202611032, so the arm64 versionCode is 2026110322. ApkUpdates.updateVersionBase
        // must compute the same number.
        require(pre == null && minor in 1..12 && patch in 1..999) {
            "pdfcraft.version $appVersion: a calendar version is YEAR.MONTH.N with MONTH 1 to 12, N 1 to 999 and no suffix"
        }
        (major * 100 + minor) * 1000 + patch
    } else {
        require(minor < 100 && patch < 100 && (pre ?: 1) in 1..98) {
            "pdfcraft.version $appVersion: minor and patch must be under 100, and a pre-release's number 1 to 98"
        }
        ((major * 100 + minor) * 100 + patch) * 100 + (pre ?: 99)
    }
    providers.gradleProperty("pdfcraft.versionCode").orNull?.let { listed ->
        require(listed.trim().toIntOrNull() == base) {
            "gradle.properties: pdfcraft.versionCode=$listed, but version $appVersion's is $base (set both before tagging)"
        }
    }
    val abi = when (rustAbis.singleOrNull()) {
        "armeabi-v7a" -> 1
        "arm64-v8a" -> 2
        "x86_64" -> 3
        else -> 0
    }
    base * 10 + abi
}

// The release key, when the build is given one (the release workflow passes it from the repository's
// secrets). Without one a release build is signed with the debug key: it installs, but it can't
// update a published release; or, with -Ppdfcraft.unsigned=true (F-Droid's build), not signed at
// all, so the published APK's signature can be checked against it.
val releaseKeystore: String? = providers.environmentVariable("PDFCRAFT_KEYSTORE").orNull
val unsignedRelease: Boolean = providers.gradleProperty("pdfcraft.unsigned").orNull == "true"

/** rustup's `cargo` (Android Studio may not see rustup's PATH), else `cargo` from PATH; `CARGO` overrides. */
val cargoExecutable: String = run {
    val exe = if (System.getProperty("os.name").lowercase().startsWith("windows")) "cargo.exe" else "cargo"
    val rustup = File(System.getProperty("user.home"), ".cargo/bin/$exe")
    providers.environmentVariable("CARGO").orNull ?: if (rustup.isFile) rustup.absolutePath else exe
}

/** Builds `libpdfcraft_android.so` (release profile) for each ABI with cargo-ndk. */
abstract class CargoNdkBuild : DefaultTask() {
    @get:Inject abstract val execOperations: ExecOperations
    @get:Input abstract val cargo: Property<String>
    @get:Input abstract val workspaceDir: Property<String>
    @get:Input abstract val ndkDir: Property<String>
    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val apiLevel: Property<Int>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val targets = abis.get().flatMap { listOf("-t", it) }
        val out = outputDir.get().asFile.absolutePath
        // Reproducible: the library mustn't hold the paths it was built in (panic locations name
        // source files), so the same commit builds byte-identical here, on CI and on F-Droid's
        // build server. Encoded flags (0x1f-separated) survive spaces in the paths.
        val cargoHome = System.getenv("CARGO_HOME")?.takeIf { it.isNotBlank() } ?: File(System.getProperty("user.home"), ".cargo").absolutePath
        val remap = listOf(
            "--remap-path-prefix=${File(workspaceDir.get()).absolutePath}=/pdfcraft",
            "--remap-path-prefix=$cargoHome=/cargo",
        )
        execOperations.exec {
            workingDir(workspaceDir.get())
            environment("ANDROID_NDK_HOME", ndkDir.get())
            environment("CARGO_ENCODED_RUSTFLAGS", remap.joinToString("\u001f"))
            commandLine(
                listOf(cargo.get(), "ndk") + targets +
                    listOf("--platform", apiLevel.get().toString(), "-o", out, "build", "--release", "--locked", "-p", "pdfcraft-android", "--lib"),
            )
        }
        // cargo-ndk copies every shared library cargo left behind (dylib builds of a few
        // dependencies); the app's library links them statically, so only it ships
        File(out).walk().filter { it.isFile && it.name != "libpdfcraft_android.so" }.forEach { it.delete() }
    }
}

/** Generates the Kotlin bindings from the library cargo built (UniFFI library mode). */
abstract class UniffiBindgen : DefaultTask() {
    @get:Inject abstract val execOperations: ExecOperations
    @get:Input abstract val cargo: Property<String>
    @get:Input abstract val workspaceDir: Property<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val library: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        execOperations.exec {
            workingDir(workspaceDir.get())
            commandLine(
                cargo.get(), "run", "--quiet", "--locked", "-p", "pdfcraft-android-bindgen", "--",
                "generate", library.get().asFile.absolutePath, "--language", "kotlin", "--out-dir", out.absolutePath, "--no-format",
            )
        }
    }
}

/**
 * Files from PdfCraft's `assets/` (and `vendor/`) the app ships, copied at build time rather than
 * duplicated: its app icon, its UI font Inter (OFL), and the licences of what the library bundles
 * (fonts, icons). [targets] maps each file name to its path in the generated resource (or asset)
 * folder.
 */
abstract class PdfcraftAssets : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val files: ConfigurableFileCollection
    @get:Input abstract val targets: MapProperty<String, String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        for (file in files) {
            val target = targets.get()[file.name] ?: continue
            file.copyTo(File(out, target), overwrite = true)
        }
    }
}

/**
 * PdfCraft's UI icons (Lucide, ISC: assets/icons, each listed in ATTRIBUTION.toml) as Compose
 * path data, generated at build time rather than copied: `LucideIcons.ArrowLeft` and so on, one
 * per SVG. Lucide draws with strokes only, from paths, circles, ellipses, rects, lines and
 * polylines, which this turns into SVG path strings.
 */
abstract class LucideIconsTask : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val iconsDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val pkg = File(out, "io/github/artcraftandroid/pdfcraft/ui").apply { mkdirs() }
        val attr = Regex("""([\w-]+)="([^"]*)"""")
        val element = Regex("""<(path|circle|ellipse|rect|line|polyline|polygon)\b([^>]*)/?>""")
        fun n(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else v.toString()
        val sb = StringBuilder()
        sb.appendLine("// Generated by app/build.gradle.kts (LucideIconsTask) from assets/icons: do not edit.")
        sb.appendLine("package io.github.artcraftandroid.pdfcraft.ui\n")
        sb.appendLine("import androidx.compose.ui.graphics.vector.ImageVector\n")
        sb.appendLine("/** Lucide icons (ISC, Lucide Contributors; assets/icons/LICENSE-lucide.txt). */")
        sb.appendLine("object LucideIcons {")
        val files = iconsDir.get().asFile.listFiles { f -> f.extension == "svg" }.orEmpty().sortedBy { it.name }
        for (f in files) {
            val paths = mutableListOf<String>()
            for (m in element.findAll(f.readText())) {
                val a = attr.findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] }
                fun d(k: String) = a[k]?.toDoubleOrNull() ?: 0.0
                when (m.groupValues[1]) {
                    "path" -> a["d"]?.let(paths::add)
                    "circle", "ellipse" -> {
                        val rx = if (m.groupValues[1] == "circle") d("r") else d("rx")
                        val ry = if (m.groupValues[1] == "circle") d("r") else d("ry")
                        val cx = d("cx"); val cy = d("cy")
                        paths += "M${n(cx - rx)} ${n(cy)}a${n(rx)} ${n(ry)} 0 1 0 ${n(2 * rx)} 0a${n(rx)} ${n(ry)} 0 1 0 ${n(-2 * rx)} 0"
                    }
                    "rect" -> {
                        val x = d("x"); val y = d("y"); val w = d("width"); val h = d("height")
                        val rx = minOf(a["rx"]?.toDoubleOrNull() ?: a["ry"]?.toDoubleOrNull() ?: 0.0, w / 2)
                        val ry = minOf(a["ry"]?.toDoubleOrNull() ?: rx, h / 2)
                        paths += if (rx <= 0.0) "M${n(x)} ${n(y)}h${n(w)}v${n(h)}h${n(-w)}Z" else
                            "M${n(x + rx)} ${n(y)}H${n(x + w - rx)}A${n(rx)} ${n(ry)} 0 0 1 ${n(x + w)} ${n(y + ry)}V${n(y + h - ry)}" +
                                "A${n(rx)} ${n(ry)} 0 0 1 ${n(x + w - rx)} ${n(y + h)}H${n(x + rx)}A${n(rx)} ${n(ry)} 0 0 1 ${n(x)} ${n(y + h - ry)}" +
                                "V${n(y + ry)}A${n(rx)} ${n(ry)} 0 0 1 ${n(x + rx)} ${n(y)}Z"
                    }
                    "line" -> paths += "M${n(d("x1"))} ${n(d("y1"))}L${n(d("x2"))} ${n(d("y2"))}"
                    "polyline", "polygon" -> {
                        val pts = (a["points"] ?: "").trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
                        if (pts.size >= 4) {
                            val s = StringBuilder("M${pts[0]} ${pts[1]}")
                            for (i in 2 until pts.size - 1 step 2) s.append("L${pts[i]} ${pts[i + 1]}")
                            if (m.groupValues[1] == "polygon") s.append("Z")
                            paths += s.toString()
                        }
                    }
                }
            }
            if (paths.isEmpty()) continue
            val id = f.nameWithoutExtension.split('-').joinToString("") { p -> p.replaceFirstChar { it.uppercase() } }
            val list = paths.joinToString(", ") { "\"" + it.replace("\"", "") + "\"" }
            sb.appendLine("    val $id: ImageVector by lazy { lucide(\"${f.nameWithoutExtension}\", $list) }")
        }
        sb.appendLine("}")
        File(pkg, "LucideIcons.kt").writeText(sb.toString())
    }
}

/**
 * The text-recognition models (`cargo xtask models` fetches them into assets/models, listed in
 * ATTRIBUTION.toml) and the scanner's models, copied into the app's assets when they are there,
 * with `models.index` listing each file's size and SHA-256. Without them the app still
 * builds; Recognize text then says it isn't installed.
 */
abstract class ScanAndOcrModels : DefaultTask() {
    @get:Internal abstract val modelsDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = File(outputDir.get().asFile, "models")
        out.deleteRecursively()
        val src = modelsDir.get().asFile
        val files = src.listFiles { f -> f.isFile }.orEmpty()
        if (files.none { it.extension == "rten" || it.extension == "onnx" }) return
        out.mkdirs()
        // models.index: name, size and SHA-256 of every file, so the app copies a file again when
        // an update replaces it under the same name (#289, ModelFiles.kt)
        val index = StringBuilder()
        for (f in files.sortedBy { it.name }) {
            if (f.name == "models.index") continue
            f.copyTo(File(out, f.name), overwrite = true)
            val digest = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            index.append(f.name).append('\t').append(f.length()).append('\t')
                .append(digest.digest().joinToString("") { "%02x".format(it) }).append('\n')
        }
        File(out, "models.index").writeText(index.toString())
    }
}

/** Runs scripts/build_android_opencv.sh, which skips the build when its stamp matches (#832). */
abstract class BuildOpenCv : DefaultTask() {
    @get:Inject abstract val execOperations: ExecOperations
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val script: RegularFileProperty
    @get:Input abstract val ndkDir: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        execOperations.exec {
            environment("ANDROID_NDK_HOME", ndkDir.get())
            commandLine("bash", script.get().asFile.absolutePath, outputDir.get().asFile.absolutePath)
        }
    }
}

val openCvDir = rootDir.resolve("build/opencv-4.14.0")

android {
    // The checked-out project's locally prepared ARM64 codecs and models serve every scan entry point.
    // A checkout without a prepared pack continues to build with the portable scanner.
    if ("arm64-v8a" in rustAbis) {
        val runtime = rootDir.resolve("local-scan-runtime/bbca24041956")
        sourceSets.getByName("main").assets.srcDir(runtime.resolve("assets"))
        sourceSets.getByName("debug").assets.srcDir(runtime.resolve("debug-assets"))
        sourceSets.getByName("main").jniLibs.srcDir(runtime.resolve("jni"))
    }
    providers.gradleProperty("pdfcraftLocalDebugScanRuntime").orNull?.let { path ->
        val runtime = file(path)
        require(runtime.resolve("assets/pro-graphs/page-border.onnx").isFile) { "Missing converted page-border model" }
        require("arm64-v8a" in rustAbis) { "The local comparison pack requires ARM64" }
        sourceSets.getByName("debug").assets.srcDir(runtime.resolve("assets"))
        sourceSets.getByName("debug").jniLibs.srcDir(runtime.resolve("jni"))
    }
    // The OCR AAR and the optional ARM64 scanner pack supply the same JPEG library.
    packaging.jniLibs.pickFirsts.add("lib/arm64-v8a/libjpeg.so")
    buildFeatures.buildConfig = true
    // Native libraries are stored compressed in the APK (#832): the download is about half the
    // size, and Android unpacks them once at install time.
    packaging.jniLibs.useLegacyPackaging = true
    namespace = "io.github.artcraftandroid.pdfcraft"
    compileSdk = 37
    // Robolectric draws the screens with the app's own resources (#462)
    testOptions { unitTests { isIncludeAndroidResources = true } }
    // Calls to APIs newer than minSdk fail the build (#502, #507): JDK 21's SequencedCollection
    // members (reversed(), getFirst(), removeLast() on Java collections) compile fine but are
    // missing below Android 15. A few more checks that are cheap and catch real faults also fail it
    // (#691): a cursor or obtained object left open, a wake lock not released, an allocation in a
    // View's onDraw, a version check minSdk makes always true. Only these run, so lint stays quick.
    lint {
        checkOnly += listOf("NewApi", "Recycle", "Wakelock", "DrawAllocation", "ObsoleteSdkInt")
        abortOnError = true
        // the shipped code only; tests run on the JVM, not on a phone
        ignoreTestSources = true
    }
    ndkVersion = "29.0.14206865"
    externalNativeBuild.ndkBuild.path = file("src/main/cpp/Android.mk")

    defaultConfig {
        applicationId = "io.github.mohamedref.pdfcraft"
        minSdk = minApi
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
        ndk { abiFilters.addAll(rustAbis) }
        externalNativeBuild.ndkBuild.arguments += "APP_STL=c++_static"
        externalNativeBuild.ndkBuild.arguments += "PDFCRAFT_OPENCV_DIR=${openCvDir.absolutePath}"
        val preparedCv = rootDir.resolve("local-scan-runtime/bbca24041956/jni/arm64-v8a/libopencv.so")
        if (preparedCv.isFile) externalNativeBuild.ndkBuild.arguments += "PDFCRAFT_WARP_OPENCV=${preparedCv.absolutePath}"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("PDFCRAFT_KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("PDFCRAFT_KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("PDFCRAFT_KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        debug {
            providers.gradleProperty("pdfcraftLocalDebugScanRuntime").orNull?.let { path ->
                val cv = file(path).resolve("jni/arm64-v8a/libopencv.so")
                require(cv.isFile) { "Missing comparison pack OpenCV" }
                externalNativeBuild.ndkBuild.arguments += "PDFCRAFT_WARP_OPENCV=${cv.absolutePath}"
            }
            applicationIdSuffix = ".debug"
            // the pseudo-languages (English with accents, mirrored text) show any text not yet in strings.xml
            isPseudoLocalesEnabled = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (unsignedRelease) null else signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // reproducible builds: no record of the checkout in the APK
            vcsInfo { include = false }
        }
    }
    // reproducible builds: no dependency metadata signing block (F-Droid's check rejects it)
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    // the languages in res/values-* go into the manifest, so Android 13+ offers them under
    // App languages in the system settings (res/resources.properties names the default)
    androidResources {
        generateLocaleConfig = true
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val cargoBuild = tasks.register<CargoNdkBuild>("cargoBuild$name") {
            group = "rust"
            description = "Builds libpdfcraft_android.so for $rustAbis"
            cargo.set(cargoExecutable)
            workspaceDir.set(cargoWorkspaceDir.absolutePath)
            ndkDir.set(androidComponents.sdkComponents.ndkDirectory.map { it.asFile.absolutePath })
            abis.set(rustAbis)
            apiLevel.set(minApi)
            // cargo knows what changed
            outputs.upToDateWhen { false }
        }
        val bindgen = tasks.register<UniffiBindgen>("uniffiBindgen$name") {
            group = "rust"
            description = "Generates the Kotlin bindings of libpdfcraft_android.so"
            cargo.set(cargoExecutable)
            workspaceDir.set(cargoWorkspaceDir.absolutePath)
            library.set(cargoBuild.flatMap { it.outputDir.file("${rustAbis.first()}/libpdfcraft_android.so") })
        }
        val assetsDir = File(cargoWorkspaceDir, "assets")
        val res = tasks.register<PdfcraftAssets>("pdfcraftResources$name") {
            val map = mapOf(
                "app-icon/hicolor/512x512/apps/ai.storyteller.pdfcraft.png" to "drawable-nodpi/ic_launcher_tile.png",
                "fonts/Inter-Regular.ttf" to "font/inter_regular.ttf",
                "fonts/Inter-Medium.ttf" to "font/inter_medium.ttf",
                "fonts/Inter-SemiBold.ttf" to "font/inter_semibold.ttf",
            )
            files.from(map.keys.map { File(assetsDir, it) })
            targets.set(map.mapKeys { (k, _) -> k.substringAfterLast('/') })
        }
        val licences = tasks.register<PdfcraftAssets>("pdfcraftLicences$name") {
            // the Licences screen shows each (the Adobe CMaps' notice, from a crates.io crate, is a
            // plain asset: app/src/main/assets/licences)
            val map = mapOf(
                File(assetsDir, "fonts/OFL-Inter.txt") to "licences/OFL-Inter.txt",
                File(assetsDir, "icons/LICENSE-lucide.txt") to "licences/LICENSE-lucide.txt",
                File(assetsDir, "fonts/OFL-DancingScript.txt") to "licences/OFL-DancingScript.txt",
                File(cargoWorkspaceDir, "vendor/hayro-interpret/assets/LICENSE_FOXIT") to "licences/LICENSE-foxit.txt",
            )
            files.from(map.keys)
            targets.set(map.mapKeys { (k, _) -> k.name })
        }
        val icons = tasks.register<LucideIconsTask>("lucideIcons$name") {
            iconsDir.set(File(assetsDir, "icons"))
        }
        variant.sources.java?.addGeneratedSourceDirectory(icons, LucideIconsTask::outputDir)
        val models = tasks.register<ScanAndOcrModels>("scanAndOcrModels$name") {
            modelsDir.set(File(assetsDir, "models"))
            outputs.upToDateWhen { false }
        }
        variant.sources.assets?.addGeneratedSourceDirectory(models, ScanAndOcrModels::outputDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoBuild, CargoNdkBuild::outputDir)
        variant.sources.java?.addGeneratedSourceDirectory(bindgen, UniffiBindgen::outputDir)
        variant.sources.res?.addGeneratedSourceDirectory(res, PdfcraftAssets::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(licences, PdfcraftAssets::outputDir)
    }
}

// reproducible builds: no baseline profile in the APK (its bytes vary from one build to the next)
tasks.configureEach {
    if (name.contains("ArtProfile")) enabled = false
}

// The scanner's C++ pixel code links a small static OpenCV built from the pinned source (#832).
val buildOpenCv = tasks.register<BuildOpenCv>("buildOpenCv") {
    script.set(cargoWorkspaceDir.resolve("scripts/build_android_opencv.sh"))
    ndkDir.set(androidComponents.sdkComponents.ndkDirectory.map { it.asFile.absolutePath })
    outputDir.set(openCvDir)
}
tasks.configureEach {
    if (name.startsWith("configureNdkBuild") || name.startsWith("buildNdkBuild")) dependsOn(buildOpenCv)
}

dependencies {
    implementation(files("libs/tesseract4android-4.9.0.aar"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.exifinterface)
    implementation(libs.jna) { artifact { type = "aar" } }
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    // screen pictures for UI review (#462); the manifest entry only reaches debug builds
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Screen pictures (#462): off unless -Ppdfcraft.screenshots=true, written to build/screenshots.
// -Ppdfcraft.robolectricRepo=<maven url> points Robolectric's runtime download at a mirror.
tasks.withType<Test>().configureEach {
    val shots = providers.gradleProperty("pdfcraft.screenshots").orElse("false")
    val repo = providers.gradleProperty("pdfcraft.robolectricRepo")
    val out = layout.buildDirectory.dir("screenshots").get().asFile.absolutePath
    inputs.property("pdfcraft.screenshots", shots)
    systemProperty("pdfcraft.screenshots", shots.get())
    systemProperty("pdfcraft.screenshots.dir", out)
    if (shots.get() == "true") outputs.dir(out)
    if (repo.isPresent) {
        systemProperty("robolectric.dependency.repo.url", repo.get())
        systemProperty("robolectric.dependency.repo.id", "mirror")
    }
}
