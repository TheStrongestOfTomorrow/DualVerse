package com.dualverse.core.container

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Installs and launches apps *inside* the running TwoYi container using the
 * exact recipe from upstream TwoYi's Installer.java: their prebuilt libadb.so
 * acts as the adb client against the container's adbd on localhost:22122
 * (server port 9563), with TMPDIR/HOME pointed at the app cache dir.
 *
 * Requires the container to be booted first (ContainerActivity does that via
 * io.twoyi.Renderer.init).
 */
object ContainerAdb {

    private const val TAG = "ContainerAdb"
    private const val ADB_PORT = 9563
    private const val TARGET = "localhost:22122"
    private const val CONNECT_TIMEOUT_MS = 15_000L

    data class Result(val exitCode: Int, val output: String) {
        val ok: Boolean get() = exitCode == 0
    }

    @Volatile
    private var serverStarted = false

    private fun adbPath(context: Context): String =
        File(context.applicationInfo.nativeLibraryDir, "libadb.so").absolutePath

    private fun run(context: Context, args: List<String>, timeoutSec: Long = 60): Result {
        return try {
            val command = listOf(adbPath(context), "-P", ADB_PORT.toString()) + args
            Log.d(TAG, "adb ${args.joinToString(" ")}")
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .apply {
                    // Upstream Installer.java exports these for the adb client.
                    environment()["TMPDIR"] = context.cacheDir.absolutePath
                    environment()["HOME"] = context.cacheDir.absolutePath
                }
                .start()
            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) process.destroy()
            @Suppress("DEPRECATION")
            val output = process.inputStream.bufferedReader().readText()
            val code = if (finished) process.exitValue() else -1
            Result(code, output)
        } catch (e: Exception) {
            Log.e(TAG, "adb command failed: $args", e)
            Result(-1, e.message ?: "adb execution failed")
        }
    }

    /** Starts the adb server exactly once (fire-and-forget, like upstream). */
    fun ensureServer(context: Context) {
        if (serverStarted) return
        synchronized(this) {
            if (serverStarted) return
            try {
                ProcessBuilder(adbPath(context), "-P", ADB_PORT.toString(), "nodaemon", "server")
                    .redirectErrorStream(true)
                    .redirectOutput(File(context.cacheDir, "adb-server.log"))
                    .start()
                serverStarted = true
                Log.i(TAG, "adb server started on port $ADB_PORT")
            } catch (e: Exception) {
                Log.e(TAG, "failed to start adb server", e)
            }
        }
    }

    /** Connects to the container's adbd, retrying while it boots. */
    fun connect(context: Context, retries: Int = 60): Result {
        ensureServer(context)
        var last = Result(-1, "not attempted")
        repeat(retries) { attempt ->
            last = run(context, listOf("connect", TARGET), timeoutSec = CONNECT_TIMEOUT_MS / 1000 + 5)
            val out = last.output
            if (last.ok && (out.contains("connected to") || out.contains("already connected"))) {
                Log.i(TAG, "container adb connected on attempt ${attempt + 1}")
                return last
            }
            Thread.sleep(1000)
        }
        Log.w(TAG, "container adb never connected: ${last.output}")
        return last
    }

    fun isInstalledInside(context: Context, packageName: String): Boolean {
        val result = run(context, listOf("-s", TARGET, "shell", "pm", "path", packageName), timeoutSec = 20)
        return result.ok && result.output.contains("package:")
    }

    /** Installs the host app's APK(s) into the container (splits supported). */
    fun installApk(context: Context, packageName: String): Result {
        val appInfo = try {
            context.packageManager.getApplicationInfo(packageName, 0)
        } catch (e: Exception) {
            return Result(-1, "Package not installed on this device: $packageName")
        }
        val apks = buildList {
            add(appInfo.sourceDir)
            appInfo.splitSourceDirs?.let { addAll(it) }
        }.filter { File(it).exists() }

        if (apks.isEmpty()) return Result(-1, "No APK files found for $packageName")

        val subcommand = if (apks.size > 1) {
            // Same split-install path as upstream Installer.java.
            listOf("install-multiple", "-t", "-r") + apks
        } else {
            listOf("install", "-t", "-r") + apks
        }
        val result = run(context, listOf("-s", TARGET) + subcommand, timeoutSec = 300)
        Log.i(TAG, "install $packageName -> exit=${result.exitCode} out=${result.output.take(400)}")
        return result
    }

    /** Launches the app's launcher activity inside the container. */
    fun launch(packageName: String, context: Context): Result {
        val result = run(
            context,
            listOf("-s", TARGET, "shell", "monkey", "-p", packageName, "-c", "android.intent.category.LAUNCHER", "1"),
            timeoutSec = 30
        )
        Log.i(TAG, "launch $packageName -> exit=${result.exitCode} out=${result.output.take(400)}")
        return result
    }
}
