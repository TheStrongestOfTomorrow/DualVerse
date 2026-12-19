package com.dualverse.core.rom

import android.content.Context
import android.util.Log
import com.hzy.libp7zip.P7ZipApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.*
import java.util.*

/**
 * Manages the Android ROM extraction and initialization.
 * Based on the Twoyi container architecture.
 * 
 * The ROM is a minimal Android 8.1 system (~193MB compressed) that runs
 * as a containerized environment within the app.
 */
object RomManager {

    private const val TAG = "RomManager"
    private const val ROOTFS_NAME = "rootfs.7z"
    private const val ROM_INFO_FILE = "rom.ini"

    /**
     * ROM information structure.
     */
    data class RomInfo(
        val author: String = "unknown",
        val version: String = "unknown",
        val code: Long = 0,
        val md5: String = "",
        val description: String = ""
    ) {
        fun isValid(): Boolean = code > 0
    }

    /**
     * Checks if the ROM has been extracted and is ready.
     */
    fun isRomExtracted(context: Context): Boolean {
        val initFile = File(getRootfsDir(context), "init")
        return initFile.exists()
    }

    /**
     * Gets the rootfs directory.
     */
    fun getRootfsDir(context: Context): File {
        return File(context.dataDir, "rootfs")
    }

    /**
     * Gets the sdcard directory inside the container.
     */
    fun getRomSdcardDir(context: Context): File {
        return File(getRootfsDir(context), "sdcard")
    }

    /**
     * Gets the vendor directory for custom properties.
     */
    fun getVendorDir(context: Context): File {
        return File(getRootfsDir(context), "vendor")
    }

    /**
     * Gets the vendor properties file.
     */
    fun getVendorPropFile(context: Context): File {
        return File(getVendorDir(context), "default.prop")
    }

    /**
     * Gets ROM info from assets.
     */
    fun getRomInfoFromAssets(context: Context): RomInfo {
        return try {
            context.assets.open(ROM_INFO_FILE).use { input ->
                getRomInfo(input)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read ROM info from assets", e)
            RomInfo()
        }
    }

    /**
     * Gets current ROM info from extracted files.
     */
    fun getCurrentRomInfo(context: Context): RomInfo {
        val infoFile = File(getRootfsDir(context), ROM_INFO_FILE)
        return try {
            FileInputStream(infoFile).use { input ->
                getRomInfo(input)
            }
        } catch (e: Exception) {
            RomInfo()
        }
    }

    /**
     * Parses ROM info from input stream.
     */
    private fun getRomInfo(inputStream: InputStream): RomInfo {
        val props = Properties()
        props.load(inputStream)
        return RomInfo(
            author = props.getProperty("author", "unknown"),
            version = props.getProperty("version", "unknown"),
            code = props.getProperty("code", "0").toLongOrNull() ?: 0,
            md5 = props.getProperty("md5", ""),
            description = props.getProperty("desc", "")
        )
    }

    /**
     * Checks if ROM needs upgrade.
     */
    fun needsUpgrade(context: Context): Boolean {
        val currentRomInfo = getCurrentRomInfo(context)
        val assetRomInfo = getRomInfoFromAssets(context)
        return assetRomInfo.code > currentRomInfo.code
    }

    /**
     * Extracts the ROM from assets to the data directory.
     * This is a long-running operation and should be called from a background thread.
     */
    suspend fun extractRootfs(
        context: Context, 
        progressCallback: ((Int) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            Log.i(TAG, "Starting ROM extraction...")
            val startTime = System.currentTimeMillis()

            // Create directories
            ensureDirs(context)

            // Copy rootfs.7z from assets to temp file
            val rootfsFile = File(context.cacheDir, ROOTFS_NAME)
            progressCallback?.invoke(10)

            copyAssetToFile(context, ROOTFS_NAME, rootfsFile) { progress ->
                progressCallback?.invoke(10 + (progress * 0.3f).toInt())
            }

            progressCallback?.invoke(40)
            Log.i(TAG, "Copied rootfs.7z (${rootfsFile.length()} bytes)")

            // Extract using the bundled p7zip library
            val result = extract7z(rootfsFile, context.dataDir)
            
            progressCallback?.invoke(95)

            // Cleanup temp file
            rootfsFile.delete()

            // Initialize vendor properties
            initVendorProps(context)

            // Copy ROM info
            copyAssetToFile(context, ROM_INFO_FILE, File(getRootfsDir(context), ROM_INFO_FILE), null)

            val elapsed = System.currentTimeMillis() - startTime
            Log.i(TAG, "ROM extraction completed in ${elapsed}ms, result: $result")

            // Fresh extraction: let the io.twoyi path scrub run again on it.
            File(context.dataDir, ".dv_paths_patched_v1").delete()

            progressCallback?.invoke(100)

            if (result == 0) {
                Result.success(Unit)
            } else {
                Result.failure(Exception("Extraction failed with code: $result"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract ROM", e)
            Result.failure(e)
        }
    }

    /**
     * Initializes vendor properties with device-specific settings.
     */
    private fun initVendorProps(context: Context) {
        val propFile = getVendorPropFile(context)
        propFile.parentFile?.mkdirs()

        val props = Properties().apply {
            setProperty("persist.sys.language", Locale.getDefault().language)
            setProperty("persist.sys.country", Locale.getDefault().country)
            setProperty("persist.sys.timezone", TimeZone.getDefault().id)
            setProperty("ro.sf.lcd_density", context.resources.displayMetrics.densityDpi.toString())
        }

        FileWriter(propFile).use { writer ->
            props.store(writer, "DualVerse Vendor Properties")
        }
    }

    /**
     * Ensures required directories exist.
     */
    private fun ensureDirs(context: Context) {
        val rootfsDir = getRootfsDir(context)
        val devDir = File(rootfsDir, "dev")
        
        File(devDir, "input").mkdirs()
        File(devDir, "socket").mkdirs()
        File(devDir, "maps").mkdirs()
        File(context.dataDir, "socket").mkdirs()
        File(context.dataDir, "rootfs").mkdirs()
    }

    /**
     * Copies an asset file to a destination file.
     */
    private fun copyAssetToFile(
        context: Context,
        assetName: String,
        destFile: File,
        progressCallback: ((Int) -> Unit)?
    ) {
        context.assets.open(assetName).use { input ->
            BufferedInputStream(input).use { bufferedInput ->
                FileOutputStream(destFile).use { output ->
                    BufferedOutputStream(output).use { bufferedOutput ->
                        val buffer = ByteArray(8192)
                        var totalRead = 0L
                        var read: Int
                        val totalSize = bufferedInput.available().toLong()

                        while (bufferedInput.read(buffer).also { read = it } > 0) {
                            bufferedOutput.write(buffer, 0, read)
                            totalRead += read
                            progressCallback?.invoke(((totalRead * 100) / totalSize).toInt())
                        }
                    }
                }
            }
        }
    }

    /**
     * Creates a symlink to the loader library.
     */
    fun createLoaderSymlink(context: Context) {
        val loaderFile = File(context.applicationInfo.nativeLibraryDir, "libloader.so")
        val symlinkFile = File(getRootfsDir(context), "libloader.so")
        if (symlinkFile.exists()) symlinkFile.delete()
        try {
            android.system.Os.symlink(loaderFile.absolutePath, symlinkFile.absolutePath)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create loader symlink", e)
        }
    }

    /**
     * Prepares the extracted rootfs for the patched TwoYi stack:
     *
     *  - `<dataDir>/d -> <dataDir>/rootfs` — the patched libtwoyi.so boots
     *    `./init` with cwd `/data/data/com.dualverse/d` (same byte length as
     *    the upstream `/data/data/io.twoyi/rootfs`), and the goldfish render
     *    + input sockets live under that prefix.
     *  - `<dataDir>/loader64 -> libloader.so` — upstream RomManager creates
     *    this exact symlink; the container init may exec it.
     *  - Rewrites any remaining `/data/data/io.twoyi/...` literals inside the
     *    extracted rootfs (scripts, configs, guest binaries) with the same
     *    same-length substitutions used for the shipped .so files.
     *    Marker-guarded: runs once after extraction.
     */
    fun ensureTwoyiCompat(context: Context) {
        val rootfs = getRootfsDir(context)
        if (!rootfs.isDirectory) return

        // dataDir/d -> rootfs (boot cwd for the patched renderer)
        val alias = File(context.dataDir, "d")
        try {
            // Unlink whatever is there (never rootfs itself — different name),
            // then recreate. unlink fails harmlessly if the path is absent.
            android.system.Os.remove(alias.absolutePath)
        } catch (e: Exception) {
            // absent — fine
        }
        try {
            android.system.Os.symlink(rootfs.absolutePath, alias.absolutePath)
            Log.i(TAG, "Created boot alias: ${alias.absolutePath} -> ${rootfs.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create boot alias", e)
        }

        // dataDir/loader64 -> libloader.so (upstream convention)
        try {
            android.system.Os.remove(File(context.dataDir, "loader64").absolutePath)
        } catch (e: Exception) {
            // absent — fine
        }
        try {
            val loader = File(context.applicationInfo.nativeLibraryDir, "libloader.so")
            android.system.Os.symlink(loader.absolutePath, File(context.dataDir, "loader64").absolutePath)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create loader64 symlink", e)
        }

        scrubTwoyiPaths(context)
    }

    /**
     * Same-length rewrite of upstream io.twoyi paths inside the extracted
     * rootfs — byte-safe for ELF files (string tables keep their offsets):
     *   /data/data/io.twoyi/rootfs  (26) -> /data/data/com.dualverse/d  (26)
     *   /data/data/io.twoyi/log.txt (27) -> /data/data/com.dualverse/lg (27)
     */
    private fun scrubTwoyiPaths(context: Context) {
        val marker = File(context.dataDir, ".dv_paths_patched_v1")
        if (marker.exists()) return

        val replacements = listOf(
            "/data/data/io.twoyi/rootfs".toByteArray(Charsets.US_ASCII) to
                "/data/data/com.dualverse/d".toByteArray(Charsets.US_ASCII),
            "/data/data/io.twoyi/log.txt".toByteArray(Charsets.US_ASCII) to
                "/data/data/com.dualverse/lg".toByteArray(Charsets.US_ASCII)
        )
        replacements.forEach { (old, new) ->
            require(old.size == new.size) { "path rewrite must be same-length" }
        }

        val rootfs = getRootfsDir(context)
        var patchedFiles = 0
        var patchedHits = 0
        rootfs.walkTopDown().forEach { file ->
            try {
                if (!file.isFile || file.length() > 30L * 1024 * 1024) return@forEach
                val data = file.readBytes()
                var current = data
                var hits = 0
                for ((old, new) in replacements) {
                    if (containsSubArray(current, old)) {
                        current = replaceSubArray(current, old, new)
                        hits += countSubArray(data, old)
                    }
                }
                if (hits > 0) {
                    file.writeBytes(current)
                    patchedFiles++
                    patchedHits += hits
                }
            } catch (e: Exception) {
                // Unreadable/transient files are skipped — best effort.
            }
        }
        marker.writeText("files=$patchedFiles hits=$patchedHits\n")
        Log.i(TAG, "Scrubbed io.twoyi paths in rootfs: $patchedFiles file(s), $patchedHits hit(s)")
    }

    private fun containsSubArray(haystack: ByteArray, needle: ByteArray): Boolean =
        indexOfSubArray(haystack, needle) >= 0

    private fun countSubArray(haystack: ByteArray, needle: ByteArray): Int {
        var count = 0
        var i = indexOfSubArray(haystack, needle)
        while (i >= 0) {
            count++
            i = indexOfSubArray(haystack, needle, i + needle.size)
        }
        return count
    }

    private fun indexOfSubArray(haystack: ByteArray, needle: ByteArray, from: Int = 0): Int {
        if (needle.isEmpty() || haystack.size - from < needle.size) return -1
        outer@ for (i in from..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun replaceSubArray(haystack: ByteArray, needle: ByteArray, replacement: ByteArray): ByteArray {
        // Same-length replacement: mutate a copy in place.
        val out = haystack.copyOf()
        var i = indexOfSubArray(out, needle)
        while (i >= 0) {
            System.arraycopy(replacement, 0, out, i, replacement.size)
            i = indexOfSubArray(out, needle, i + replacement.size)
        }
        return out
    }

    /**
     * Extracts 7z archive using the bundled libp7zip.so (hzy/AndroidP7zip API).
     * The old `RomManager.nativeExtract7z` symbol never existed in any of the
     * shipped .so files, which made every extraction fail with an
     * UnsatisfiedLinkError; going through [P7ZipApi] resolves the real export.
     */
    private fun extract7z(archive: File, destDir: File): Int {
        return try {
            val command = "7z x \"${archive.absolutePath}\" -o\"${destDir.absolutePath}\" -y"
            Log.d(TAG, "Extracting archive with p7zip: $command")
            P7ZipApi.executeCommand(command)
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "p7zip native library not loaded", e)
            -1
        }
    }

    /**
     * Clears the ROM data (for factory reset).
     */
    fun clearRomData(context: Context): Boolean {
        return try {
            val rootfsDir = getRootfsDir(context)
            deleteDirectory(rootfsDir)
            Log.i(TAG, "Cleared ROM data")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear ROM data", e)
            false
        }
    }

    private fun deleteDirectory(dir: File): Boolean {
        if (dir.isDirectory) {
            dir.listFiles()?.forEach { file ->
                deleteDirectory(file)
            }
        }
        return dir.delete()
    }

    init {
        try {
            System.loadLibrary("p7zip")
            Log.d(TAG, "Loaded p7zip native library")
        } catch (e: UnsatisfiedLinkError) {
            Log.w(TAG, "p7zip native library not available")
        }
    }
}
