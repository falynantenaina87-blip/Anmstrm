-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,JavascriptInterface
-keep class com.cineflow.app.data.model.** { *; }
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.cineflow.app.extractor.** { *; }
-dontwarn kotlinx.serialization.**
-dontwarn io.ktor.**
-dontwarn io.github.jan.supabase.**
-dontwarn io.github.jan.tennert.supabase.**
