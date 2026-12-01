# Keep Xposed module entrypoints. LSPosed loads these classes by the exact
# names listed in assets/xposed_init via reflection, so R8 must not rename
# or remove them. Everything else in com.mja.reyamf is free to shrink/obfuscate.
-keep class com.mja.reyamf.xposed.hook.HookSystem { *; }
-keep class com.mja.reyamf.xposed.hook.HookLauncher { *; }

# Framework callback interfaces the hooked host app registers against; keep
# their members so the injected implementations still resolve.
-keep class android.app.ITaskStackListener** { *; }
-keep class android.app.TaskStackListener** { *; }

# Gson reads/writes Config by literal field name (no @SerializedName), so the
# fields must survive with their original names and not be stripped.
-keep class com.mja.reyamf.common.model.Config { *; }
-keep class com.mja.reyamf.common.model.Config$* { *; }
-keep class com.mja.reyamf.common.model.FavApps { *; }

# Parcelize generates a CREATOR that the Android framework looks up by name.
-keepclassmembers class com.mja.reyamf.** implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Host classes we reflect into (framework / launcher3) are not in this APK, so
# they are untouched by R8; only silence the warnings they produce.
-dontwarn edu.umd.cs.findbugs.annotations.SuppressFBWarnings
-dontwarn javax.annotation.Nonnull
