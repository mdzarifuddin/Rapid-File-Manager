# Release builds write nothing to the system log: the document readers log file names, and a file
# opened from the vault must leave no trace there.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}
