-keep class org.schabi.newpipe.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
-keep class org.jsoup.** { *; }
-keep class com.grack.nanojson.** { *; }
-dontwarn javax.annotation.**
-dontwarn okio.**
-dontwarn okhttp3.**

# Optional Rhino integrations that never run on Android.
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
# Annotations only, stripped at compile time.
-dontwarn org.jspecify.annotations.**
