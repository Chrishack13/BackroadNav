# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class gr.chrishack.backroadnav.**$$serializer { *; }
-keepclassmembers class gr.chrishack.backroadnav.** {
    *** Companion;
}
-keepclasseswithmembers class gr.chrishack.backroadnav.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# MapLibre Native SDK
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**

# Support MediaBrowser / MediaController (MySpoti plugin)
-keep class android.support.v4.media.** { *; }
-keep class androidx.media.** { *; }
-dontwarn android.support.v4.media.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
