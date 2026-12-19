package dev.kindly.assistant.device

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/**
 * How loud the voice being listened to is right now, from 0 to 1. Whatever is recording reports
 * it and the orb reads it, so the orb can be seen to hear. It is only a loudness figure; no
 * sound is kept here.
 */
object VoiceLevel {
    @Volatile private var level = 0f
    @Volatile private var at = 0L

    /** From raw microphone samples. */
    fun report(pcm: ShortArray, length: Int) {
        if (length <= 0) return
        var sum = 0.0
        for (i in 0 until length) sum += pcm[i].toDouble() * pcm[i]
        val decibels = 20 * log10(kotlin.math.sqrt(sum / length) + 1.0)
        set(((decibels - 40) / 34).toFloat())
    }

    /** From the phone's own speech service, which reports roughly -2 to 10. */
    fun reportDecibels(rms: Float) = set((rms + 2f) / 12f)

    private fun set(value: Float) {
        level = value.coerceIn(0f, 1f)
        at = System.nanoTime()
    }

    /** The latest level, falling back to silence when nothing has reported for a moment. */
    fun now(): Float = if (System.nanoTime() - at > 300_000_000L) 0f else level
}

/**
 * Says when the app itself needs the microphone to itself, for example while the owner records
 * their voice. Hands-free listening steps aside while this is set, so it neither wakes at its
 * own name nor keeps the microphone from the recording.
 */
object MicUse {
    @Volatile var reserved = false
}

/**
 * A colour theme. Every colour that gives Kindly its character comes from here, so the screens
 * inside the app and the orb over other apps always match. Greys and white are the same in all.
 */
enum class Look(
    val title: String,
    /** True for light text on a dark room, false for dark text on a light one. */
    val dark: Boolean,
    /** The one accent: switches, labels, chosen options. */
    val accent: Int,
    /** Text sitting on a tint of the accent. */
    val onTint: Int,
    /** The sweep used for the owner's words and the main action. */
    val brandFrom: Int,
    val brandTo: Int,
    /** The orb's three shapes, outermost first. */
    val orb: IntArray,
    /** The orb's bright core: centre, middle, edge. */
    val core: IntArray,
    /** The symbol drawn on the core. */
    val ink: Int,
    /** Soft light in the room behind everything. */
    val glow: IntArray,
    /** The room itself, top to bottom. */
    val room: IntArray,
    /** What marks the chosen one of several: a chip, a tick, the current tab. */
    val select: Int,
    /** Text and ticks drawn on [select]. */
    val onSelect: Int,
    /** The light that catches a glass panel's edge and fills it faintly. */
    val sheen: Int,
    /** The pool of light inside a panel, upper left, and the bloom low on its right. */
    val pool: Int,
    val bloom: Int,
    /** Quieter text: captions and explanations. */
    val mist: Int,
) {
    // Kindly's own look: a deep navy room with violet light rising from below, frosted panels, and one lime
    // colour that means "chosen". The other two keep every shape and change only the colours.
    KINDLY(
        "Kindly", dark = true, accent = 0xFFD6F650.toInt(), onTint = 0xFFEFFBB8.toInt(), brandFrom = 0xFF3927A2.toInt(), brandTo = 0xFF523ECE.toInt(),
        orb = intArrayOf(0xFF3927A2.toInt(), 0xFF523ECE.toInt(), 0xFFA19DE9.toInt()),
        core = intArrayOf(0xFFFFFFFF.toInt(), 0xFFE4E2FB.toInt(), 0xFFC0BEF4.toInt()), ink = 0xFF0B1030.toInt(),
        glow = intArrayOf(0xFF2E2A7C.toInt(), 0xFF554B91.toInt(), 0xFF6A5BB5.toInt()),
        room = intArrayOf(0xFF010920.toInt(), 0xFF010920.toInt(), 0xFF0A1241.toInt()),
        select = 0xFFD6F650.toInt(), onSelect = 0xFF0B1030.toInt(),
        sheen = 0xFFC0BEF4.toInt(), pool = 0xFF523ECE.toInt(), bloom = 0xFF5E4AB8.toInt(), mist = 0xFFA4A6D6.toInt(),
    ),
    MIDNIGHT(
        "Midnight", dark = true, accent = 0xFFD6F650.toInt(), onTint = 0xFFEFFBB8.toInt(), brandFrom = 0xFF1C2F7A.toInt(), brandTo = 0xFF2F4FB5.toInt(),
        orb = intArrayOf(0xFF1D3FAE.toInt(), 0xFF3B82F6.toInt(), 0xFF93C5FD.toInt()),
        core = intArrayOf(0xFFFFFFFF.toInt(), 0xFFE0ECFF.toInt(), 0xFFA9C8FF.toInt()), ink = 0xFF06101F.toInt(),
        glow = intArrayOf(0xFF0E1C4A.toInt(), 0xFF1B3682.toInt(), 0xFF2548A8.toInt()),
        room = intArrayOf(0xFF000207.toInt(), 0xFF000207.toInt(), 0xFF040A1C.toInt()),
        select = 0xFFD6F650.toInt(), onSelect = 0xFF0A0F1C.toInt(),
        sheen = 0xFFC8D4EE.toInt(), pool = 0xFF2B4FB5.toInt(), bloom = 0xFF2548A8.toInt(), mist = 0xFF949DB2.toInt(),
    ),
    LIGHT(
        "Light", dark = false, accent = 0xFF3A33B4.toInt(), onTint = 0xFF2A2480.toInt(), brandFrom = 0xFF3A33B4.toInt(), brandTo = 0xFF6A52D8.toInt(),
        orb = intArrayOf(0xFF4F46E5.toInt(), 0xFF8B5CF6.toInt(), 0xFFC4B5FD.toInt()),
        core = intArrayOf(0xFFFFFFFF.toInt(), 0xFFEDE9FF.toInt(), 0xFFC4B5FD.toInt()), ink = 0xFF1B1560.toInt(),
        glow = intArrayOf(0xFFB9C2FA.toInt(), 0xFFB7A6F5.toInt(), 0xFFA98BF0.toInt()),
        room = intArrayOf(0xFFF5F6FD.toInt(), 0xFFF5F6FD.toInt(), 0xFFE6E2FB.toInt()),
        // On a light room lime has no contrast as a tick or a thin border, so "chosen" is the indigo accent here.
        select = 0xFF3A33B4.toInt(), onSelect = 0xFFFFFFFF.toInt(),
        sheen = 0xFFFFFFFF.toInt(), pool = 0xFF6A52D8.toInt(), bloom = 0xFF8B5CF6.toInt(), mist = 0xFF5F6585.toInt(),
    ),
    ;

    companion object {
        /** The look in use. Set when the app or the assistant starts, and when the owner picks another. */
        @Volatile var current: Look = KINDLY

        /** A look that no longer exists, or none chosen yet, is Kindly's own. */
        fun named(name: String?): Look = entries.firstOrNull { it.name == name } ?: KINDLY
    }
}

/** The same colour at another strength, from 0 to 255. */
private fun Int.faded(alpha: Int): Int = (this and 0x00FFFFFF) or (alpha shl 24)

/**
 * Draws Kindly's orb: three soft, slowly turning shapes of warm light around a bright core. The
 * shapes swell with the voice while listening, and two arcs circle it while it works. The same
 * drawing is used inside the app and over other apps, so Kindly looks like one thing everywhere.
 */
class OrbPainter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val box = RectF()

    /**
     * [phase] runs from 0 to 1 and loops; [level] is the voice loudness from 0 to 1;
     * [density] scales line widths.
     */
    fun draw(canvas: Canvas, cx: Float, cy: Float, r: Float, mode: BubbleMode, phase: Float, level: Float, density: Float) {
        val turn = (2 * PI * phase).toFloat()
        val listening = mode == BubbleMode.LISTENING
        val working = mode == BubbleMode.WORKING
        val energy = when {
            listening -> 0.25f + 0.75f * level
            working -> 0.45f
            else -> 0.12f
        }
        val breath = 1f + 0.03f * sin(turn * 2)

        // The glow it throws on what is behind it.
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        val reach = r * (0.86f + 0.14f * energy)
        val look = Look.current
        paint.shader = RadialGradient(cx, cy, reach, intArrayOf(look.orb[2].faded(0x70), look.orb[1].faded(0x2E), look.orb[1].faded(0)), floatArrayOf(0.3f, 0.68f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, reach, paint)
        paint.shader = null

        // Three shapes of light, each wobbling and turning at its own pace.
        for (i in 0 until 3) {
            val base = r * BASE[i] * breath
            val wobble = (0.035f + 0.11f * energy) * (1f + 0.2f * i)
            val spin = turn * SPIN[i]
            path.rewind()
            for (step in 0..POINTS) {
                val angle = (2 * PI * step / POINTS).toFloat()
                val radius = base * (1f + wobble * sin(3 * angle + spin + i * 2.1f) + wobble * 0.6f * sin(5 * angle - spin * 2 + i))
                val x = cx + radius * cos(angle)
                val y = cy + radius * sin(angle)
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            paint.shader = RadialGradient(
                cx + base * 0.25f * cos(spin + i), cy + base * 0.25f * sin(spin + i), base * 1.25f,
                intArrayOf(look.orb[i].faded(INNER[i]), look.orb[i].faded(OUTER[i])), null, Shader.TileMode.CLAMP,
            )
            canvas.drawPath(path, paint)
        }
        paint.shader = null

        // A glassy highlight high on the left, so the orb reads as a lit sphere and not a flat blob.
        paint.shader = RadialGradient(
            cx - r * 0.24f, cy - r * 0.30f, r * 0.42f,
            intArrayOf(Color.argb(70, 255, 255, 255), Color.argb(0, 255, 255, 255)), null, Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx - r * 0.24f, cy - r * 0.30f, r * 0.42f, paint)
        paint.shader = null

        if (working) {
            // Two arcs circling: it is busy, and tapping stops it.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f * density
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = look.core[1].faded(0xE6)
            val ring = r * 0.72f
            box.set(cx - ring, cy - ring, cx + ring, cy + ring)
            canvas.drawArc(box, phase * 1440f, 80f, false, paint)
            canvas.drawArc(box, phase * 1440f + 180f, 80f, false, paint)
            paint.style = Paint.Style.FILL
        }

        // The bright core.
        val core = r * (0.30f + 0.05f * energy) * breath
        paint.color = Color.WHITE
        paint.shader = RadialGradient(
            cx - core * 0.25f, cy - core * 0.3f, core * 1.4f,
            look.core, floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, core, paint)
        paint.shader = null

        // Kindly's K in the middle. While it works, the place is taken by the stop sign instead.
        if (!working) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = core * 0.24f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = look.ink
            path.rewind()
            path.moveTo(cx - core * 0.26f, cy - core * 0.44f)
            path.lineTo(cx - core * 0.26f, cy + core * 0.44f)
            path.moveTo(cx + core * 0.32f, cy - core * 0.44f)
            path.lineTo(cx - core * 0.08f, cy)
            path.lineTo(cx + core * 0.32f, cy + core * 0.44f)
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
        }
    }

    private companion object {
        const val POINTS = 72
        val BASE = floatArrayOf(0.74f, 0.62f, 0.50f)
        val SPIN = floatArrayOf(1f, -2f, 3f)
        // How solid each shape is at its centre and at its edge.
        val INNER = intArrayOf(0xCC, 0xD9, 0xF2)
        val OUTER = intArrayOf(0x59, 0x80, 0xBF)
    }
}
