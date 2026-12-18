# Consumer keep rules for :stt-core (Boyboard's port of Marmalade STT).
#
# These are merged into any app module that depends on :stt-core, so release
# builds that minify (R8/ProGuard) keep the JNI-reachable surface. Upstream
# Marmalade ships the equivalent rules in its app module's
# app/proguard-rules.pro; they live here so the library carries its own JNI
# contract and no consumer can strip it by accident.

# sherpa-onnx JNI: libsherpa-onnx-jni.so looks these classes up by name
# (FindClass/GetObjectField/GetFieldID in sherpa-onnx/jni/*.cc) on the config
# data classes (VadModelConfig, OfflineModelConfig, OnlineModelConfig,
# FeatureConfig, ...) and their constructors. R8 must not rename or strip
# anything in the vendored API package — without this, STT/VAD initialization
# throws NoSuchMethodError/NullPointerException at runtime in release builds.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# ONNX Runtime's Java API (used by the Granite engine): libonnxruntime4j_jni.so
# finds its classes, constructors and fields by name, as sherpa-onnx's does.
-keep class ai.onnxruntime.** { *; }
