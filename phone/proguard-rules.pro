# Release build rules for the phone app (R8).
# The app uses no reflection; libraries (ML Kit, coroutines) ship their own rules.

# Strip verbose/debug/info logging from release builds. Warnings and errors stay.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Annotation-only classes some libraries reference but don't ship.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
