# Release builds write nothing to the system log: the document readers log file names, and a file
# opened from the vault must leave no trace there.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# Shizuku starts this service in its own process by class name, with a no-argument constructor.
-keep class app.filemanagerpro.FileService { <init>(); *; }
-keep class app.filemanagerpro.IFileService** { *; }
