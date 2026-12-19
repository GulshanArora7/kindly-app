package dev.kindly.assistant.device

import dev.kindly.assistant.core.BargeIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shipped keyword model can spell every word interrupting listens for. No sound: that needs a phone. */
class StopListenerModelTest {
    private fun spotter(phrases: List<String>) = java.io.File("src/main/assets/wake").let { assets ->
        KeywordSpotter(
            java.io.File(assets, "encoder.onnx").readBytes(), java.io.File(assets, "decoder.onnx").readBytes(),
            java.io.File(assets, "joiner.onnx").readBytes(), java.io.File(assets, "tokens.txt").readText(), phrases, StopListener.THRESHOLD,
        )
    }

    @Test
    fun `the model can spell stop and Kindly, so there is something to hear`() {
        spotter(BargeIn.PHRASES).use { assertEquals(BargeIn.PHRASES.toSet(), it.listeningFor.toSet()) }
        spotter(StopListener.PHRASES).use { assertEquals(StopListener.PHRASES.toSet(), it.listeningFor.toSet()) }
    }

    @Test
    fun `silence and hiss are never a keyword while talking either`() {
        spotter(BargeIn.PHRASES).use { model ->
            val hiss = ShortArray(16000 * 4) { ((it * 7919L) % 2001 - 1000).toShort() }
            for (sound in listOf(ShortArray(16000 * 3), hiss)) {
                model.reset()
                var at = 0
                var hit: KeywordSpotter.Hit? = null
                while (at + 320 <= sound.size && hit == null) {
                    hit = model.accept(sound.copyOfRange(at, at + 320))
                    at += 320
                }
                assertTrue(hit == null)
            }
        }
    }

    @Test
    fun `today's quiet threshold is kept`() {
        assertEquals(0.2f, StopListener.THRESHOLD)
    }
}
