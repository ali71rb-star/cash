-dontwarn com.google.errorprone.annotations.**
-repackageclasses ''
-allowaccessmodification
-overloadaggressively
-renamesourcefileattribute SourceFile

-keep class com.abrothers.cashreader.NoteMatcher { *; }
-keep class com.abrothers.cashreader.NoteMatcher$* { *; }
-keep class ai.onnxruntime.** { *; }
