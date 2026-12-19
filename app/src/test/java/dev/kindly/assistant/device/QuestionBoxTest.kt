package dev.kindly.assistant.device

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The box a long question sits in on the confirmation card. The card itself needs a live window, so
 * this checks the box: a long text is whole inside it, the box stops at its cap, and it scrolls.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class QuestionBoxTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val width = 1000
    private val cap = 600

    private fun box(words: String): Pair<CappedScrollView, TextView> {
        val text = TextView(app).apply { textSize = 17f; this.text = words }
        val box = CappedScrollView(app, cap).apply { addView(text) }
        box.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST))
        box.layout(0, 0, box.measuredWidth, box.measuredHeight)
        return box to text
    }

    @Test
    fun `a short question is as tall as its words`() {
        val (box, text) = box("Should I call Mum?")
        assertTrue(box.measuredHeight < cap)
        assertEquals(text.measuredHeight, box.measuredHeight)
    }

    @Test
    fun `a very long question stops at the cap and scrolls, with every word still in it`() {
        val words = "Should I type \"" + "the door code is in this very long message ".repeat(60) + "THE END\" in Chat?"
        val (box, text) = box(words)
        assertEquals(cap, box.measuredHeight)
        assertTrue(text.measuredHeight > cap)
        assertTrue(box.canScrollVertically(1))
        assertTrue(text.text.endsWith("THE END\" in Chat?"))
        val sheet = Bitmap.createBitmap(width, cap, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(0xFFFFFFFF.toInt())
        box.draw(canvas)
        File("build/screenshots/question-long.png").apply { parentFile?.mkdirs() }.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `four hundred characters wrap and fit`() {
        val (box, text) = box("x".repeat(20) + " " + "word ".repeat(76))
        assertTrue(box.measuredHeight <= cap)
        assertTrue(text.lineCount > 3)
    }
}
