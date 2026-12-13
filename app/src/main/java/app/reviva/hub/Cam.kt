package app.reviva.hub

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import java.io.ByteArrayOutputStream

/** Câmera IP: guarda o último quadro em JPEG; o painel busca /api/app/cam/snapshot várias vezes por segundo. */
object Cam {
    @Volatile var latest: ByteArray? = null
    @Volatile var lastAt = 0L
    @Volatile var running = false
    @Volatile var error = ""
    @Volatile var rotation = 0
    @Volatile var front = false
    @Volatile var fps = 0
    @Volatile var sizeText = ""
    private var fCount = 0
    private var fStart = 0L
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var lastFrame = 0L

    fun granted(ctx: Context) =
        Build.VERSION.SDK_INT < 23 || ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    @Synchronized
    fun start(ctx: Context, useFront: Boolean, maxW: Int = 640) {
        stop()
        error = ""
        if (!granted(ctx)) throw Exception("conceda a permissão da câmera no aplicativo CellHost e tente de novo")
        val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val want = if (useFront) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val id = mgr.cameraIdList.firstOrNull { mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == want }
            ?: mgr.cameraIdList.firstOrNull() ?: throw Exception("este aparelho não tem câmera")
        val ch = mgr.getCameraCharacteristics(id)
        rotation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        front = useFront
        val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888)
        val size = sizes?.filter { it.width <= maxW && it.height <= maxW * 3 / 4 + 8 }?.maxByOrNull { it.width * it.height }
            ?: sizes?.minByOrNull { it.width * it.height } ?: throw Exception("a câmera não tem formato compatível")
        sizeText = size.width.toString() + "x" + size.height
        fps = 0; fCount = 0; fStart = System.currentTimeMillis()
        // Faixa de quadros por segundo: sem isso alguns aparelhos escolhem exposição longa e caem para 5 a 8 fps.
        val fpsRange = try {
            ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.filter { it.upper in 15..30 && it.lower <= 15 }
                ?.maxWithOrNull(compareBy({ it.upper }, { it.lower }))
        } catch (_: Exception) { null }
        val t = HandlerThread("CellHost-Cam").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        reader = r
        r.setOnImageAvailableListener({ rd ->
            val img = try { rd.acquireLatestImage() } catch (_: Exception) { null }
            if (img != null) {
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastFrame >= 50) {
                        lastFrame = now; latest = jpeg(img); lastAt = now
                        fCount++
                        if (now - fStart >= 2000) { fps = (fCount * 1000L / (now - fStart)).toInt(); fCount = 0; fStart = now }
                    }
                } catch (_: Exception) {
                } finally { img.close() }
            }
        }, h)
        running = true
        try {
            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    device = cam
                    try {
                        cam.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                session = s
                                try {
                                    val rq = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                    rq.addTarget(r.surface)
                                    if (fpsRange != null) try { rq.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange) } catch (_: Exception) {}
                                    try { rq.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) } catch (_: Exception) {}
                                    s.setRepeatingRequest(rq.build(), null, h)
                                } catch (e: Exception) { error = "falha ao iniciar a captura: " + (e.message ?: "") }
                            }
                            override fun onConfigureFailed(s: CameraCaptureSession) { error = "falha ao configurar a câmera" }
                        }, h)
                    } catch (e: Exception) { error = "falha ao abrir a sessão: " + (e.message ?: "") }
                }
                override fun onDisconnected(cam: CameraDevice) { cam.close(); running = false; error = "câmera desconectada (talvez em uso por outro app)" }
                override fun onError(cam: CameraDevice, e: Int) { cam.close(); running = false; error = "erro da câmera (código $e)" }
            }, h)
        } catch (e: SecurityException) {
            stop()
            throw Exception("sem permissão da câmera")
        }
    }

    @Synchronized
    fun stop() {
        running = false
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { thread?.quitSafely() } catch (_: Exception) {}
        session = null; device = null; reader = null; thread = null
        latest = null
    }

    private fun jpeg(img: Image): ByteArray {
        val w = img.width
        val h = img.height
        val y = img.planes[0]
        val u = img.planes[1]
        val v = img.planes[2]
        val out = ByteArray(w * h * 3 / 2)
        val yb = y.buffer
        var pos = 0
        for (row in 0 until h) {
            yb.position(row * y.rowStride)
            yb.get(out, pos, w)
            pos += w
        }
        val ub = u.buffer
        val vb = v.buffer
        var o = w * h
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                out[o++] = vb.get(row * v.rowStride + col * v.pixelStride)
                out[o++] = ub.get(row * u.rowStride + col * u.pixelStride)
            }
        }
        val baos = ByteArrayOutputStream()
        YuvImage(out, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 55, baos)
        return baos.toByteArray()
    }
}
