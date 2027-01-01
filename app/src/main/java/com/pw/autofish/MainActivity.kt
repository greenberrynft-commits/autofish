package com.pw.autofish

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val ll = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 80, 40, 40) }
        fun btn(t: String, f: () -> Unit) { ll.addView(Button(this).apply { text = t; setOnClickListener { f() } }) }
        btn("1) Aktifkan Accessibility") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        btn("2) Izinkan Overlay") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        btn("3) MULAI BOT") { mulai() }
        ll.addView(TextView(this).apply { text = "Setelah mulai, buka Pixel Worlds (landscape) di spot fishing." })
        setContentView(ll)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun mulai() {
        if (TapService.i == null) { toast("Aktifkan accessibility dulu (tombol 1)"); return }
        if (!Settings.canDrawOverlays(this)) { toast("Izinkan overlay dulu (tombol 2)"); return }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(mpm.createScreenCaptureIntent(), 7)
    }

    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        if (rc == 7 && res == RESULT_OK && data != null) {
            val i = Intent(this, BotService::class.java).putExtra("code", res).putExtra("data", data)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            toast("Bot jalan! Buka game sekarang.")
            moveTaskToBack(true)
        } else toast("Izin screen capture ditolak")
    }
}
