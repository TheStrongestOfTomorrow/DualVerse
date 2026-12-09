package com.hzy.libp7zip

/**
 * Kotlin binding for the bundled `libp7zip.so` (hzy/AndroidP7zip JNI API).
 *
 * The prebuilt library exports:
 *  - `Java_com_hzy_libp7zip_P7ZipApi_executeCommand`
 *  - `Java_com_hzy_libp7zip_P7ZipApi_get7zVersionInfo`
 *
 * so the fully-qualified name and method signatures must stay exactly as they are
 * here for JNI resolution to succeed.
 */
object P7ZipApi {

    init {
        System.loadLibrary("p7zip")
    }

    /** Returns the bundled p7zip version banner. */
    @JvmStatic
    external fun get7zVersionInfo(): String

    /**
     * Runs a p7zip command line, e.g. `"7z x /path/archive.7z -o/dest -y"`.
     * The string is split into argv (quote-aware) and passed to p7zip's main().
     *
     * @return p7zip exit code (0 = success)
     */
    @JvmStatic
    external fun executeCommand(command: String): Int
}
