# Keep NewPipeExtractor (uses reflection / JS engine for YouTube)
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-keep class com.google.protobuf.** { *; }
-dontwarn javax.annotation.**
-dontwarn org.jsoup.**