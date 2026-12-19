package com.dualverse.core.container

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.view.SurfaceView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dualverse.core.rom.RomManager
import io.twoyi.Renderer
import kotlinx.coroutines.runBlocking

/**
 * The real DualVerse container screen.
 *
 * Boots the bundled TwoYi 0.5.4 ROM (github.com/twoyi/twoyi, MPL-2.0) using
 * its own native stack:
 *
 *  1. Extract rootfs.7z on first run (RomManager, via p7zip)
 *  2. RomManager.ensureTwoyiCompat — dataDir/d -> rootfs symlink + the
 *     io.twoyi -> com.dualverse path rewrite inside the extracted rootfs
 *  3. io.twoyi.Renderer.init(surface, libloader.so, dpi, fps) — the upstream
 *     Rust entry point: spawns `./init` with $TYLOADER (real container boot)
 *     and starts the goldfish OpenGL renderer + touch input servers
 *  4. ContainerAdb connects to the container's adbd (localhost:22122) and
 *     installs/launches the requested app inside it
 *
 * The overlay text reports every stage so failures are visible instead of
 * silent; the tail of the container log (dataDir/lg) is shown on boot errors.
 */
class ContainerActivity : Activity(), View.OnTouchListener {

    companion object {
        private const val TAG = "ContainerActivity"
        const val EXTRA_PACKAGE = "com.dualverse.EXTRA_PACKAGE"

        @Volatile
        private var containerBooted = false

        fun launch(context: Context, packageName: String?) {
            val intent = Intent(context, ContainerActivity::class.java)
                .putExtra(EXTRA_PACKAGE, packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    private lateinit var surfaceView: SurfaceView
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar
    private var pendingPackage: String? = null
    private var rendererInitialized = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingPackage = intent.getStringExtra(EXTRA_PACKAGE)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }

        surfaceView = SurfaceView(this).apply {
            setOnTouchListener(this@ContainerActivity)
            visibility = View.GONE
        }

        val overlay = FrameLayout(this)
        progress = ProgressBar(this).apply { visibility = View.VISIBLE }
        statusText = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(48, 24, 48, 24)
        }
        overlay.addView(
            progress,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        overlay.addView(
            statusText,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        // SurfaceView last => drawn on top (it punches a hole); the overlay
        // sits under it visually but the status text stays readable because
        // the surface only paints where the container renders. Touches fall
        // through non-clickable views to the surface listener.
        root.addView(overlay)
        root.addView(surfaceView)
        setContentView(root)

        status("Preparing container…")
        Thread {
            prepareContainer()
        }.start()
    }

    private fun prepareContainer() {
        try {
            val ctx = applicationContext

            if (!RomManager.isRomExtracted(ctx)) {
                status("Extracting ROM (first run, one time)…")
                // extractRootfs is suspend; this runs on a plain worker thread.
                val extract = runBlocking {
                    RomManager.extractRootfs(ctx) { p ->
                        status("Extracting ROM… $p%")
                    }
                }
                if (extract.isFailure) {
                    fail("ROM extraction failed: ${extract.exceptionOrNull()?.message}")
                    return
                }
            }

            status("Linking container paths…")
            RomManager.ensureTwoyiCompat(ctx)

            status("Loading native libraries…")
            val init = try {
                com.dualverse.core.container.ContainerLoader.init(ctx)
            } catch (t: Throwable) {
                // Upstream catches Exception only; UnsatisfiedLinkError would
                // otherwise escape and crash the activity.
                Result.failure(t)
            }
            if (init.isFailure) {
                fail("Native init failed: ${init.exceptionOrNull()?.message}")
                return
            }

            runOnUiThread {
                surfaceView.visibility = View.VISIBLE
                progress.visibility = View.GONE
                status(if (containerBooted) "Container running" else "Booting container…")
                if (!rendererInitialized && surfaceView.holder.surface.isValid) {
                    initRenderer(surfaceView.holder.surface)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "prepareContainer failed", t)
            fail("Preparation failed: $t")
        }
    }

    private fun initRenderer(surface: android.view.Surface) {
        rendererInitialized = true
        val metrics = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val loaderPath = "$applicationInfo.nativeLibraryDir/libloader.so"
        try {
            // Upstream Rust entry: boots ./init ($TYLOADER=loader) + GL render + input.
            Renderer.init(surface, loaderPath, metrics.xdpi, metrics.ydpi, 60)
            Log.i(TAG, "Renderer.init called (loader=$loaderPath)")
            Thread {
                pumpAdbAndLaunch()
            }.start()
        } catch (t: Throwable) {
            Log.e(TAG, "Renderer.init failed", t)
            fail("Container boot failed: $t\n${tailOfContainerLog()}")
        }
    }

    private fun pumpAdbAndLaunch() {
        val ctx = applicationContext
        if (!containerBooted) {
            status("Waiting for container to come up…")
            val connected = ContainerAdb.connect(ctx, retries = 90)
            if (!(connected.ok && connected.output.contains("connected"))) {
                fail("Container did not start: ${connected.output.trim().take(200)}\n${tailOfContainerLog()}")
                return
            }
            containerBooted = true
        }

        val pkg = pendingPackage
        if (pkg == null) {
            status("Container running ✓ — interact with the screen")
            return
        }

        status("Container running ✓")
        try {
            if (!ContainerAdb.isInstalledInside(ctx, pkg)) {
                status("Installing $pkg into the container…")
                val install = ContainerAdb.installApk(ctx, pkg)
                if (!install.ok) {
                    fail("Install into container failed: ${install.output.trim().take(300)}")
                    return
                }
            }
            status("Launching $pkg…")
            val launch = ContainerAdb.launch(pkg, ctx)
            if (launch.ok && !launch.output.contains("No activities found")) {
                status("$pkg is running in the container ✓")
            } else {
                fail("Launch failed: ${launch.output.trim().take(300)}")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "container app setup failed", t)
            fail("Failed: $t")
        }
    }

    private fun tailOfContainerLog(): String = try {
        val log = java.io.File(applicationContext.dataDir, "lg")
        if (log.exists()) {
            "\n--- container log (tail) ---\n" + log.readText().takeLast(600)
        } else {
            ""
        }
    } catch (e: Exception) {
        ""
    }

    private fun status(message: String) {
        Log.i(TAG, message)
        runOnUiThread {
            statusText.text = message
        }
    }

    private fun fail(message: String) {
        Log.e(TAG, message)
        runOnUiThread {
            progress.visibility = View.GONE
            statusText.text = message
        }
    }

    // --- surface + input wiring (mirrors upstream Render2Activity) ---

    private val surfaceCallback = object : android.view.SurfaceHolder.Callback {
        override fun surfaceCreated(holder: android.view.SurfaceHolder) {
            if (surfaceView.visibility == View.VISIBLE && !rendererInitialized) {
                initRenderer(holder.surface)
            }
        }

        override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {
            if (rendererInitialized) {
                try {
                    Renderer.resetWindow(holder.surface, 0, 0, width, height)
                } catch (t: Throwable) {
                    Log.w(TAG, "resetWindow failed", t)
                }
            }
        }

        override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
            if (rendererInitialized) {
                try {
                    Renderer.removeWindow(holder.surface)
                } catch (t: Throwable) {
                    Log.w(TAG, "removeWindow failed", t)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        surfaceView.holder.addCallback(surfaceCallback)
    }

    override fun onStop() {
        surfaceView.holder.removeCallback(surfaceCallback)
        super.onStop()
    }

    override fun onTouch(v: View?, event: android.view.MotionEvent?): Boolean {
        if (event == null) return false
        return try {
            Renderer.handleTouch(event)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "handleTouch failed", t)
            false
        }
    }

    override fun onBackPressed() {
        // Keep the container alive (like upstream); just leave the screen.
        finish()
    }
}
