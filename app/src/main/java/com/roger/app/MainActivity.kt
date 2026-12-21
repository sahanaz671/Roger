package com.roger.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ComponentName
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
import com.google.android.material.switchmaterial.SwitchMaterial

class MainActivity : AppCompatActivity() {

    private lateinit var btnToggleService: Button
    private lateinit var btnTestTorch: Button
    private lateinit var btnBatteryOpt: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvSensitivity: TextView
    private lateinit var seekSensitivity: SeekBar
    private lateinit var switchVibration: SwitchMaterial
    private lateinit var switchHideIcon: SwitchMaterial

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        startShakeService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnToggleService = findViewById(R.id.btnToggleService)
        btnTestTorch = findViewById(R.id.btnTestTorch)
        btnBatteryOpt = findViewById(R.id.btnBatteryOpt)
        tvStatus = findViewById(R.id.tvStatus)
        tvSensitivity = findViewById(R.id.tvSensitivity)
        seekSensitivity = findViewById(R.id.seekSensitivity)
        switchVibration = findViewById(R.id.switchVibration)
        switchHideIcon = findViewById(R.id.switchHideIcon)

        val prefs = getSharedPreferences("RogerPrefs", Context.MODE_PRIVATE)
        val savedSensitivity = prefs.getFloat("sensitivity", 6.5f)
        val savedVibration = prefs.getBoolean("vibration_enabled", true)

        // Sensitivity range: 3.0f (Super Easy) to 15.0f (Firm)
        seekSensitivity.max = 12
        seekSensitivity.progress = (savedSensitivity - 3.0f).toInt().coerceIn(0, 12)
        tvSensitivity.text = "Shake Force: ${String.format("%.1f", savedSensitivity)} (Lower = Easier)"

        seekSensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val threshold = 3.0f + progress
                tvSensitivity.text = "Shake Force: ${String.format("%.1f", threshold)} (Lower = Easier)"
                prefs.edit().putFloat("sensitivity", threshold).apply()
                notifyServiceConfigChanged()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // Vibration On/Off Switch
        switchVibration.isChecked = savedVibration
        switchVibration.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("vibration_enabled", isChecked).apply()
            notifyServiceConfigChanged()
            Toast.makeText(
                this,
                if (isChecked) "Vibration turned ON" else "Vibration turned OFF",
                Toast.LENGTH_SHORT
            ).show()
        }

        // Hide App Icon Switch
        val componentName = ComponentName(this, MainActivity::class.java)
        val currentState = packageManager.getComponentEnabledSetting(componentName)
        switchHideIcon.isChecked = currentState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED

        switchHideIcon.setOnCheckedChangeListener { _, isChecked ->
            val newState = if (isChecked) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }
            packageManager.setComponentEnabledSetting(
                componentName,
                newState,
                PackageManager.DONT_KILL_APP
            )
            Toast.makeText(
                this,
                if (isChecked) "App icon hidden! Open Roger from its notification." else "App icon is now visible.",
                Toast.LENGTH_LONG
            ).show()
        }

        btnToggleService.setOnClickListener {
            if (isServiceRunning(ShakeService::class.java)) {
                stopService(Intent(this, ShakeService::class.java))
                updateUI()
            } else {
                checkPermissionsAndStart()
            }
        }

        btnTestTorch.setOnClickListener {
            val intent = Intent(this, ShakeService::class.java).apply {
                action = "ACTION_TEST_TOGGLE"
            }
            ContextCompat.startForegroundService(this, intent)
        }

        btnBatteryOpt.setOnClickListener {
            requestIgnoreBatteryOptimizations()
        }
    }

    private fun notifyServiceConfigChanged() {
        if (isServiceRunning(ShakeService::class.java)) {
            val intent = Intent(this, ShakeService::class.java).apply {
                action = "ACTION_UPDATE_SENSITIVITY"
            }
            startService(intent)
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
            tvStatus.text = "● ACTIVE & LISTENING"
            tvStatus.setTextColor(0xFF4CAF50.toInt())
            btnToggleService.text = "Stop Roger"
        } else {
            tvStatus.text = "● STOPPED"
            tvStatus.setTextColor(0xFFF44336.toInt())
            btnToggleService.text = "Start Roger"
        }

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (powerManager.isIgnoringBatteryOptimizations(packageName)) {
            btnBatteryOpt.text = "Battery: Unrestricted ✓"
            btnBatteryOpt.isEnabled = false
        } else {
            btnBatteryOpt.text = "Allow Unrestricted Battery"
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
