package app.filemanagerpro;

/** File work in Android/data and Android/obb, done by Shizuku's shell process for this app. */
interface IFileService {
    /** Shizuku calls this when it stops the service. */
    void destroy() = 16777114;

    /** One line per item: name, 1 for a folder, size and change time, separated by NUL. Null if unreadable. */
    List<String> list(String path) = 1;

    ParcelFileDescriptor open(String path) = 2;

    /** Copies a file or folder to exactly that path. Returns an error message, or null when it worked. */
    String copy(String from, String to) = 3;

    String delete(String path) = 4;
}
