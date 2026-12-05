-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.cineflow.app.data.model.** { *; }
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-dontwarn kotlinx.serialization.**
-dontwarn io.ktor.**
-dontwarn io.github.jan.supabase.**
-dontwarn io.github.jan.tennert.supabase.**
