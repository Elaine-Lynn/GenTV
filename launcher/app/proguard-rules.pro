# Shrink and optimise, but keep class and method names: the size win comes from dropping unused
# AndroidX code, not from renaming, and readable stack traces matter more in a sideloaded app
# where crash reports arrive as screenshots.
-dontobfuscate

# Umeng U-App loads parts of its SDK reflectively after the user's separate consent.
-keep class com.umeng.** { *; }
-keep class org.repackage.** { *; }
# U-APM (com.umeng.umsdk:apm) per Umeng's integration guide; its network module references OkHttp,
# which GenTV does not ship.
-keep class com.uc.** { *; }
-keep class com.efs.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-keep public class com.gentv.tv.R$* { public static final int *; }

# Crash sites reported by CrashRecorder include line numbers.
-keepattributes SourceFile,LineNumberTable
