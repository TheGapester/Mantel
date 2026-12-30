package com.family.mantel

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import kotlin.math.abs
import kotlin.random.Random

/** The frame itself. The app and the screensaver both show this view. */
@SuppressLint("ViewConstructor")
class SlideshowView(
    context: Context,
    private val library: PhotoLibrary,
    private val onSettings: (() -> Unit)? = null,
) : FrameLayout(context) {
    /** Called when the frame goes dark for the night, or wakes. */
    var onNight: (Boolean) -> Unit = {}

    private val prefs = library.prefs
    private val playlist = Playlist<Photo>()
    private val moves = Channel<Int>(Channel.CONFLATED)
    private var scope: CoroutineScope? = null
    private var paused = false
    private var dark = false
    private var awakeUntil = 0L

    private val stage = FrameLayout(context)
    private val clock = LinearLayout(context)
    private val fileName = TextView(context)
    private val message = TextView(context)
    private val blackout = View(context)
    private val controls = LinearLayout(context)
    private lateinit var playButton: ImageButton

    init {
        setBackgroundColor(Color.BLACK)
        keepScreenOn = true // only while the slideshow is showing
        add(stage)
        buildClock()
        buildFileName()
        message.apply {
            setTextColor(0xFFEEF2EC.toInt()); textSize = 22f; gravity = Gravity.CENTER
            setPadding(dp(48), dp(48), dp(48), dp(48))
        }
        addView(message, LayoutParams(-1, -2, Gravity.CENTER))
        blackout.setBackgroundColor(Color.BLACK); blackout.visibility = GONE
        add(blackout)
        if (onSettings != null) buildControls()
    }

    // ---- Running ----

    fun start() {
        if (scope != null) return
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = s
        clock.visibility = if (prefs.clock) VISIBLE else GONE
        fileName.visibility = if (prefs.fileName) VISIBLE else GONE
        s.launch { playlist.update(withContext(Dispatchers.IO) { library.list() }, prefs.shuffle); play() }
        s.launch { while (isActive) { watchNight(); delay(10_000) } }
        s.launch {
            while (isActive) {
                val fresh = withContext(Dispatchers.IO) { library.nas.forEach(NasLocation::refresh); library.list() }
                playlist.update(fresh, prefs.shuffle)
                delay(if (fresh.isEmpty()) 30_000L else 30 * 60_000L)
            }
        }
    }

    fun stop() {
        scope?.cancel(); scope = null
        stage.removeAllViews()
    }

    private suspend fun play() {
        val s = scope ?: return
        var direction = 1
        var ahead: Deferred<Pair<Photo, Bitmap>?>? = null
        while (true) {
            while (dark) delay(1000)
            val next = if (direction == 1 && ahead != null) ahead.await() else { ahead?.cancel(); find(playlist.upcoming(direction)) }
            ahead = null
            if (next == null) {
                if (stage.childCount == 0) say(
                    if (playlist.items.isEmpty()) "No photos yet. Tap the screen, then open settings to add some."
                    else "Can't open the photos right now. Trying again shortly."
                )
                direction = withTimeoutOrNull(5_000) { moves.receive() } ?: 1
                continue
            }
            say(null)
            playlist.moveTo(next.first, direction)
            show(next.second)
            fileName.text = next.first.name
            val coming = playlist.upcoming(1)
            ahead = s.async { find(coming) }
            direction = waitForTurn()
        }
    }

    private suspend fun waitForTurn(): Int {
        while (paused) moves.receive().let { if (it != 0) return it }
        val move = withTimeoutOrNull(prefs.intervalSec * 1000L) { moves.receive() } ?: return 1
        return if (move != 0) move else waitForTurn()
    }

    /** The first photo in line that opens. Broken or unreachable ones are passed over. */
    private suspend fun find(line: List<Photo>): Pair<Photo, Bitmap>? = withContext(Dispatchers.IO) {
        val size = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels).coerceIn(800, 2560)
        for (p in line) {
            ensureActive()
            library.load(p, size)?.let { return@withContext p to it }
        }
        null
    }

    // ---- Drawing ----

    internal fun show(photo: Bitmap) {
        val slide = FrameLayout(context)
        if (!prefs.fill) {
            slide.addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(blurred(photo)); setColorFilter(0x8C000000.toInt())
            }, LayoutParams(-1, -1))
        }
        val picture = ImageView(context).apply {
            scaleType = if (prefs.fill) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            setImageBitmap(photo)
        }
        slide.addView(picture, LayoutParams(-1, -1))

        val old = (0 until stage.childCount).map { stage.getChildAt(it) }
        slide.alpha = if (old.isEmpty()) 1f else 0f
        stage.addView(slide, LayoutParams(-1, -1))
        slide.animate().alpha(1f).setDuration(FADE).withEndAction { old.forEach(stage::removeView) }.start()

        if (prefs.zoom) picture.post {
            picture.pivotX = picture.width * Random.nextFloat()
            picture.pivotY = picture.height * Random.nextFloat()
            picture.animate().scaleX(1.08f).scaleY(1.08f)
                .setDuration(prefs.intervalSec * 1000L + FADE).setInterpolator(LinearInterpolator()).start()
        }
        // Nudge the clock now and then, so it doesn't mark the screen over the years.
        clock.translationX = dp(Random.nextInt(20)).toFloat()
        clock.translationY = -dp(Random.nextInt(20)).toFloat()
    }

    private fun say(text: String?) {
        message.text = text
        message.visibility = if (text == null) GONE else VISIBLE
    }

    private fun watchNight() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val now = prefs.night && isNight(hour, prefs.nightStart, prefs.nightEnd) && System.currentTimeMillis() > awakeUntil
        if (now == dark) return
        dark = now
        blackout.visibility = if (dark) VISIBLE else GONE
        if (dark) controls.visibility = GONE
        onNight(dark)
    }

    private fun buildClock() {
        clock.orientation = LinearLayout.VERTICAL
        fun line(size: Float, h12: String, h24: String) = TextClock(context).apply {
            format12Hour = h12; format24Hour = h24
            textSize = size; setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setShadowLayer(dp(8).toFloat(), 0f, dp(1).toFloat(), 0xB3000000.toInt())
            includeFontPadding = false
        }
        clock.addView(line(64f, "h:mm", "H:mm"))
        clock.addView(line(20f, "EEEE, MMMM d", "EEEE, d MMMM"), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        addView(clock, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(36), 0, 0, dp(32)) })
    }

    private fun buildFileName() {
        fileName.apply {
            textSize = 16f; setTextColor(0x8CFFFFFF.toInt()) // about half see-through
            setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt()) // readable over bright photos
            isSingleLine = true; ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        addView(fileName, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(36), dp(28), dp(36), 0) })
    }

    // ---- Touch ----

    private fun buildControls() {
        fun button(icon: Int, label: String, action: () -> Unit) = ImageButton(context).apply {
            setImageResource(icon); contentDescription = label
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(18), dp(18), dp(18), dp(18))
            val v = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, v, true)
            setBackgroundResource(v.resourceId)
            setOnClickListener { action(); keepControls() }
            controls.addView(this, LinearLayout.LayoutParams(dp(68), dp(68)))
        }
        controls.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(34).toFloat(); setColor(0xD9122023.toInt()) }
        button(R.drawable.ic_prev, "Previous photo") { moves.trySend(-1) }
        playButton = button(R.drawable.ic_pause, "Pause") { togglePause() }
        button(R.drawable.ic_next, "Next photo") { moves.trySend(1) }
        button(R.drawable.ic_tune, "Settings") { onSettings?.invoke() }
        controls.visibility = GONE
        addView(controls, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(36), dp(32)) })
    }

    private fun togglePause() {
        paused = !paused
        playButton.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
        playButton.contentDescription = if (paused) "Play" else "Pause"
        moves.trySend(0)
    }

    /** A little larger than the text itself, which is small to hit with a finger. */
    private fun onFileName(e: MotionEvent): Boolean {
        if (fileName.visibility != VISIBLE || fileName.text.isEmpty()) return false
        val area = Rect().also(fileName::getHitRect).apply { inset(-dp(16), -dp(16)) }
        return area.contains(e.x.toInt(), e.y.toInt())
    }

    private fun copyFileName() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("File name", fileName.text))
        // From Android 13 on, the system shows its own confirmation.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "File name copied", Toast.LENGTH_SHORT).show()
    }

    private val hide = Runnable { controls.visibility = GONE }
    internal fun keepControls() {
        controls.visibility = VISIBLE
        removeCallbacks(hide); postDelayed(hide, 5000)
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (dark) { awakeUntil = System.currentTimeMillis() + 5 * 60_000; watchNight() }
            else if (onFileName(e)) copyFileName()
            else if (controls.visibility == VISIBLE) hide.run() else keepControls()
            return true
        }
        override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean {
            if (dark || abs(vx) < abs(vy)) return false
            moves.trySend(if (vx < 0) 1 else -1); return true
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent) = if (onSettings == null) super.onTouchEvent(e) else gestures.onTouchEvent(e)

    private fun add(v: View) = addView(v, LayoutParams(-1, -1))
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private companion object { const val FADE = 1400L }
}

/** A tiny, soft copy of the photo. Stretched over the screen, it reads as a blur and costs almost nothing. */
internal fun blurred(photo: Bitmap): Bitmap {
    var b = photo
    while (b.width > 64 || b.height > 64) b = Bitmap.createScaledBitmap(b, maxOf(1, b.width / 2), maxOf(1, b.height / 2), true)
    val w = b.width; val h = b.height
    var px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
    repeat(4) { pass ->
        val sideways = pass % 2 == 0
        val from = px
        px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            var r = 0; var g = 0; var bl = 0
            for (d in -4..4) {
                val c = if (sideways) from[y * w + (x + d).coerceIn(0, w - 1)] else from[(y + d).coerceIn(0, h - 1) * w + x]
                r += Color.red(c); g += Color.green(c); bl += Color.blue(c)
            }
            Color.rgb(r / 9, g / 9, bl / 9)
        }
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}
