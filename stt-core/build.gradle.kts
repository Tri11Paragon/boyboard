// :stt-core — Marmalade STT's offline speech engine core, ported from
// https://github.com/maxwhipw/marmalade-stt-android v1.2.3 (MIT; see
// LICENSE.marmalade).
//
// The speech pipeline (SoftAgc → Silero VAD → sherpa-onnx ASR → Smart Turn
// end detection → :textproc cleanup), the model catalog + installer, the
// recognizer session core and the DataStore-backed settings. Differences
// from upstream STT:
//   - Hilt removed: plain constructors; the app module wires singletons.
//   - Library module: no app glue (RecognitionService, activities, voice IME).
//   - Native: sherpa-onnx v1.13.8 from third_party/ submodules with TTS off
//     (no espeak-ng/piper — GPL), linked against ONNX Runtime 1.28.0 whose
//     headers/.so are unpacked from the Maven AAR below.
import java.util.zip.ZipFile

plugins {
    // AGP 9: Kotlin is built into the Android plugin (no kotlin.android plugin).
    id("com.android.library")
}

// One version feeds the runtime dependency AND the native headers/.so, so the
// two can never drift (upstream STT D3). sherpa-onnx v1.13.8 is tested against
// ORT 1.28.x upstream.
val onnxRuntimeVersion = "1.28.0"

android {
    // STT's own namespace, so the ported code's `import app.marmalade.stt.R`
    // and package layout stay verbatim (eases upstream syncs). No collision
    // with the app (org.futo.inputmethod.latin).
    namespace = "app.marmalade.stt"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        minSdk = 28

        // Consumer rules keep the JNI-reachable sherpa-onnx / ONNX Runtime
        // API classes through R8 in release builds (see consumer-rules.pro).
        // Upstream Marmalade ships the equivalent in its app module's
        // proguard-rules.pro; as consumer rules they apply to any minifying
        // consumer automatically.
        consumerProguardFiles("consumer-rules.pro")

        // The ABIs Boyboard ships. x86 (32-bit) is omitted: upstream STT
        // doesn't build it either; emulators are x86_64.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                // Reproducible builds: strip the checkout's absolute path out
                // of __FILE__ strings (same flags as upstream STT).
                val prefixMapRoot = rootProject.layout.projectDirectory.asFile.absolutePath
                cFlags += listOf("-ffile-prefix-map=$prefixMapRoot=.")
                cppFlags += listOf("-ffile-prefix-map=$prefixMapRoot=.")
                arguments += listOf(
                    "-DTHIRD_PARTY_DIR=${rootProject.file("third_party").absolutePath}",
                    "-DORT_DIR=${layout.buildDirectory.dir("onnxruntime").get().asFile.absolutePath}",
                    // Same C++ runtime model as the ORT AAR (no libc++_shared.so).
                    "-DANDROID_STL=c++_static",
                    // Optimised native code in debug builds too: at -O0 the
                    // feature extraction and decoding glue is too slow to
                    // judge dictation latency (upstream STT).
                    "-DCMAKE_BUILD_TYPE=Release",
                    // 16 KB page-size alignment (Play requirement for SDK 35+;
                    // NDK r26 doesn't default to it) + drop the path-sensitive
                    // build-id note.
                    "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384 -Wl,--build-id=none",
                )
                targets += listOf("sherpa-onnx-jni", "marmalade-cpu")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Pinned by Marmalade and load-bearing: with this NDK, AGP strips the ORT
    // .so files correctly (newer NDKs mis-strip them). Upstream STT's comment.
    ndkVersion = "26.3.11579264"

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Keep the Android ORT AAR off the unit-test runtime classpath so the desktop
// jar's identical classes can't shadow its native loader (upstream STT).
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Settings persistence (Preferences DataStore).
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // JSON for the replacement dictionary and snippets in DataStore (the
    // JsonElement API only, so no serialization compiler plugin).
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")

    // Rule-based transcript cleanup (upstream D7), applied to final utterances.
    // api so consumers see TextProcConfig: stt-core's public API exposes it
    // (TextProcSettings, DataStoreTextProcSettings.config), and the keyboard's
    // settings UI binds to those types directly.
    api(project(":textproc"))

    // Microsoft ONNX Runtime (MIT): the inference runtime under sherpa-onnx,
    // and the Granite engine's through its Java API.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:$onnxRuntimeVersion")

    // Testing — JVM
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Desktop ONNX Runtime with host natives, for GraniteParityTest and
    // OnnxTurnDetectorTest on the host.
    testImplementation("com.microsoft.onnxruntime:onnxruntime:$onnxRuntimeVersion")
    testImplementation("org.robolectric:robolectric:4.13")
}

// -----------------------------------------------------------------------------
// ONNX Runtime headers + libs for the native build
// -----------------------------------------------------------------------------
// The Maven AAR carries headers/ and jni/<abi>/libonnxruntime.so. Unpack them
// to build/onnxruntime/ (the ORT_DIR CMake argument) before any CMake task, so
// the native build never downloads ONNX Runtime itself.
val onnxRuntimeAar = configurations.create("onnxRuntimeAar") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies.add(onnxRuntimeAar.name, "com.microsoft.onnxruntime:onnxruntime-android:$onnxRuntimeVersion@aar")
val extractOnnxRuntime = tasks.register<Sync>("extractOnnxRuntime") {
    group = "build"
    description = "Unpack ONNX Runtime headers and libonnxruntime.so from the Maven AAR for the CMake build."
    from({ zipTree(onnxRuntimeAar.singleFile) }) {
        include("headers/**", "jni/*/libonnxruntime.so")
    }
    into(layout.buildDirectory.dir("onnxruntime"))
}
tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }
    .configureEach { dependsOn(extractOnnxRuntime) }

// -----------------------------------------------------------------------------
// Native license guard (ported from upstream STT, adapted for the library)
// -----------------------------------------------------------------------------
// D3: sherpa-onnx is built without TTS so no GPL espeak-ng/piper code can be
// linked in. "espeak" must not be preceded by a letter: sherpa-onnx's
// speaker-embedding code legitimately says "wespeaker". Runs after every
// assemble so a contaminated native build can never ship.
abstract class NativeLicenseGuard : DefaultTask() {
    @get:InputDirectory
    abstract val aarDir: DirectoryProperty

    @TaskAction
    fun scan() {
        val forbidden = Regex("(?i)(?<![a-z])espeak|piper")
        val aars = aarDir.get().asFile.walk().filter { it.extension == "aar" }.toList()
        if (aars.isEmpty()) throw GradleException("No AAR found in ${aarDir.get().asFile}")
        val hits = mutableListOf<String>()
        var scanned = 0
        for (aar in aars) {
            ZipFile(aar).use { zip ->
                for (entry in zip.entries().asSequence().filter { it.name.endsWith(".so") }) {
                    scanned++
                    // ISO-8859-1 maps every byte to one char, so the regex sees raw bytes.
                    val text = zip.getInputStream(entry).use { String(it.readBytes(), Charsets.ISO_8859_1) }
                    forbidden.findAll(text).take(3).forEach { m ->
                        val context = text.substring(maxOf(0, m.range.first - 20), minOf(text.length, m.range.last + 20))
                            .replace(Regex("[^\\x20-\\x7e]"), ".")
                        hits += "${aar.name}!${entry.name}: \"$context\""
                    }
                }
            }
        }
        if (hits.isNotEmpty()) {
            throw GradleException("GPL-contaminated strings in ${scanned} scanned .so files:\n${hits.joinToString("\n")}")
        }
        logger.lifecycle("Native license guard: ${scanned} .so file(s) scanned, clean (no espeak/piper).")
    }
}
val checkNativeLicenses = tasks.register<NativeLicenseGuard>("checkNativeLicenses") {
    group = "verification"
    description = "Fail if any .so in the built AAR contains espeak/piper strings (no GPL, D3)."
    aarDir.set(layout.buildDirectory.dir("outputs/aar"))
}
// Bundle* tasks produce the AAR in dependency-graph builds (the app's
// assembleUnstableRelease never runs :stt-core:assemble) — cover both, or the
// guard silently skips every real release build (caught 2026-12-23: it had
// only ever run during the Phase 1 direct module build).
tasks.matching { it.name == "assemble" || it.name.startsWith("bundle") }
    .configureEach { finalizedBy(checkNativeLicenses) }