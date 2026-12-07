package com.partofcosmos.lookout.shizuku

import android.content.Context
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

    @Keep
    constructor(@Suppress("UNUSED_PARAMETER") context: Context) {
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
                val method: Method = DisplayManager::class.java.getMethod(
                    "createVirtualDisplay",
                    String::class.java,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Surface::class.java
                )
                val vd = method.invoke(
                    null,
                    "LookoutShizukuMirror",
                    width,
                    height,
                    displayId,
                    surface
                ) as? VirtualDisplay
                virtualDisplay = vd
                vd != null
            } catch (t: Throwable) {
                Log.e(TAG, "Shizuku createVirtualDisplay failed on API ${Build.VERSION.SDK_INT}", t)
                false
            }
        }
    }

    override fun resizeMirroring(width: Int, height: Int, densityDpi: Int) {
        synchronized(lock) {
            runCatching { virtualDisplay?.resize(width, height, densityDpi) }
        }
    }

    override fun setSurface(surface: Surface?) {
        synchronized(lock) {
            runCatching { virtualDisplay?.surface = surface }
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

    private fun releaseLocked() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
    }

    companion object {
        private const val TAG = "LookoutShizukuCapture"
    }
}
