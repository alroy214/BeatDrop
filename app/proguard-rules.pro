# No provider-specific keep rules required for the prototype.

# Preserve self-diagnostic method and embedded entry across release optimization.
-keep class com.alroy.beatdrop.XposedStatus { public static boolean isModuleLoaded(); }
-keep class com.alroy.beatdrop.xposed.BeatDropModule { *; }
-dontwarn io.github.libxposed.annotation.**
-dontwarn io.github.libxposed.api.**
