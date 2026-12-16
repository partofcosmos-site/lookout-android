package com.partofcosmos.lookout.shizuku

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.ImageReader
import android.os.Build
import android.os.IBinder
import android.view.Display
import com.partofcosmos.lookout.BuildConfig
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicReference

/**
 * App-side controller for Shizuku UID 2000 zero-interruption screen mirroring.
 * Completely bypasses MediaProjectionManagerService so Samsung Native Screen Recorder
 * and Lookout run concurrently without cancelling each other.
 */
object ShizukuCaptureManager {
    private val serviceRef = AtomicReference<IShizukuCaptureService?>(null)
    private val mirrorLock = Any()
    private var imageReader: ImageReader? = null
    private var reusableBitmap: Bitmap? = null
    private var reusableCroppedBitmap: Bitmap? = null
    private var cropCanvas: Canvas? = null
    private val cropRect = Rect()

    @Volatile
    var isConnected: Boolean = false
        private set

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(BuildConfig.APPLICATION_ID, ShizukuCaptureUserService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("lookout_shizuku")
        .tag("lookout_shizuku_v1")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service?.pingBinder() == true) {
                serviceRef.set(IShizukuCaptureService.Stub.asInterface(service))
                isConnected = true
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceRef.set(null)
            isConnected = false
        }
    }

    fun isAvailableAndGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return runCatching {
            Shizuku.pingBinder() &&
                !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun isShizukuRunning(): Boolean = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11()
    }.getOrDefault(false)

    fun isAlive(): Boolean {
        val svc = serviceRef.get() ?: return false
        val alive = runCatching { svc.asBinder().pingBinder() }.getOrDefault(false)
        if (!alive) {
            isConnected = false
            serviceRef.compareAndSet(svc, null)
        }
        return alive
    }

    fun requestPermission(requestCode: Int = 1001): Boolean {
        return runCatching {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return@runCatching false
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return@runCatching true
            Shizuku.requestPermission(requestCode)
            true
        }.getOrDefault(false)
    }

    fun ensureBound(): Boolean {
        if (!isAvailableAndGranted()) return false
        if (isAlive()) return true
        return runCatching {
            Shizuku.bindUserService(userServiceArgs, connection)
            true
        }.getOrDefault(false)
    }

    fun startMirror(width: Int, height: Int, displayId: Int = Display.DEFAULT_DISPLAY): ImageReader? {
        if (width <= 0 || height <= 0) return null
        val svc = serviceRef.get() ?: return null
        if (!runCatching { svc.asBinder().pingBinder() }.getOrDefault(false)) {
            isConnected = false
            serviceRef.compareAndSet(svc, null)
            return null
        }
        synchronized(mirrorLock) {
            val old = imageReader
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            val ok = runCatching { svc.startMirroring(width, height, displayId, reader.surface) }.getOrDefault(false)
            runCatching { old?.close() }
            return if (ok) {
                reader
            } else {
                runCatching { reader.close() }
                imageReader = null
                null
            }
        }
    }

    fun resizeMirror(width: Int, height: Int, densityDpi: Int): ImageReader? {
        if (width <= 0 || height <= 0) return null
        val svc = serviceRef.get() ?: return null
        if (!runCatching { svc.asBinder().pingBinder() }.getOrDefault(false)) {
            isConnected = false
            serviceRef.compareAndSet(svc, null)
            return null
        }
        synchronized(mirrorLock) {
            val old = imageReader
            val next = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            val resizedInPlace = runCatching {
                svc.setSurface(null)
                svc.resizeMirroring(width, height, densityDpi.coerceAtLeast(160))
                svc.setSurface(next.surface)
                true
            }.getOrDefault(false)
            val ok = if (resizedInPlace) {
                true
            } else {
                // Fallback: recreate the VirtualDisplay with the new dimensions so dead surfaces never freeze on STATIC_HOLD
                runCatching {
                    svc.startMirroring(width, height, Display.DEFAULT_DISPLAY, next.surface)
                }.getOrDefault(false)
            }
            if (!ok) {
                runCatching { next.close() }
                return null
            }
            imageReader = next
            runCatching { old?.close() }
            return next
        }
    }

    /**
     * Zero-churn capture helper: reuses internal native Bitmap buffers under [mirrorLock]
     * so callers (like LookoutCaptureService) don't allocate/recycle multi-MB Bitmaps every frame.
     * Callers MUST NOT recycle the Bitmap passed to [block] or acquire external locks inside [block].
     */
    fun <T> withLatestBitmap(block: (Bitmap) -> T): T? {
        synchronized(mirrorLock) {
            val ir = imageReader ?: return null
            val image = runCatching { ir.acquireLatestImage() }.getOrNull() ?: return null
            return try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * image.width
                val paddedW = image.width + rowPadding / pixelStride
                val full = obtainReusableFullBitmapLocked(paddedW, image.height)
                full.copyPixelsFromBuffer(buffer)
                val target = if (rowPadding == 0) {
                    full
                } else {
                    val cropped = obtainReusableCroppedBitmapLocked(image.width, image.height)
                    val canvas = cropCanvas ?: Canvas(cropped).also { cropCanvas = it }
                    cropRect.set(0, 0, image.width, image.height)
                    canvas.drawBitmap(full, cropRect, cropRect, null)
                    cropped
                }
                block(target)
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { image.close() }
            }
        }
    }

    fun grabLatestBitmap(): Bitmap? {
        synchronized(mirrorLock) {
            val ir = imageReader ?: return null
            val image = runCatching { ir.acquireLatestImage() }.getOrNull() ?: return null
            var full: Bitmap? = null
            var returned: Bitmap? = null
            return try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * image.width
                val paddedW = image.width + rowPadding / pixelStride
                full = Bitmap.createBitmap(paddedW, image.height, Bitmap.Config.ARGB_8888)
                full.copyPixelsFromBuffer(buffer)
                returned = if (rowPadding == 0) {
                    full
                } else {
                    Bitmap.createBitmap(full, 0, 0, image.width, image.height)
                }
                returned
            } catch (_: Throwable) {
                null
            } finally {
                if (full != null && full !== returned && !full.isRecycled) {
                    runCatching { full.recycle() }
                }
                runCatching { image.close() }
            }
        }
    }

    fun stopMirror() {
        synchronized(mirrorLock) {
            runCatching { serviceRef.get()?.stopMirroring() }
            runCatching { imageReader?.close() }
            imageReader = null
            recycleReusableBitmapsLocked()
            runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
            serviceRef.set(null)
            isConnected = false
        }
    }

    private fun obtainReusableFullBitmapLocked(width: Int, height: Int): Bitmap {
        val existing = reusableBitmap
        if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
            return existing
        }
        if (existing != null && !existing.isRecycled) {
            runCatching { existing.recycle() }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            reusableBitmap = it
        }
    }

    private fun obtainReusableCroppedBitmapLocked(width: Int, height: Int): Bitmap {
        val existing = reusableCroppedBitmap
        if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
            return existing
        }
        if (existing != null && !existing.isRecycled) {
            runCatching { existing.recycle() }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            reusableCroppedBitmap = it
            cropCanvas = Canvas(it)
        }
    }

    private fun recycleReusableBitmapsLocked() {
        cropCanvas = null
        reusableCroppedBitmap?.let { if (!it.isRecycled) runCatching { it.recycle() } }
        reusableCroppedBitmap = null
        reusableBitmap?.let { if (!it.isRecycled) runCatching { it.recycle() } }
        reusableBitmap = null
    }
}
