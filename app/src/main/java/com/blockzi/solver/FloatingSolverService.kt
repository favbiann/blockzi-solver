package com.blockzi.solver

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.Toast
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class FloatingSolverService : Service() {
    private lateinit var windowManager: WindowManager
    private var floatBtn: Button? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenW = 1080
    private var screenH = 2400
    private var screenDpi = 420
    @Volatile private var isRunning = false
    @Volatile private var serviceAlive = true

    data class Piece(val slot: Int, val startX: Float, val startY: Float, val matrix: Array<IntArray>, val rows: Int, val cols: Int)
    data class MoveStep(val piece: Piece, val r: Int, val c: Int, val lines: Int)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForegroundNotification()
            setupFloatingButton()

            val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
            val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("DATA", Intent::class.java)
            else @Suppress("DEPRECATION") intent?.getParcelableExtra("DATA")

            if (resultCode == Activity.RESULT_OK && data != null) {
                val pm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                mediaProjection = pm.getMediaProjection(resultCode, data)
                mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        isRunning = false
                    }
                }, null)
                setupVirtualDisplay()
                startSolverLoop()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Error Service: ${e.message}", Toast.LENGTH_LONG).show()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "blockzi_solver_channel"
        val channel = NotificationChannel(channelId, "Blockzi Solver", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notif = Notification.Builder(this, channelId)
            .setContentTitle("Blockzi Solver Aktif")
            .setContentText("Tekan tombol START di layar game")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, notif)
        }
    }

    private fun setupFloatingButton() {
        if (floatBtn != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(metrics)
        screenW = metrics.widthPixels; screenH = metrics.heightPixels; screenDpi = metrics.densityDpi

        floatBtn = Button(this).apply {
            text = "START"
            setBackgroundColor(Color.parseColor("#00A859"))
            setTextColor(Color.WHITE)
            setOnClickListener {
                isRunning = !isRunning
                text = if (isRunning) "STOP" else "START"
                setBackgroundColor(Color.parseColor(if (isRunning) "#D93025" else "#00A859"))
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 260 }
        windowManager.addView(floatBtn, params)
    }

    private fun setupVirtualDisplay() {
        imageReader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "BlockziCapture", screenW, screenH, screenDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, null
        )
    }

    private fun grabBitmap(): Bitmap? {
        val img = imageReader?.acquireLatestImage() ?: return null
        val planes = img.planes
        val buffer = planes[0].buffer
        val pixelStride = planes[0].pixelStride
        val rowStride = planes[0].rowStride
        val rowPadding = rowStride - pixelStride * screenW
        val bmp = Bitmap.createBitmap(screenW + rowPadding / pixelStride, screenH, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(buffer)
        img.close()
        return Bitmap.createBitmap(bmp, 0, 0, screenW, screenH)
    }

    private fun isBlockPixel(pixel: Int): Boolean {
        val r = Color.red(pixel); val g = Color.green(pixel); val b = Color.blue(pixel)
        val maxC = max(r, max(g, b)); val minC = min(r, min(g, b))
        return (r > 130 || g > 150 || b > 195) && (maxC - minC) > 45
    }

    private fun startSolverLoop() {
        thread(start = true) {
            while (serviceAlive) {
                if (!isRunning) {
                    Thread.sleep(250)
                } else {
                    val bmp = grabBitmap()
                    if (bmp == null) {
                        Thread.sleep(150)
                    } else {
                        val left = screenW * 0.019f
                        val right = screenW * 0.981f
                        val cellSize = (right - left) / 8f
                        val top = screenH * 0.228f

                        val grid = Array(8) { IntArray(8) }
                        for (r in 0 until 8) for (c in 0 until 8) {
                            val cx = (left + (c + 0.5f) * cellSize).roundToInt().coerceIn(0, screenW - 1)
                            val cy = (top + (r + 0.5f) * cellSize).roundToInt().coerceIn(0, screenH - 1)
                            grid[r][c] = if (isBlockPixel(bmp.getPixel(cx, cy))) 1 else 0
                        }

                        val pieces = readDockPieces(bmp, cellSize)
                        bmp.recycle()
                        if (pieces.isEmpty()) {
                            Thread.sleep(300)
                        } else {
                            val plan = findBestSequence(grid, pieces)
                            if (plan.isNullOrEmpty()) {
                                Thread.sleep(800)
                            } else {
                                val acc = BlockziAccessibilityService.instance
                                if (acc != null) {
                                    for (step in plan) {
                                        if (!isRunning) break
                                        val targetX = left + (step.c + step.piece.cols / 2f) * cellSize
                                        val targetY = top + (step.r + step.piece.rows / 2f) * cellSize + cellSize * 1.25f
                                        acc.dragPiece(step.piece.startX, step.piece.startY, targetX, targetY)
                                        Thread.sleep(320)
                                    }
                                }
                                Thread.sleep(350)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun readDockPieces(bmp: Bitmap, cellSize: Float): List<Piece> {
        val miniCell = cellSize * 0.45f
        val slotCentersX = floatArrayOf(screenW * 0.175f, screenW * 0.50f, screenW * 0.825f)
        val list = mutableListOf<Piece>()

        for (s in 0 until 3) {
            val scx = slotCentersX[s]
            val minX = (scx - screenW * 0.135f).roundToInt().coerceAtLeast(0)
            val maxX = (scx + screenW * 0.135f).roundToInt().coerceAtMost(screenW - 1)
            val minY = (screenH * 0.692f).roundToInt().coerceAtLeast(0)
            val maxY = (screenH * 0.785f).roundToInt().coerceAtMost(screenH - 1)

            var bx1 = Int.MAX_VALUE; var by1 = Int.MAX_VALUE
            var bx2 = Int.MIN_VALUE; var by2 = Int.MIN_VALUE; var found = false

            for (y in minY..maxY step 3) for (x in minX..maxX step 3) {
                if (isBlockPixel(bmp.getPixel(x, y))) {
                    found = true
                    if (x < bx1) bx1 = x; if (x > bx2) bx2 = x
                    if (y < by1) by1 = y; if (y > by2) by2 = y
                }
            }
            if (!found || (bx2 - bx1) < 15 || (by2 - by1) < 15) continue

            val cols = ((bx2 - bx1) / miniCell).roundToInt().coerceIn(1, 5)
            val rows = ((by2 - by1) / miniCell).roundToInt().coerceIn(1, 5)
            val cw = (bx2 - bx1).toFloat() / cols; val ch = (by2 - by1).toFloat() / rows
            val matrix = Array(rows) { IntArray(cols) }; var count = 0

            for (r in 0 until rows) for (c in 0 until cols) {
                val px = (bx1 + (c + 0.5f) * cw).roundToInt().coerceIn(0, screenW - 1)
                val py = (by1 + (r + 0.5f) * ch).roundToInt().coerceIn(0, screenH - 1)
                if (isBlockPixel(bmp.getPixel(px, py))) { matrix[r][c] = 1; count++ }
            }
            if (count > 0) list.add(Piece(s, (bx1 + bx2) / 2f, (by1 + by2) / 2f, matrix, rows, cols))
        }
        return list
    }

    private fun tryPlace(grid: Array<IntArray>, p: Piece, sr: Int, sc: Int): Pair<Array<IntArray>, Int>? {
        if (sr + p.rows > 8 || sc + p.cols > 8) return null
        for (r in 0 until p.rows) for (c in 0 until p.cols) if (p.matrix[r][c] == 1 && grid[sr + r][sc + c] == 1) return null
        val next = Array(8) { grid[it].clone() }
        for (r in 0 until p.rows) for (c in 0 until p.cols) if (p.matrix[r][c] == 1) next[sr + r][sc + c] = 1
        val fullRows = (0 until 8).filter { r -> next[r].all { it == 1 } }
        val fullCols = (0 until 8).filter { c -> (0 until 8).all { r -> next[r][c] == 1 } }
        for (r in fullRows) next[r].fill(0)
        for (c in fullCols) for (r in 0 until 8) next[r][c] = 0
        return Pair(next, fullRows.size + fullCols.size)
    }

    private fun evaluate(grid: Array<IntArray>, cleared: Int): Double {
        var empty = 0; var trans = 0; var space3 = 0
        for (r in 0 until 8) for (c in 0 until 8) {
            if (grid[r][c] == 0) empty++
            if (c < 7 && grid[r][c] != grid[r][c + 1]) trans++
            if (r < 7 && grid[r][c] != grid[r + 1][c]) trans++
        }
        for (r in 0..5) for (c in 0..5) {
            var ok = true
            for (dr in 0 until 3) for (dc in 0 until 3) if (grid[r + dr][c + dc] == 1) ok = false
            if (ok) space3++
        }
        return cleared * 120.0 + empty * 8.0 + space3 * 15.0 - trans * 3.5
    }

    private fun findBestSequence(grid: Array<IntArray>, pieces: List<Piece>): List<MoveStep>? {
        fun permute(list: List<Piece>): List<List<Piece>> {
            if (list.size <= 1) return listOf(list)
            val res = mutableListOf<List<Piece>>()
            for (i in list.indices) {
                val rest = list.filterIndexed { idx, _ -> idx != i }
                for (p in permute(rest)) res.add(listOf(list[i]) + p)
            }
            return res
        }
        var bestScore = Double.NEGATIVE_INFINITY; var bestPlan: List<MoveStep>? = null
        fun dfs(cur: Array<IntArray>, rem: List<Piece>, plan: List<MoveStep>, cleared: Int) {
            if (rem.isEmpty()) {
                val s = evaluate(cur, cleared)
                if (s > bestScore) { bestScore = s; bestPlan = plan }
                return
            }
            val p = rem[0]; val nextRem = rem.drop(1)
            for (r in 0..(8 - p.rows)) for (c in 0..(8 - p.cols)) {
                val res = tryPlace(cur, p, r, c)
                if (res != null) dfs(res.first, nextRem, plan + MoveStep(p, r, c, res.second), cleared + res.second)
            }
        }
        for (ord in permute(pieces)) dfs(grid, ord, emptyList(), 0)
        return bestPlan
    }

    override fun onDestroy() {
        serviceAlive = false; isRunning = false
        try { floatBtn?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        virtualDisplay?.release(); mediaProjection?.stop()
        super.onDestroy()
    }
}
