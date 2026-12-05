# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.fengkao.timetable.**$$serializer { *; }
-keepclassmembers class com.fengkao.timetable.** { *** Companion; }
-keepclasseswithmembers class com.fengkao.timetable.** { kotlinx.serialization.KSerializer serializer(...); }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**


# Retrofit / Gson model retention
-keepattributes Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keep,allowobfuscation interface com.fengkao.timetable.data.** { *; }
-keepclassmembers,allowobfuscation class * {
    @retrofit2.http.* <methods>;
}
-keep class com.fengkao.timetable.data.** { *; }
-keepclassmembers class com.fengkao.timetable.data.** { *; }
-dontwarn retrofit2.**
-dontwarn okhttp3.**
-dontwarn javax.annotation.**

# 友盟统计 SDK（官方要求，漏了会在 release 包里静默失效）
-keep class com.umeng.** {*;}
-keep class org.repackage.** {*;}
-keepclassmembers class * {
    public <init> (org.json.JSONObject);
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
# SDK 通过反射读 R 常量，混淆会把字段删掉
-keep public class com.fengkao.timetable.R$* {
    public static final int *;
}

# U-APM 崩溃采集（官方要求 com.uc / com.efs，漏了 Native/ANR 收不到）
-keep class com.uc.** { *; }
-keep class com.efs.** { *; }
