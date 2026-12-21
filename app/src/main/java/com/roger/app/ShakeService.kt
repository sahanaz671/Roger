package com.roger.app

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.*
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlin.math.sqrt

class ShakeService : Service(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private lateinit var cameraManager: CameraManager
    private var cameraId: String? = null
    private var isTorchOn = false

    private var wakeLock: PowerManager.WakeLock? = null

    private var lastShakeTime: Long = 0
    private var lastToggleTime: Long = 0
    private var shakeCount = 0
    private var sensitivityThreshold = 6.5f
    private var vibrationEnabled = true

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) {
            if (id == cameraId) {
                isTorchOn = enabled
            }
        }
    }

    // Re-register sensor when screen turns off so Android doesn't freeze it
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                accelerometer?.let {
                    sensorManager.unregisterListener(this@ShakeService)
                    sensorManager.registerListener(this@ShakeService, it, SensorManager.SENSOR_DELAY_UI)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForegroundServiceCompat()

        // Keep CPU slightly awake so the accelerometer works reliably on lock screen
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Roger::ShakeWakeLock")
        wakeLock?.acquire()

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }

        registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))

        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cameraManager.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            Log.e("Roger", "Error initializing camera: ${e.message}")
        }

        loadSensitivity()
        getSharedPreferences("RogerPrefs", Context.MODE_PRIVATE)
            .edit().putBoolean("service_enabled", true).apply()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "ACTION_UPDATE_SENSITIVITY" -> loadSensitivity()
            "ACTION_TEST_TOGGLE" -> toggleFlashlight()
            "ACTION_STOP_SERVICE" -> {
                getSharedPreferences("RogerPrefs", Context.MODE_PRIVATE)
                    .edit().putBoolean("service_enabled", false).apply()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    private fun loadSensitivity() {
        val prefs = getSharedPreferences("RogerPrefs", Context.MODE_PRIVATE)
        sensitivityThreshold = prefs.getFloat("sensitivity", 6.5f)
        vibrationEnabled = prefs.getBoolean("vibration_enabled", true)
    }

    private fun startForegroundServiceCompat() {
        val stopIntent = Intent(this, ShakeService::class.java).apply {
            action = "ACTION_STOP_SERVICE"
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Roger Active")
            .setContentText("Tap here to open settings • Shake twice for light")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setContentIntent(openPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Roger Background Service",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the shake-to-flashlight sensor active in the background."
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return

        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]

        val acceleration = sqrt((x * x + y * y + z * z).toDouble()).toFloat() - SensorManager.GRAVITY_EARTH
        val now = System.currentTimeMillis()

        if (now - lastToggleTime < 650) return

        if (acceleration > sensitivityThreshold) {
            if (now - lastShakeTime > 550) {
                shakeCount = 0
            }
            if (now - lastShakeTime > 90) {
                shakeCount++
                lastShakeTime = now
            }

            if (shakeCount >= 2) {
                shakeCount = 0
                lastToggleTime = now
                toggleFlashlight()
            }
        }
    }

    private fun toggleFlashlight() {
        val id = cameraId ?: return
        try {
            val newState = !isTorchOn
            cameraManager.setTorchMode(id, newState)
            isTorchOn = newState
            vibratePhone(newState)
        } catch (e: Exception) {
            Log.e("Roger", "Failed to toggle flashlight: ${e.message}")
        }
    }

    private fun vibratePhone(turnedOn: Boolean) {
        if (!vibrationEnabled) return

        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        if (turnedOn) {
            val pattern = longArrayOf(0, 80, 60, 120)
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            vibrator.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        super.onDestroy()
        sensorManager.unregisterListener(this)
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {}
        try {
            cameraManager.unregisterTorchCallback(torchCallback)
        } catch (_: Exception) {}
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "roger_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
