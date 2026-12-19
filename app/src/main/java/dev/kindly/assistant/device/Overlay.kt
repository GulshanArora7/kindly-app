package dev.kindly.assistant.device

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.kindly.assistant.R
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.abs

/** What Kindly is showing over other apps. Idle shows nothing at all. */
enum class BubbleMode { IDLE, LISTENING, WORKING, MESSAGE }

/** The share of the screen's height the words of a question may take before they scroll. */
private const val QUESTION_SHARE = 0.4

/**
 * A scroll view that is as tall as its words but never taller than [maxHeight] pixels. The question card
 * puts the whole text in one, so a long text scrolls and the buttons below it always stay on screen.
 */
class CappedScrollView(context: Context, private val maxHeight: Int) : ScrollView(context) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
    }
}

/**
 * What Kindly shows over other apps. Nothing while it is idle.
 *
 * When it is called, a glowing orb rises at the bottom of the screen with a line of words above
 * it: it breathes while listening and turns while working. Tapping the orb cancels listening or
 * stops the task, which is how a task is stopped from inside another app. A short result message
 * appears the same way and goes away by itself.
 *
 * Drawn as an accessibility overlay, so it needs no "display over other apps" permission and
 * never takes focus away from the app underneath.
 */
@SuppressLint("SetTextI18n")
class Overlay(
    private val context: Context,
    private val onTalk: () -> Unit,
    private val onStop: () -> Unit,
    /** Whether the owner wants the round button on screen. Read each time, so a change in Settings applies at once. */
    private val showButton: () -> Boolean = { true },
    /** True when a spoken "stop" will be heard while Kindly works, so the overlay can say so. */
    private val canSayStop: () -> Boolean = { false },
) {
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density

    private var bar: LinearLayout? = null
    private lateinit var orb: OrbView
    private lateinit var heading: TextView
    private lateinit var body: TextView
    private var mode = BubbleMode.IDLE
    private var ownAppInFront = false
    private var rising = false

    // The round button: proof that Kindly is running, and one tap to talk or stop.
    private var fab: LinearLayout? = null
    private lateinit var fabRound: FrameLayout
    private lateinit var fabLabel: TextView
    private var heardLine: TextView? = null
    private lateinit var fabMark: ImageView
    private lateinit var fabStop: View

    private var prompt: View? = null
    private var pendingAnswer: CompletableDeferred<Boolean>? = null

    fun show() {
        if (bar != null) return

        heading = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
            setSingleLine()
            setPadding(0, 0, 0, dp(4))
        }
        body = TextView(context).apply {
            setTextColor(words())
            textSize = 14.5f
            // A fixed width and a fixed two lines. While it listens the words change several times a
            // second; a box that resized with every change drew lines half cut and on top of each other.
            // Never wider than the screen allows, on a small phone.
            width = minOf(dp(280), context.resources.displayMetrics.widthPixels - dp(88))
            minLines = 2
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        val words = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(12), dp(20), dp(14))
            background = GradientDrawable().apply {
                setColor(card(0xFF))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), line())
            }
            addView(heading)
            addView(body)
            // As wide as its own words. Without this it was stretched or squeezed to the width of
            // the orb below it, which cut the heading short and wrapped the words into a thin column.
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        orb = OrbView(context, density).apply {
            layoutParams = LinearLayout.LayoutParams(dp(104), dp(104))
            setOnClickListener { act() }
        }
        val presence = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(words)
            addView(orb)
            visibility = View.GONE
        }
        // Only as wide as its contents, so the app underneath stays usable around it.
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(18)
        }
        windows.addView(presence, params)
        bar = presence

        fabMark = ImageView(context).apply {
            setImageResource(R.drawable.ic_mark)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        fabStop = View(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(4).toFloat()
            }
            visibility = View.GONE
        }
        val round = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
            addView(fabMark, FrameLayout.LayoutParams(dp(54), dp(54)))
            addView(fabStop, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }
        fabRound = round
        // Words beside the button while it is doing something, so its state is never a guess.
        fabLabel = TextView(context).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) }
            visibility = View.GONE
        }
        val button = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(fabLabel)
            addView(round)
        }
        val buttonParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, dp(54),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = dp(10)
        }
        makeDraggable(button, buttonParams)
        windows.addView(button, buttonParams)
        fab = button
        render(BubbleMode.IDLE, null)
    }

    // A tap acts; a vertical drag moves the button out of the way of whatever it covers.
    @SuppressLint("ClickableViewAccessibility")
    private fun makeDraggable(view: View, params: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downY = 0f
        var startY = 0
        var dragging = false
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    startY = params.y
                    dragging = false
                }

                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (dragging || abs(dy) > slop) {
                        dragging = true
                        params.y = startY + dy.toInt()
                        runCatching { windows.updateViewLayout(view, params) }
                    }
                }

                MotionEvent.ACTION_UP -> if (!dragging) act()
            }
            true
        }
    }

    /** Keeps the bar away while Kindly's own screen is in front, which already shows all of this. */
    fun setBubbleVisible(visible: Boolean) {
        ownAppInFront = !visible
        applyVisibility()
    }

    /** True while Kindly is listening on in a shopping session, so the bubble says why the microphone is still open. */
    var shopping = false

    fun render(newMode: BubbleMode, text: String?) {
        if (bar == null) return
        mode = newMode
        applyVisibility()

        // The button says the state by colour and symbol: the mark when ready, orange while
        // listening, red with a stop square while working.
        fab?.let { button ->
            val busy = newMode == BubbleMode.WORKING
            val listening = newMode == BubbleMode.LISTENING
            fabLabel.visibility = if (busy || listening) View.VISIBLE else View.GONE
            fabLabel.text = if (busy) "Working · tap to stop" else if (shopping) "Shopping · listening…" else "Listening…"
            // On the accent the words are dark where the accent is bright (lime), white where it is deep.
            fabLabel.setTextColor(if (busy) Color.WHITE else ON_EMBER)
            fabLabel.background = GradientDrawable().apply {
                setColor(if (busy) RED else EMBER)
                cornerRadius = dp(18).toFloat()
            }
            fabRound.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (busy) RED else if (listening) EMBER else 0xF21C1C1E.toInt())
                setStroke(dp(2), if (busy || listening) 0x66FFFFFF else EMBER)
            }
            button.contentDescription = when {
                busy -> "Stop Kindly"
                listening -> "Cancel listening"
                else -> "Talk to Kindly"
            }
            fabMark.visibility = if (busy) View.GONE else View.VISIBLE
            fabMark.setColorFilter(if (listening) ON_EMBER else EMBER)
            fabStop.visibility = if (busy) View.VISIBLE else View.GONE
        }
        if (newMode == BubbleMode.IDLE) return

        heading.setTextColor(EMBER)
        body.setTextColor(words())
        (body.parent as? View)?.background = GradientDrawable().apply {
            setColor(card(0xFF))
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), line())
        }
        heading.text = when (newMode) {
            BubbleMode.LISTENING -> if (shopping) "SHOPPING · STILL LISTENING · TAP HERE TO STOP" else "LISTENING · TAP HERE TO CANCEL"
            BubbleMode.WORKING -> if (canSayStop()) "WORKING · TAP HERE OR SAY STOP" else "WORKING · TAP HERE TO STOP"
            else -> "KINDLY"
        }
        val words = text.orEmpty()
        if (body.text.toString() != words) {
            // The words are simply replaced. They used to slide and fade in, and while listening that
            // restarted with every new word, so the line was always part-way through moving.
            body.animate().cancel()
            body.alpha = 1f
            body.translationY = 0f
            body.text = words
        }
        // Always there, even when empty, so the box keeps its size.
        body.visibility = View.VISIBLE
        orb.contentDescription = when (newMode) {
            BubbleMode.LISTENING -> "Cancel listening"
            BubbleMode.WORKING -> "Stop Kindly"
            else -> "Dismiss"
        }
        orb.show(newMode)
    }

    private fun applyVisibility() {
        // The question card sits in the same place, so the orb steps aside while it is up.
        val shown = mode != BubbleMode.IDLE && !ownAppInFront && prompt == null
        bar?.let { presence ->
            if (shown && !rising) {
                // Rises from the bottom edge with a little overshoot.
                rising = true
                presence.animate().cancel()
                if (presence.visibility != View.VISIBLE) {
                    presence.alpha = 0f
                    presence.translationY = dp(56).toFloat()
                    presence.scaleX = 0.8f
                    presence.scaleY = 0.8f
                }
                presence.visibility = View.VISIBLE
                presence.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(OvershootInterpolator(1.4f)).start()
            } else if (!shown && rising) {
                rising = false
                presence.animate().cancel()
                presence.animate().alpha(0f).translationY(dp(56).toFloat()).scaleX(0.8f).scaleY(0.8f).setDuration(240)
                    .setInterpolator(AccelerateInterpolator()).withEndAction { if (!rising) presence.visibility = View.GONE }.start()
            }
        }
        if (::orb.isInitialized) orb.show(if (shown) mode else BubbleMode.IDLE)
        // The optional button is only for starting; once Kindly is up, the orb takes over.
        fab?.visibility = if (ownAppInFront || !showButton() || mode != BubbleMode.IDLE || prompt != null) View.GONE else View.VISIBLE
    }

    /** Call after the owner changes the button setting. */
    fun refresh() = applyVisibility()

    private fun act() = when (mode) {
        BubbleMode.LISTENING -> onTalk() // a second "talk" cancels listening
        BubbleMode.WORKING -> onStop()
        BubbleMode.MESSAGE -> render(BubbleMode.IDLE, null)
        BubbleMode.IDLE -> onTalk()
    }

    /** Shows the question with Allow and Cancel, and suspends until one is tapped. Dismissal counts as Cancel. */
    suspend fun confirm(question: String, byVoice: Boolean = false, longYes: Boolean = false): Boolean {
        dismissPrompt(answer = false)
        val answer = CompletableDeferred<Boolean>()
        pendingAnswer = answer

        val label = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            setTextColor(EMBER)
            text = "KINDLY NEEDS YOUR OK"
        }
        val text = TextView(context).apply {
            setTextColor(words())
            textSize = 17f
            setPadding(0, dp(6), 0, 0)
            this.text = question
        }
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(16), 0, 0)
            addView(pill("Cancel", if (Look.current.dark) 0x2EFFFFFF else 0x1418151F, words()) { dismissPrompt(answer = false) })
            addView(pill("Allow", Look.current.brandTo) { dismissPrompt(answer = true) })
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply {
                setColor(card(0xF5))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), line())
            }
            addView(label)
            // The whole question is shown, however long, so it sits in a box that scrolls once it is taller than
            // part of the screen. Without that a long text would push the Allow and Cancel buttons off the screen.
            addView(CappedScrollView(context, (context.resources.displayMetrics.heightPixels * QUESTION_SHARE).toInt()).apply { addView(text) })
            // A small orb and a line of words, so it is never a guess whether a spoken answer will count.
            val ear = OrbView(context, density).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
                show(if (byVoice) BubbleMode.LISTENING else BubbleMode.MESSAGE)
            }
            val hint = TextView(context).apply {
                setTextColor(words())
                textSize = 14f
                // With the voice check on, one word is too short to match a voice, so ask for enough words from the start.
                this.text = if (byVoice && longYes) "Listening. Say \"yes, go ahead\" or \"no\" after the tone, or tap a button."
                else if (byVoice) "Listening. Say \"yes\" or \"no\" after the tone, or tap a button."
                else "Tap a button to answer. Spoken answers are switched off in Kindly's Voice settings."
                if (byVoice) heardLine = this
            }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
                addView(ear)
                addView(hint, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
            addView(buttons)
        }
        val params = baseParams().apply {
            gravity = Gravity.BOTTOM
            y = dp(48)
            horizontalMargin = 0.04f
        }
        windows.addView(card, params)
        prompt = card
        applyVisibility()

        return try {
            answer.await()
        } finally {
            // Also runs when the run is stopped while the prompt is up.
            if (pendingAnswer === answer) dismissPrompt(answer = false)
        }
    }

    fun remove() {
        dismissPrompt(answer = false)
        bar?.let { runCatching { windows.removeView(it) } }
        bar = null
        fab?.let { runCatching { windows.removeView(it) } }
        fab = null
    }

    /** Shows on the prompt what was just heard when it was not a clear yes or no. */
    fun showHeard(words: String, needLonger: Boolean = false, mismatch: Boolean = false) {
        heardLine?.text = if (mismatch) "That didn't match your voice. Say \"yes, go ahead\" again, a little closer, or tap Allow."
        else if (needLonger) "I heard \"${words.take(40)}\", but that is too short to tell it's your voice. Say \"yes, go ahead\", or tap Allow."
        else if (words.isBlank()) "Still listening. I didn't catch anything yet: say \"yes\" or \"no\" a little louder, or tap a button."
        else "I heard \"${words.take(40)}\", which is not a yes or a no. Say \"yes\" or \"no\", or tap a button."
    }

    private fun dismissPrompt(answer: Boolean) {
        heardLine = null
        prompt?.let { runCatching { windows.removeView(it) } }
        prompt = null
        applyVisibility()
        pendingAnswer?.complete(answer)
        pendingAnswer = null
    }

    private fun baseParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    )

    private fun pill(label: String, color: Int, words: Int = Color.WHITE, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(words)
        setPadding(dp(24), dp(12), dp(24), dp(12))
        background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(24).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(10) }
        setOnClickListener { onClick() }
    }

    // The colours of what is shown over other apps follow the look chosen in the app.
    private fun words(): Int = if (Look.current.dark) Color.WHITE else 0xFF18151F.toInt()
    private fun card(alpha: Int): Int = (alpha shl 24) or (if (Look.current.dark) (Look.current.room[1] and 0xFFFFFF) + 0x0A0A10 else 0xFFFFFF)
    private fun line(): Int = if (Look.current.dark) 0x33FFFFFF else 0x2418151F

    private fun dp(value: Int): Int = (value * density).toInt()

    private companion object {
        val EMBER: Int get() = Look.current.accent

        /** What is written or drawn on the accent. */
        val ON_EMBER: Int get() = if (Look.current.dark) Look.current.onSelect else Color.WHITE
        const val RED = 0xFFE5342B.toInt()
    }
}

/**
 * Kindly's presence over other apps: the same orb as inside the app. It rises into view when
 * Kindly is called and sinks away when it is done; a square in the middle means "tap to stop".
 */
@SuppressLint("ViewConstructor")
internal class OrbView(context: Context, private val density: Float) : View(context) {
    private var mode = BubbleMode.IDLE
    private var phase = 0f
    private var level = 0f
    private val painter = OrbPainter()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 9000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            // Eased, so the orb swells with the voice instead of flickering with it.
            level += ((if (mode == BubbleMode.LISTENING) VoiceLevel.now() else 0f) - level) * 0.22f
            invalidate()
        }
    }

    fun show(newMode: BubbleMode) {
        if (mode == newMode && newMode != BubbleMode.IDLE) return
        mode = newMode
        val moving = newMode != BubbleMode.IDLE
        if (moving && !animator.isStarted) animator.start()
        if (!moving && animator.isStarted) animator.cancel()
        invalidate()
    }

    /** Freezes the animation at one moment, for pictures in tests. */
    internal fun freeze(at: Float, voice: Float = 0f) {
        animator.cancel()
        phase = at
        level = voice
        invalidate()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(cx, cy)
        painter.draw(canvas, cx, cy, r, mode, phase, level, density)
        if (mode == BubbleMode.WORKING) {
            paint.color = Look.current.ink
            val half = r * 0.1f
            box.set(cx - half, cy - half, cx + half, cy + half)
            canvas.drawRoundRect(box, half * 0.3f, half * 0.3f, paint)
        }
    }
}
