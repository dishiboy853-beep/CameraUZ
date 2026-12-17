package com.camerauz.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.ImageFormat
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import android.graphics.YuvImage
import android.graphics.Rect

class CameraService : Service(), LifecycleOwner {
    companion object {
        const val ACTION_START = "com.camerauz.agent.START"
        const val ACTION_STOP = "com.camerauz.agent.STOP"
        const val EXTRA_URL = "ws_url"
        private const val CHANNEL = "camerauz_camera"
        private const val NOTIFICATION_ID = 2401
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle get() = lifecycleRegistry
    private val executor = Executors.newSingleThreadExecutor()
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private var socket: WebSocket? = null
    private var camera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var frontCamera = false
    private var torchEnabled = false
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var lastFrameAt = 0L

    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.currentState.let { lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_CREATE) }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification())
        if (lifecycleRegistry.currentState == androidx.lifecycle.Lifecycle.State.CREATED) {
            lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_RESUME)
        }
        val url = intent?.getStringExtra(EXTRA_URL)
        if (!url.isNullOrBlank()) connectSocket(url)
        acquireWakeLock()
        startCamera()
        return START_STICKY
    }

    private fun connectSocket(url: String) {
        socket?.close(1000, "reconnect")
        socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"type":"status","connected":true}""")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    when (msg.optString("type")) {
                        "switch_camera" -> switchCamera()
                        "torch" -> setTorch(msg.optBoolean("enabled"))
                    }
                } catch (_: Exception) {}
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}
        })
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                cameraProvider = future.get()
                bindCamera()
            } catch (_: Exception) {}
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera() {
        val provider = cameraProvider ?: return
        val selector = if (frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val analysis = ImageAnalysis.Builder()
            .setTargetResolution(android.util.Size(1280, 720))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(executor) { image ->
            val now = System.currentTimeMillis()
            if (now - lastFrameAt >= 250) {
                lastFrameAt = now
                sendFrame(image)
            }
            image.close()
        }
        try {
            provider.unbindAll()
            camera = provider.bindToLifecycle(this, selector, analysis)
        } catch (_: Exception) {}
    }

    private fun switchCamera() {
        frontCamera = !frontCamera
        ContextCompat.getMainExecutor(this).execute { bindCamera() }
    }

    private fun setTorch(enabled: Boolean) {
        torchEnabled = enabled
        ContextCompat.getMainExecutor(this).execute {
            try { camera?.cameraControl?.enableTorch(enabled) } catch (_: Exception) {}
        }
    }

    private fun sendFrame(image: ImageProxy) {
        try {
            val nv21 = yuv420ToNv21(image)
            val yuv = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
            val out = ByteArrayOutputStream()
            yuv.compressToJpeg(Rect(0, 0, image.width, image.height), 72, out)
            val encoded = android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
            socket?.send(JSONObject().put("type", "frame").put("data", encoded).toString())
        } catch (_: Exception) {}
    }

    private fun yuv420ToNv21(image: ImageProxy): ByteArray {
        val y = image.planes[0]; val u = image.planes[1]; val v = image.planes[2]
        val width = image.width; val height = image.height
        val out = ByteArray(width * height * 3 / 2)
        var pos = 0
        val yBuffer = y.buffer
        for (row in 0 until height) for (col in 0 until width) {
            out[pos++] = yBuffer.get(row * y.rowStride + col * y.pixelStride)
        }
        val uBuffer = u.buffer; val vBuffer = v.buffer
        for (row in 0 until height / 2) for (col in 0 until width / 2) {
            out[pos++] = vBuffer.get(row * v.rowStride + col * v.pixelStride)
            out[pos++] = uBuffer.get(row * u.rowStride + col * u.pixelStride)
        }
        return out
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CameraUZ::CameraWakeLock")
            wakeLock?.acquire(10 * 60 * 60 * 1000L)
        } catch (_: Exception) {}
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "CameraUZ camera", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(): Notification {
        val stopIntent = Intent(this, CameraService::class.java).apply { action = ACTION_STOP }
        val pending = PendingIntent.getService(this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("CameraUZ faol")
            .setContentText("Kamera oqimi faol. Tugatish uchun Disconnect bosing.")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Uzish", pending)
            .build()
    }

    override fun onDestroy() {
        try { cameraProvider?.unbindAll() } catch (_: Exception) {}
        socket?.close(1000, "user disconnected")
        if (wakeLock?.isHeld == true) wakeLock?.release()
        lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_DESTROY)
        executor.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
