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
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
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
    compileSdk = 35

    defaultConfig {
        minSdk = 28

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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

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
    implementation(project(":textproc"))

    // Microsoft ONNX Runtime (MIT): the inference runtime under sherpa-onnx,
    // and the Granite engine's through its Java API.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:$onnxRuntimeVersion")

    // Testing — JVM
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Desktop ONNX Runtime with host natives, for GraniteParityTest and
    // OnnxTurnDetectorTest on the host.
    testImplementation("com.microsoft.onnxruntime:onnxruntime:$onnxRuntimeVersion")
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