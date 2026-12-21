package com.roger.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var btnToggleService: Button
    private lateinit var btnBatteryOpt: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvSensitivity: TextView
    private lateinit var seekSensitivity: SeekBar

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            startShakeService()
        } else {
            Toast.makeText(this, "Notification permission helps keep the service alive.", Toast.LENGTH_LONG).show()
            startShakeService()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnToggleService = findViewById(R.id.btnToggleService)
        btnBatteryOpt = findViewById(R.id.btnBatteryOpt)
        tvStatus = findViewById(R.id.tvStatus)
        tvSensitivity = findViewById(R.id.tvSensitivity)
        seekSensitivity = findViewById(R.id.seekSensitivity)

        val prefs = getSharedPreferences("RogerPrefs", Context.MODE_PRIVATE)
        val savedSensitivity = prefs.getFloat("sensitivity", 15.0f)

        seekSensitivity.progress = (savedSensitivity - 8.0f).toInt().coerceIn(0, 20)
        tvSensitivity.text = "Shake Force Threshold: ${savedSensitivity.toInt()} (Lower = Easier)"

        seekSensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val threshold = 8.0f + progress
                tvSensitivity.text = "Shake Force Threshold: ${threshold.toInt()} (Lower = Easier)"
                prefs.edit().putFloat("sensitivity", threshold).apply()
                if (isServiceRunning(ShakeService::class.java)) {
                    val intent = Intent(this@MainActivity, ShakeService::class.java).apply {
                        action = "ACTION_UPDATE_SENSITIVITY"
                    }
                    startService(intent)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        btnToggleService.setOnClickListener {
            if (isServiceRunning(ShakeService::class.java)) {
                stopService(Intent(this, ShakeService::class.java))
                updateUI()
            } else {
                checkPermissionsAndStart()
            }
        }

        btnBatteryOpt.setOnClickListener {
            requestIgnoreBatteryOptimizations()
        }
    }

    override fun onResume() {
        super.onResume()
        updateUI()
    }

    private fun checkPermissionsAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        startShakeService()
    }

    private fun startShakeService() {
        val intent = Intent(this, ShakeService::class.java)
        ContextCompat.startForegroundService(this, intent)
        tvStatus.postDelayed({ updateUI() }, 300)
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!powerManager.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } else {
            Toast.makeText(this, "Battery optimization is already disabled!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateUI() {
        val running = isServiceRunning(ShakeService::class.java)
        if (running) {
            tvStatus.text = "Status: ACTIVE (Listening)"
            btnToggleService.text = "Stop Roger"
        } else {
            tvStatus.text = "Status: STOPPED"
            btnToggleService.text = "Start Roger"
        }

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (powerManager.isIgnoringBatteryOptimizations(packageName)) {
            btnBatteryOpt.text = "Battery Optimization: Unrestricted ✓"
            btnBatteryOpt.isEnabled = false
        } else {
            btnBatteryOpt.text = "Allow Unrestricted Battery Usage"
            btnBatteryOpt.isEnabled = true
        }
    }

    @Suppress("DEPRECATION")
    private fun isServiceRunning(serviceClass: Class<*>): Boolean {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        for (service in manager.getRunningServices(Int.MAX_VALUE)) {
            if (serviceClass.name == service.service.className) {
                return true
            }
        }
        return false
    }
}
