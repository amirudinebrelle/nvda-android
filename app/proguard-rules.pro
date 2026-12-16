# ProGuard / R8 rules for Talking Eye NVDA

# Keep Kotlin classes, companions, and @JvmStatic members accessed dynamically by Python via Chaquopy jclass(...)
-keep class org.talkingeye.nvda.SpeechBridge { *; }
-keep class org.talkingeye.nvda.EspeakAudio { *; }
-keep class org.talkingeye.nvda.EspeakData { *; }
-keep class org.talkingeye.nvda.EspeakLibrary { *; }
-keep class org.talkingeye.nvda.DiagnosticLog { *; }
-keep class org.talkingeye.nvda.ReaderBridge { *; }
-keep class org.talkingeye.nvda.ReaderService { *; }
-keep class org.talkingeye.nvda.WaveEffects { *; }
-keep class org.talkingeye.nvda.GesturePrefs { *; }
-keep class org.talkingeye.nvda.ocr.OcrController { *; }
-keep class ai.onnxruntime.** { *; }

-keepattributes SourceFile,LineNumberTable
