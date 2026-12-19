package dev.kindly.assistant.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Kindly's own icons: one family, drawn on a 24 grid with a round 1.8 line. The current tab's
 * icon also gets a soft fill, so "selected" shows in its shape and not only in its colour.
 */
object KindlyIcons {
    private fun icon(name: String, filled: Boolean = false, fill: PathBuilder.() -> Unit = {}, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            if (filled) {
                path(fill = SolidColor(Color.Black), fillAlpha = 0.30f, pathBuilder = fill)
            }
            path(
                stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = draw,
            )
        }.build()

    private fun PathBuilder.dot(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, true, false, 2 * r, 0f)
        arcToRelative(r, r, 0f, true, false, -2 * r, 0f)
        close()
    }

    private val home = mutableMapOf<Boolean, ImageVector>()
    private val shield = mutableMapOf<Boolean, ImageVector>()
    private val pulse = mutableMapOf<Boolean, ImageVector>()
    private val sliders = mutableMapOf<Boolean, ImageVector>()

    fun Home(filled: Boolean) = home.getOrPut(filled) {
        icon("home", filled, fill = {
            moveTo(5.5f, 10f); lineTo(12f, 4.6f); lineTo(18.5f, 10f); lineTo(18.5f, 19.5f); lineTo(5.5f, 19.5f); close()
        }) {
            moveTo(3.5f, 11f); lineTo(12f, 4f); lineTo(20.5f, 11f)
            moveTo(5.5f, 9.6f); lineTo(5.5f, 19.5f); lineTo(18.5f, 19.5f); lineTo(18.5f, 9.6f)
            moveTo(10f, 19.5f); lineTo(10f, 14.5f); lineTo(14f, 14.5f); lineTo(14f, 19.5f)
        }
    }

    /** A shield with a tick: the apps Kindly is allowed into. */
    fun Shield(filled: Boolean) = shield.getOrPut(filled) {
        icon("shield", filled, fill = {
            moveTo(12f, 3.5f); lineTo(19f, 6.2f); lineTo(19f, 11.5f)
            curveTo(19f, 15.6f, 16f, 18.8f, 12f, 20.5f)
            curveTo(8f, 18.8f, 5f, 15.6f, 5f, 11.5f); lineTo(5f, 6.2f); close()
        }) {
            moveTo(12f, 3.5f); lineTo(19f, 6.2f); lineTo(19f, 11.5f)
            curveTo(19f, 15.6f, 16f, 18.8f, 12f, 20.5f)
            curveTo(8f, 18.8f, 5f, 15.6f, 5f, 11.5f); lineTo(5f, 6.2f); close()
            moveTo(9f, 12f); lineTo(11.2f, 14.2f); lineTo(15f, 10f)
        }
    }

    /** A heartbeat line: what has happened. */
    fun Pulse(filled: Boolean) = pulse.getOrPut(filled) {
        icon("pulse", filled, fill = {
            moveTo(3f, 12f); lineTo(7f, 12f); lineTo(9.5f, 6f); lineTo(13.5f, 18f); lineTo(16f, 12f); lineTo(21f, 12f)
            lineTo(21f, 20f); lineTo(3f, 20f); close()
        }) {
            moveTo(3f, 12f); lineTo(7f, 12f); lineTo(9.5f, 6f); lineTo(13.5f, 18f); lineTo(16f, 12f); lineTo(21f, 12f)
        }
    }

    fun Sliders(filled: Boolean) = sliders.getOrPut(filled) {
        icon("sliders", filled, fill = {
            dot(9f, 7f, 2.6f); dot(15.5f, 12f, 2.6f); dot(8f, 17f, 2.6f)
        }) {
            moveTo(4f, 7f); lineTo(6.4f, 7f); moveTo(11.6f, 7f); lineTo(20f, 7f)
            moveTo(4f, 12f); lineTo(12.9f, 12f); moveTo(18.1f, 12f); lineTo(20f, 12f)
            moveTo(4f, 17f); lineTo(5.4f, 17f); moveTo(10.6f, 17f); lineTo(20f, 17f)
            dot(9f, 7f, 2.6f); dot(15.5f, 12f, 2.6f); dot(8f, 17f, 2.6f)
        }
    }

    val ChevronRight: ImageVector by lazy { icon("chevron-right") { moveTo(9.5f, 6f); lineTo(15.5f, 12f); lineTo(9.5f, 18f) } }
    val ChevronDown: ImageVector by lazy { icon("chevron-down") { moveTo(6f, 9.5f); lineTo(12f, 15.5f); lineTo(18f, 9.5f) } }
    val Back: ImageVector by lazy { icon("back") { moveTo(14.5f, 6f); lineTo(8.5f, 12f); lineTo(14.5f, 18f) } }
    val Plus: ImageVector by lazy { icon("plus") { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) } }
    val Check: ImageVector by lazy { icon("check") { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) } }
    val Close: ImageVector by lazy { icon("close") { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) } }
    val Send: ImageVector by lazy {
        icon("send") {
            moveTo(4.5f, 11.5f); lineTo(19.5f, 4.5f); lineTo(14f, 19.5f); lineTo(11.4f, 12.6f); close()
            moveTo(11.4f, 12.6f); lineTo(19.5f, 4.5f)
        }
    }
    val Warning: ImageVector by lazy {
        icon("warning") {
            moveTo(12f, 4.5f); lineTo(21f, 19.5f); lineTo(3f, 19.5f); close()
            moveTo(12f, 10f); lineTo(12f, 14f); moveTo(12f, 16.8f); lineTo(12f, 16.9f)
        }
    }

    /** An open eye: looks only. */
    val Eye: ImageVector by lazy {
        icon("eye") {
            moveTo(2.8f, 12f); curveTo(5f, 7.8f, 8.3f, 6f, 12f, 6f); curveTo(15.7f, 6f, 19f, 7.8f, 21.2f, 12f)
            curveTo(19f, 16.2f, 15.7f, 18f, 12f, 18f); curveTo(8.3f, 18f, 5f, 16.2f, 2.8f, 12f); close()
            dot(12f, 12f, 2.8f)
        }
    }

    /** A pointer: navigates by tapping and scrolling. */
    val Pointer: ImageVector by lazy {
        icon("pointer") {
            moveTo(6f, 4f); lineTo(6f, 17.5f); lineTo(9.4f, 14.4f); lineTo(11.6f, 19.6f); lineTo(14f, 18.6f); lineTo(11.8f, 13.5f); lineTo(16.5f, 13.2f); close()
        }
    }

    /** A pen stroke: may also type. */
    val Pen: ImageVector by lazy {
        icon("pen") {
            moveTo(4.5f, 19.5f); lineTo(5.3f, 15.6f); lineTo(15.8f, 5.1f); lineTo(19.9f, 9.2f); lineTo(9.4f, 19.7f); close()
            moveTo(13.8f, 7.1f); lineTo(17.9f, 11.2f)
        }
    }

    val Bolt: ImageVector by lazy {
        icon("bolt") {
            moveTo(13.2f, 3.5f); lineTo(6f, 13.4f); lineTo(11.6f, 13.4f); lineTo(10.8f, 20.5f); lineTo(18f, 10.6f); lineTo(12.4f, 10.6f); close()
        }
    }

    val Mic: ImageVector by lazy {
        icon("mic") {
            moveTo(9.5f, 6.5f); arcToRelative(2.5f, 2.5f, 0f, false, true, 5f, 0f); lineTo(14.5f, 11.5f)
            arcToRelative(2.5f, 2.5f, 0f, false, true, -5f, 0f); close()
            moveTo(6.5f, 11f); curveTo(6.5f, 14.6f, 8.9f, 16.6f, 12f, 16.6f); curveTo(15.1f, 16.6f, 17.5f, 14.6f, 17.5f, 11f)
            moveTo(12f, 16.6f); lineTo(12f, 20f)
        }
    }

    // ---- The rest of the family: the same 24 grid and round 1.8 line, so nothing looks borrowed. ----

    private fun PathBuilder.box(x: Float, y: Float, w: Float, h: Float, r: Float) {
        moveTo(x + r, y); lineTo(x + w - r, y); curveTo(x + w - r / 2, y, x + w, y + r / 2, x + w, y + r)
        lineTo(x + w, y + h - r); curveTo(x + w, y + h - r / 2, x + w - r / 2, y + h, x + w - r, y + h)
        lineTo(x + r, y + h); curveTo(x + r / 2, y + h, x, y + h - r / 2, x, y + h - r)
        lineTo(x, y + r); curveTo(x, y + r / 2, x + r / 2, y, x + r, y); close()
    }

    /** You: a head and shoulders. */
    val Person: ImageVector by lazy {
        icon("person") {
            dot(12f, 8f, 3.6f)
            moveTo(4.8f, 20f); curveTo(4.8f, 16.2f, 8f, 14.2f, 12f, 14.2f); curveTo(16f, 14.2f, 19.2f, 16.2f, 19.2f, 20f)
        }
    }

    /** The model that does the thinking: a four-point spark with a small one beside it. */
    val Spark: ImageVector by lazy {
        icon("spark") {
            moveTo(10.5f, 4f); curveTo(11.1f, 8.6f, 13.4f, 10.9f, 18f, 11.5f); curveTo(13.4f, 12.1f, 11.1f, 14.4f, 10.5f, 19f)
            curveTo(9.9f, 14.4f, 7.6f, 12.1f, 3f, 11.5f); curveTo(7.6f, 10.9f, 9.9f, 8.6f, 10.5f, 4f); close()
            moveTo(18.5f, 3.5f); lineTo(18.5f, 7f); moveTo(16.75f, 5.25f); lineTo(20.25f, 5.25f)
            moveTo(18.5f, 16.5f); lineTo(18.5f, 19.5f); moveTo(17f, 18f); lineTo(20f, 18f)
        }
    }

    /** Hands-free: sound spreading from a point. */
    val Waves: ImageVector by lazy {
        icon("waves") {
            dot(12f, 12f, 1.7f)
            moveTo(8.3f, 8.3f); curveTo(6.3f, 10.3f, 6.3f, 13.7f, 8.3f, 15.7f)
            moveTo(15.7f, 8.3f); curveTo(17.7f, 10.3f, 17.7f, 13.7f, 15.7f, 15.7f)
            moveTo(5.4f, 5.4f); curveTo(1.9f, 8.9f, 1.9f, 15.1f, 5.4f, 18.6f)
            moveTo(18.6f, 5.4f); curveTo(22.1f, 8.9f, 22.1f, 15.1f, 18.6f, 18.6f)
        }
    }

    val Lock: ImageVector by lazy {
        icon("lock") {
            box(5f, 10.5f, 14f, 9.5f, 2.2f)
            moveTo(8.5f, 10.5f); lineTo(8.5f, 7.6f); curveTo(8.5f, 5.6f, 10f, 4f, 12f, 4f); curveTo(14f, 4f, 15.5f, 5.6f, 15.5f, 7.6f); lineTo(15.5f, 10.5f)
            moveTo(12f, 14.3f); lineTo(12f, 16.4f)
        }
    }

    /** A telephone handset. */
    val Phone: ImageVector by lazy {
        icon("phone") {
            moveTo(6.6f, 4f); lineTo(9.2f, 4f); lineTo(10.8f, 8f); lineTo(8.8f, 9.7f); curveTo(9.9f, 12.1f, 11.9f, 14.1f, 14.3f, 15.2f)
            lineTo(16f, 13.2f); lineTo(20f, 14.8f); lineTo(20f, 17.4f); curveTo(20f, 18.9f, 18.8f, 20f, 17.4f, 20f)
            curveTo(10.2f, 19.6f, 4.4f, 13.8f, 4f, 6.6f); curveTo(4f, 5.2f, 5.1f, 4f, 6.6f, 4f); close()
        }
    }

    /** Tools: three tiles and a plus where the fourth would be. */
    val Tiles: ImageVector by lazy {
        icon("tiles") {
            box(4f, 4f, 6.8f, 6.8f, 1.8f); box(13.2f, 4f, 6.8f, 6.8f, 1.8f); box(4f, 13.2f, 6.8f, 6.8f, 1.8f)
            moveTo(16.6f, 13.6f); lineTo(16.6f, 19.6f); moveTo(13.6f, 16.6f); lineTo(19.6f, 16.6f)
        }
    }

    /** Routines and triggers: a clock. */
    val Clock: ImageVector by lazy {
        icon("clock") {
            dot(12f, 12f, 8.5f)
            moveTo(12f, 7.4f); lineTo(12f, 12f); lineTo(15.2f, 13.9f)
        }
    }

    /** Privacy: an eye with a line through it. */
    val EyeOff: ImageVector by lazy {
        icon("eye-off") {
            moveTo(3f, 12f); curveTo(5.4f, 7.7f, 8.4f, 5.6f, 12f, 5.6f); curveTo(15.6f, 5.6f, 18.6f, 7.7f, 21f, 12f)
            curveTo(18.6f, 16.3f, 15.6f, 18.4f, 12f, 18.4f); curveTo(8.4f, 18.4f, 5.4f, 16.3f, 3f, 12f); close()
            dot(12f, 12f, 2.6f)
            moveTo(5f, 4.5f); lineTo(19f, 19.5f)
        }
    }

    /** Copy this setup to another phone: one sheet in front of another. */
    val Copy: ImageVector by lazy {
        icon("copy") {
            box(8.5f, 8.5f, 11.5f, 11.5f, 2.2f)
            moveTo(15.5f, 8.5f); lineTo(15.5f, 6.2f); curveTo(15.5f, 5f, 14.5f, 4f, 13.3f, 4f); lineTo(6.2f, 4f); curveTo(5f, 4f, 4f, 5f, 4f, 6.2f)
            lineTo(4f, 13.3f); curveTo(4f, 14.5f, 5f, 15.5f, 6.2f, 15.5f); lineTo(8.5f, 15.5f)
        }
    }

    val Search: ImageVector by lazy { icon("search") { dot(10.6f, 10.6f, 6.1f); moveTo(15.1f, 15.1f); lineTo(20f, 20f) } }

    val CheckCircle: ImageVector by lazy { icon("check-circle") { dot(12f, 12f, 8.5f); moveTo(8.2f, 12.3f); lineTo(11f, 15.1f); lineTo(15.8f, 9.4f) } }

    val Star: ImageVector by lazy {
        icon("star") {
            moveTo(12f, 3.6f); lineTo(14.5f, 9f); lineTo(20.4f, 9.7f); lineTo(16f, 13.8f); lineTo(17.2f, 19.7f); lineTo(12f, 16.8f)
            lineTo(6.8f, 19.7f); lineTo(8f, 13.8f); lineTo(3.6f, 9.7f); lineTo(9.5f, 9f); close()
        }
    }
}
