# sherpa-onnx calls into these classes from native code.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Shrink only: keep every name as written.
-dontobfuscate
# Nebula's own code is small; keep it whole so services, overlays and JSON handling are untouched by the shrinker.
-keep class com.nebula.assistant.** { *; }
-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
