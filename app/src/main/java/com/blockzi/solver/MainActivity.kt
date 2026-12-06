package com.blockzi.solver

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var projectionManager: MediaProjectionManager

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, "Izinkan Notifikasi agar tombol melayang tidak ditutup sistem!", Toast.LENGTH_LONG).show()
        }
    }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = Intent(this, FloatingSolverService::class.java).apply {
                putExtra("RESULT_CODE", result.resultCode)
                putExtra("DATA", result.data)
            }
            ContextCompat.startForegroundService(this, intent)
            Toast.makeText(this, "Tombol START muncul di kiri layar!", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, "Rekam layar dibatalkan", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }
        val info = TextView(this).apply {
            text = "Android 15 Setup:\n1. Aktifkan Izin Overlay\n2. Aktifkan Aksesibilitas Blockzi Solver\n3. Tekan Mulai Bot -> Pilih 'Seluruh Layar'"
            textSize = 15f
            setPadding(0, 0, 0, 40)
        }
        val btnOverlay = Button(this).apply {
            text = "1. Izin Overlay"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        val btnAcc = Button(this).apply {
            text = "2. Izin Aksesibilitas"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val btnStart = Button(this).apply {
            text = "3. Mulai Bot (Munculkan Tombol)"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Aktifkan Izin Overlay dulu!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (BlockziAccessibilityService.instance == null) {
                    Toast.makeText(this@MainActivity, "Aktifkan Aksesibilitas Blockzi Solver dulu!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
            }
        }
        layout.addView(info); layout.addView(btnOverlay); layout.addView(btnAcc); layout.addView(btnStart)
        setContentView(layout)
    }
}
