package com.pw.autofish

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class BotService : Service() {
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vdisplay: VirtualDisplay? = null
    private var overlayRoot: LinearLayout? = null
    private var lureBtn: Button? = null
    private val thread = HandlerThread("bot").apply { start() }
    private lateinit var h: Handler
    private var lastCast = 0L
    private var lastStrike = 0L
    private var lastTake = 0L
    private var lastMove = 0L
    private var lastNet = 0L
    private var fish = 0
    private var castTries = 0
    private var prevFx = -1f
    private var prevT = 0L
    private var vel = 0f
    private var nFrame = 0
    private var sumProc = 0L
    private var sumGap = 0L
    private var lastFrame = 0L
    private var autoLure = false
    private var lureDone = false
    private var lureStage = 0
    private var lureAt = 0L

    companion object {
        const val LEAD = 0.18f
        const val DEADZONE = 6f
        const val HOLD_MIN = 40L
        const val HOLD_MAX = 140L
        val WATER = intArrayOf(600, 420)
        val ROD_SLOT = intArrayOf(697, 545)
        val LURE_BOX = intArrayOf(1170, 281)
        val LURE_SLOT = intArrayOf(640, 300)
        val LURE_CLOSE = intArrayOf(640, 520)
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        h = Handler(thread.looper)
        val data = i?.getParcelableExtra<Intent>("data")
        val code = i?.getIntExtra("code", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val ch = NotificationChannel("bot", "Bot", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        val n = Notification.Builder(this, "bot")
            .setContentTitle("AutoFish jalan")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, h)
        val dm = resources.displayMetrics
        val w = max(dm.widthPixels, dm.heightPixels) / 2
        val hh = min(dm.widthPixels, dm.heightPixels) / 2
        reader = ImageReader.newInstance(w, hh, PixelFormat.RGBA_8888, 2)
        vdisplay = projection?.createVirtualDisplay(
            "cap", w, hh, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, h
        )
        reader!!.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                frame(img)
            } catch (e: Exception) {
                Log.e("AutoFish", "frame", e)
            } finally {
                img.close()
            }
        }, h)
        addOverlay()
        return START_NOT_STICKY
    }

    private fun addOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val d = resources.displayMetrics.density
        val lp = WindowManager.LayoutParams(
            (250 * d).toInt(), (48 * d).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = 8
        lp.y = 8
        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val stop = Button(this).apply {
            text = "STOP"
            setBackgroundColor(0xCCFF4444.toInt())
            setOnClickListener { stopSelf() }
        }
        lureBtn = Button(this).apply {
            text = "LURE: OFF"
            setBackgroundColor(0xCC666666.toInt())
            setOnClickListener {
                autoLure = !autoLure
                lureDone = false
                lureStage = 0
                text = if (autoLure) "LURE: ON" else "LURE: OFF"
                setBackgroundColor(if (autoLure) 0xCC44AA44.toInt() else 0xCC666666.toInt())
            }
        }
        root.addView(stop)
        root.addView(lureBtn)
        overlayRoot = root
        wm.addView(root, lp)
    }

    private fun lureStep(t0: Long) {
        fun tapRef(p: IntArray) = TapService.i?.tap(p[0].toFloat(), p[1].toFloat())
        when (lureStage) {
            0 -> {
                lureStage = 1
                lureAt = t0
                tapRef(LURE_BOX)
            }
            1 -> if (t0 - lureAt > 800) {
                lureStage = 2
                lureAt = t0
                tapRef(LURE_SLOT)
            }
            2 -> if (t0 - lureAt > 600) {
                lureStage = 3
                lureAt = t0
                tapRef(LURE_CLOSE)
            }
            3 -> if (t0 - lureAt > 600) {
                lureStage = 0
                lureDone = true
                Log.i("AutoFish", "Lure dipilih")
            }
        }
    }

    private fun frame(img: Image) {
        val t0 = SystemClock.elapsedRealtime()
        val w = img.width
        val ht = img.height
        val pl = img.planes[0]
        val st = pl.rowStride
        val buf = pl.buffer
        val px = ByteArray(buf.remaining())
        buf.get(px)
        val sx = w / 1280f
        val sy = ht / 592f
        fun X(v: Int) = (v * sx).toInt()
        fun Y(v: Int) = (v * sy).toInt()
        fun R(x: Int, y: Int) = px[y * st + x * 4].toInt() and 255
        fun G(x: Int, y: Int) = px[y * st + x * 4 + 1].toInt() and 255
        fun B(x: Int, y: Int) = px[y * st + x * 4 + 2].toInt() and 255
        fun lime(x: Int, y: Int): Boolean {
            val r = R(x, y)
            val g = G(x, y)
            val b = B(x, y)
            return g > 150 && g - r > 40 && g - b > 60
        }
        fun frac(x0: Int, y0: Int, x1: Int, y1: Int, step: Int, c: (Int, Int) -> Boolean): Float {
            var n = 0
            var t = 0
            var y = y0
            while (y < y1) {
                var x = x0
                while (x < x1) {
                    t++
                    if (c(x, y)) n++
                    x += step
                }
                y += step
            }
            return if (t == 0) 0f else n.toFloat() / t
        }
        fun cx(c: (Int, Int) -> Boolean): Float? {
            var mn = -1
            var mx = -1
            var x = X(355)
            while (x < X(925)) {
                var y = Y(80)
                while (y < Y(116)) {
                    if (c(x, y)) {
                        if (mn < 0) mn = x
                        mx = x
                        break
                    }
                    y += 2
                }
                x += 2
            }
            return if (mn < 0) null else (mn + mx) / 2f
        }
        val hookX = X(1137).toFloat()
        val hookY = Y(505).toFloat()
        val hookGreen = frac(X(1105), Y(473), X(1170), Y(537), 3) { x, y -> lime(x, y) } > 0.3f
        val keluar = frac(X(96), Y(394), X(120), Y(417), 2) { x, y ->
            R(x, y) > 140 && G(x, y) < 90 && B(x, y) < 90
        } > 0.3f
        if (frac(X(585), Y(463), X(695), Y(492), 3) { x, y -> lime(x, y) } > 0.5f) {
            if (t0 - lastTake > 1500) {
                lastTake = t0
                fish++
                Log.i("AutoFish", "Ikan ke-$fish")
                TapService.i?.tap(X(640).toFloat(), Y(477).toFloat())
            }
            prevFx = -1f
            vel = 0f
            return
        }
        if (frac(X(360), Y(80), X(920), Y(116), 4) { x, y -> B(x, y) > 150 && R(x, y) < 90 } > 0.5f) {
            if (hookGreen) {
                if (t0 - lastNet > 800) {
                    lastNet = t0
                    TapService.i?.tap(hookX, hookY)
                }
                return
            }
            val gx = cx { x, y -> lime(x, y) }
            val dx = cx { x, y -> R(x, y) < 80 && G(x, y) < 80 && B(x, y) < 110 }
            if (dx != null) {
                if (prevFx >= 0f) {
                    val dt = (t0 - prevT) / 1000f
                    if (dt > 0.001f) vel = vel * 0.6f + ((dx - prevFx) / dt) * 0.4f
                }
                prevFx = dx
                prevT = t0
            }
            if (gx != null && dx != null && t0 - lastMove > 70) {
                lastMove = t0
                val aim = (dx + vel * LEAD).coerceIn(X(360).toFloat(), X(920).toFloat())
                val err = aim - gx
                if (abs(err) > DEADZONE * sx) {
                    val hold = (abs(err) / sx * 1.1f).toLong().coerceIn(HOLD_MIN, HOLD_MAX)
                    if (err < 0) TapService.i?.tap(X(137).toFloat(), Y(505).toFloat(), hold)
                    else TapService.i?.tap(X(263).toFloat(), Y(505).toFloat(), hold)
                }
            }
            return
        }
        prevFx = -1f
        vel = 0f
        if (hookGreen) {
            if (t0 - lastStrike > 800) {
                lastStrike = t0
                TapService.i?.tap(hookX, hookY)
            }
            return
        }
        if (keluar) {
            castTries = 0
            return
        }
        if (autoLure && !lureDone) {
            lureStep(t0)
            return
        }
        if (t0 - lastCast > 2500) {
            lastCast = t0
            castTries++
            if (castTries >= 4) {
                Log.e("AutoFish", "Umpan habis / rod belum dipilih - bot berhenti")
                stopSelf()
                return
            }
            TapService.i?.tap(X(ROD_SLOT[0]).toFloat(), Y(ROD_SLOT[1]).toFloat())
            h.postDelayed({
                TapService.i?.tap(X(WATER[0]).toFloat(), Y(WATER[1]).toFloat())
            }, 350)
        }
        val proc = SystemClock.elapsedRealtime() - t0
        if (lastFrame > 0) sumGap += t0 - lastFrame
        lastFrame = t0
        sumProc += proc
        nFrame++
        if (nFrame >= 60) {
            Log.i("AutoFish", "proses " + (sumProc / nFrame) + "ms | interval " + (sumGap / nFrame) + "ms")
            nFrame = 0
            sumProc = 0
            sumGap = 0
        }
    }

    override fun onDestroy() {
        try {
            overlayRoot?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        } catch (e: Exception) {
            Log.e("AutoFish", "overlay", e)
        }
        vdisplay?.release()
        reader?.close()
        projection?.stop()
        thread.quitSafely()
        super.onDestroy()
    }
}
