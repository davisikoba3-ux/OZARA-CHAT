# OZARA+ V5 R8 / ProGuard rules (Firebase + WebRTC + ML Kit + Room + Media3 + Credential Manager)
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions

-keep class kotlin.Metadata { *; }
-keepclassmembers class * extends java.lang.Enum {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

-keep @androidx.annotation.Keep class * { *; }
-keep @com.google.firebase.firestore.IgnoreExtraProperties class * { *; }
-keepclassmembers class * {
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
    @com.google.firebase.firestore.DocumentId <fields>;
    @com.google.firebase.firestore.ServerTimestamp <fields>;
}

-keep class com.example.OliOtyaApplication { *; }
-keep class com.ozara.plus.** { *; }
-keep class com.example.data.** { *; }
-keep class com.example.network.** { *; }
-keep class com.example.crypto.** { *; }
-keep class com.example.tv.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

-keep class org.webrtc.** { *; }
-keep class io.getstream.** { *; }
-dontwarn org.webrtc.**

-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

-keep public class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class androidx.work.** { *; }

-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator CREATOR;
}

-keep class com.google.android.gms.** { *; }
-keep class com.google.firebase.** { *; }
-keep class androidx.media3.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class retrofit2.** { *; }
-keep class com.squareup.moshi.** { *; }

-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn kotlin.annotations.jvm.**
-dontwarn sun.misc.**
-dontwarn java.lang.invoke.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn retrofit2.**
