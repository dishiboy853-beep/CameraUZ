package com.camerauz.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var endpoint: EditText
    private lateinit var room: EditText
    private lateinit var status: TextView

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.CAMERA] == true
        status.text = if (granted) "Kamera ruxsati berildi. Connect tugmasini bosing."
        else "Kamera ruxsati kerak."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 48, 36, 32)
        }
        layout.addView(TextView(this).apply {
            text = "CameraUZ Agent"
            textSize = 26f
        })
        layout.addView(TextView(this).apply {
            text = "Mac server manzili va 6 xonali Room ID kiriting."
            textSize = 14f
        })
        endpoint = EditText(this).apply {
            hint = "ws://192.168.1.10:8000/ws/phone"
            setSingleLine(true)
        }
        room = EditText(this).apply {
            hint = "Room ID (masalan 123456)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        status = TextView(this).apply { text = "Ulanish uchun ruxsat bering."; textSize = 13f }
        val connect = Button(this).apply {
            text = "Connect"
            setOnClickListener { startCameraAgent() }
        }
        val disconnect = Button(this).apply {
            text = "Disconnect"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CameraService::class.java))
                status.text = "Ulanish uzildi."
            }
        }
        layout.addView(endpoint); layout.addView(room); layout.addView(connect)
        layout.addView(disconnect); layout.addView(status)
        setContentView(layout)
        requestNeededPermissions()
    }

    private fun requestNeededPermissions() {
        val permissions = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        if (permissions.any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }) {
            permissionLauncher.launch(permissions.toTypedArray())
        }
    }

    private fun startCameraAgent() {
        val base = endpoint.text.toString().trim().trimEnd('/')
        val code = room.text.toString().trim()
        if (!base.startsWith("ws://") && !base.startsWith("wss://")) {
            status.text = "Server manzili ws:// yoki wss:// bilan boshlanishi kerak."
            return
        }
        if (!code.matches(Regex("\\d{6}"))) {
            status.text = "Room ID 6 ta raqamdan iborat bo'lishi kerak."
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions()
            return
        }
        val fullUrl = "$base/$code"
        val intent = Intent(this, CameraService::class.java).apply {
            action = CameraService.ACTION_START
            putExtra(CameraService.EXTRA_URL, fullUrl)
        }
        ContextCompat.startForegroundService(this, intent)
        status.text = "Ulanish boshlandi. Doimiy bildirishnomani ko'ring."
    }
}
