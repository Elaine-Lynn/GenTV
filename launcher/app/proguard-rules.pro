# Shrink and optimise, but keep class and method names: the size win comes from dropping unused
# AndroidX code, not from renaming, and readable stack traces matter more in a sideloaded app
# where crash reports arrive as screenshots.
#
# Guava is the exception. Some TV firmware (Tmall MagicBox) ships its own com.google.common on the
# boot class path, and the system's copy wins over ours. R8 also merges unrelated classes into
# Guava's, so Home failed with an IllegalAccessError while creating its RecyclerView. Moving Guava
# to a package of our own keeps both apart.
-keep,allowshrinking,allowoptimization,allowaccessmodification class !com.google.common.**,** { *; }
-repackageclasses com.gentv.tv.shaded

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
