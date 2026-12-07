package com.partofcosmos.lookout.shizuku

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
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
    private var imageReader: ImageReader? = null
    private var readerThread: HandlerThread? = null
    private var readerHandler: Handler? = null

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

    fun requestPermission(requestCode: Int = 4001) {
        runCatching {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(requestCode)
            }
        }
    }

    fun ensureBound(): Boolean {
        if (!isAvailableAndGranted()) return false
        if (serviceRef.get()?.asBinder()?.pingBinder() == true) return true
        return runCatching {
            Shizuku.bindUserService(userServiceArgs, connection)
            true
        }.getOrDefault(false)
    }

    fun startMirror(width: Int, height: Int, displayId: Int = Display.DEFAULT_DISPLAY): ImageReader? {
        val svc = serviceRef.get() ?: return null
        if (readerThread == null) {
            readerThread = HandlerThread("LookoutShizukuReader").apply { start() }
            readerHandler = Handler(readerThread!!.looper)
        }
        val old = imageReader
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        val ok = runCatching { svc.startMirroring(width, height, displayId, reader.surface) }.getOrDefault(false)
        old?.close()
        return if (ok) reader else {
            reader.close()
            imageReader = null
            null
        }
    }

    fun resizeMirror(width: Int, height: Int, densityDpi: Int): ImageReader? {
        val svc = serviceRef.get() ?: return null
        val old = imageReader
        val next = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = next
        runCatching {
            svc.setSurface(null)
            svc.resizeMirroring(width, height, densityDpi)
            svc.setSurface(next.surface)
        }
        old?.close()
        return next
    }

    fun grabLatestBitmap(): Bitmap? {
        val ir = imageReader ?: return null
        val image = runCatching { ir.acquireLatestImage() }.getOrNull() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedW = image.width + rowPadding / pixelStride
            val full = Bitmap.createBitmap(paddedW, image.height, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(buffer)
            if (rowPadding == 0) full else {
                Bitmap.createBitmap(full, 0, 0, image.width, image.height).also { full.recycle() }
            }
        } catch (_: Throwable) {
            null
        } finally {
            image.close()
        }
    }

    fun stopMirror() {
        runCatching { serviceRef.get()?.stopMirroring() }
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { readerThread?.quitSafely() }
        readerThread = null
        readerHandler = null
    }
}
