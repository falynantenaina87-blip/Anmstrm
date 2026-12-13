-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,JavascriptInterface
-keep class com.cineflow.app.data.model.** { *; }
-keep,includedescriptorclasses class com.cineflow.app.data.model.**$$serializer { *; }
-keepclassmembers class com.cineflow.app.data.model.** {
    *** Companion;
}
-keep class com.cineflow.app.data.local.** { *; }
-keep class com.cineflow.app.worker.** { *; }
-keep class com.cineflow.app.extractor.** { *; }
-keep class com.cineflow.app.player.** { *; }
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn kotlinx.serialization.**
-dontwarn io.ktor.**
-dontwarn io.github.jan.supabase.**
-dontwarn io.github.jan.tennert.supabase.**
-dontwarn org.slf4j.**
-dontwarn java.lang.invoke.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn com.google.errorprone.**
-dontwarn sun.misc.Unsafe
-dontwarn io.grpc.**
-dontwarn com.google.protobuf.**
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keep class com.google.firebase.firestore.** { *; }
-keep class com.google.firebase.auth.** { *; }

-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
}
