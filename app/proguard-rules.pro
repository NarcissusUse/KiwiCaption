# sherpa-onnx reads and writes these Kotlin config/result fields from native code by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# JNI entry points and the token callback used by kiwi_llm.cpp.
-keepclasseswithmembernames class * { native <methods>; }
-keep interface nz.kiwi.caption.LlmTranslator$Callback { *; }
-keep class * implements nz.kiwi.caption.LlmTranslator$Callback { boolean onText(byte[]); }
