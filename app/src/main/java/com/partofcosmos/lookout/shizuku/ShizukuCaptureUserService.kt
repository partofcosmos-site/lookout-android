package com.partofcosmos.lookout.shizuku

import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Surface
import androidx.annotation.Keep
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Method
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService (UID 2000 shell) calling Android 14-17's static
 * `DisplayManager.createVirtualDisplay(name, w, h, displayIdToMirror, surface)`
 * (the scrcpy pattern). Bypasses MediaProjectionManagerService completely so
 * Samsung Native Screen Recorder and Lookout run simultaneously with ZERO mutual cancellation.
 */
class ShizukuCaptureUserService : IShizukuCaptureService.Stub {

    @Keep
    constructor() {
        initHiddenApiBypass()
    }

    private var hostContext: Context? = null

    @Keep
    constructor(context: Context) {
        hostContext = context
        initHiddenApiBypass()
    }

    @Volatile
    private var virtualDisplay: VirtualDisplay? = null
    private val lock = Any()

    private fun initHiddenApiBypass() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                HiddenApiBypass.addHiddenApiExemptions(
                    "Landroid/hardware/display/DisplayManager;",
                    "Landroid/hardware/display/VirtualDisplay;"
                )
            }.onFailure { Log.w(TAG, "HiddenApiBypass warning: ${it.message}") }
        }
    }

    override fun startMirroring(
        width: Int,
        height: Int,
        displayId: Int,
        surface: Surface?
    ): Boolean {
        if (surface == null || !surface.isValid || width <= 0 || height <= 0) return false
        synchronized(lock) {
            releaseLocked()
            return try {
                val vd = runCatching {
                    val method: Method = DisplayManager::class.java.getMethod(
                        "createVirtualDisplay",
                        String::class.java,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Surface::class.java
                    )
                    method.invoke(
                        null,
                        "LookoutShizukuMirror",
                        width,
                        height,
                        displayId,
                        surface
                    ) as? VirtualDisplay
                }.onFailure { err ->
                    Log.w(TAG, "Static DisplayManager.createVirtualDisplay failed on API ${Build.VERSION.SDK_INT}: ${err.message}", err)
                }.getOrNull() ?: createShellBoundVirtualDisplay(width, height, surface)
                virtualDisplay = vd
                vd != null
            } catch (t: Throwable) {
                Log.e(TAG, "Shizuku createVirtualDisplay failed on API ${Build.VERSION.SDK_INT}", t)
                false
            }
        }
    }

    override fun resizeMirroring(width: Int, height: Int, densityDpi: Int) {
        if (width <= 0 || height <= 0) {
            throw IllegalArgumentException("Invalid resize dimensions: ${width}x${height}")
        }
        val safeDpi = densityDpi.coerceAtLeast(160)
        synchronized(lock) {
            val vd = virtualDisplay ?: throw IllegalStateException("VirtualDisplay not active")
            try {
                vd.resize(width, height, safeDpi)
            } catch (t: Throwable) {
                Log.w(TAG, "resizeMirroring(${width}x${height}@$safeDpi) failed: ${t.message}")
                throw IllegalStateException("resizeMirroring failed: ${t.message}")
            }
        }
    }

    override fun setSurface(surface: Surface?) {
        if (surface != null && !surface.isValid) {
            throw IllegalArgumentException("Invalid target surface")
        }
        synchronized(lock) {
            val vd = virtualDisplay ?: throw IllegalStateException("VirtualDisplay not active")
            try {
                vd.surface = surface
            } catch (t: Throwable) {
                Log.w(TAG, "setSurface failed: ${t.message}")
                throw IllegalStateException("setSurface failed: ${t.message}")
            }
        }
    }

    override fun stopMirroring() {
        synchronized(lock) {
            releaseLocked()
        }
    }

    override fun getServiceUid(): Int = Process.myUid()

    override fun destroy() {
        synchronized(lock) {
            releaseLocked()
        }
        exitProcess(0)
    }

    /**
     * Android 17 (API 37) fallback: DisplayManagerService validates callingUid == packageName,
     * so wrap the Shizuku UID 2000 context with packageName="com.android.shell" and strictly omit
     * VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED (which triggers Samsung One UI 8/9 back-gesture lockouts).
     */
    private fun resolveFallbackContext(): Context? {
        hostContext?.let { return it }
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val app = atClass.getMethod("currentApplication").invoke(null) as? Context
            app ?: (atClass.getMethod("currentActivityThread").invoke(null)?.let { thread ->
                atClass.getMethod("getSystemContext").invoke(thread) as? Context
            })
        }.onFailure { err ->
            Log.w(TAG, "ActivityThread fallback context unavailable: ${err.message}")
        }.getOrNull()
    }

    private fun createShellBoundVirtualDisplay(width: Int, height: Int, surface: Surface): VirtualDisplay? {
        val base = resolveFallbackContext() ?: return null
        return runCatching {
            val shellCtx = runCatching {
                base.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY)
            }.getOrElse {
                object : ContextWrapper(base) {
                    override fun getPackageName(): String = "com.android.shell"
                    override fun getOpPackageName(): String = "com.android.shell"
                }
            }
            val dm = shellCtx.getSystemService(DisplayManager::class.java) ?: return null
            val densityDpi = base.resources?.displayMetrics?.densityDpi?.coerceAtLeast(160) ?: 320
            val safeFlags = DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR
            dm.createVirtualDisplay(
                "LookoutShizukuMirror",
                width,
                height,
                densityDpi,
                surface,
                safeFlags
            )
        }.onFailure {
            Log.w(TAG, "Android 17 shell-context createVirtualDisplay fallback failed: ${it.message}")
        }.getOrNull()
    }

    private fun releaseLocked() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
    }

    companion object {
        private const val TAG = "LookoutShizukuCapture"
    }
}
