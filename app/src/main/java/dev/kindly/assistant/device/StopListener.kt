package dev.kindly.assistant.device

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import dev.kindly.assistant.core.BargeIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Listens for the owner's "stop", and, if "Interrupt Kindly by voice" is on, for "Kindly" and
 * "stop" while Kindly is talking.
 *
 * It uses the same small on-phone model that hears the name ([KeywordSpotter]), so nothing is
 * recorded, transcribed or sent anywhere. What to listen for, and what a hit means, is decided by
 * the rules in [BargeIn]; this class only holds the microphone open and feeds the model. It is the
 * one place that listens during a task or during speech, so it never competes with a second
 * recorder: [listenFor] says [BargeIn.Listen.NONE] whenever the app, a call or the owner's own
 * recognition has the microphone.
 */
class StopListener(
    private val context: Context,
    private val scope: CoroutineScope,
    /** What to listen for right now. Read on every slice of sound, so it must be cheap. */
    private val listenFor: () -> BargeIn.Listen,
    /** Non-null when "only my voice" is on. */
    private val lock: () -> VoiceLock?,
    /** What is being spoken now, for the guards against hearing Kindly itself. */
    private val moment: () -> BargeIn.Moment,
    /** A word was heard and counts. Main thread. */
    private val onHit: (BargeIn.Keyword, BargeIn.Listen) -> Unit,
) {
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            val quiet = runCatching { load(context) }.getOrNull() ?: return@launch
            var barge: KeywordSpotter? = null
            try {
                while (isActive) {
                    if (listenFor() == BargeIn.Listen.NONE) {
                        delay(300)
                        continue
                    }
                    // The model for talking time is only loaded once it is wanted.
                    if (barge == null && listenFor() == BargeIn.Listen.BARGE) barge = runCatching { loadBarge(context) }.getOrNull()
                    // If the microphone is busy for a moment, try again shortly rather than give up.
                    val heard = runCatching { hears(quiet, barge) }.getOrNull()
                    if (heard != null) withContext(Dispatchers.Main) { onHit(heard.first, heard.second) }
                    delay(300)
                }
            } finally {
                quiet.close()
                barge?.close()
            }
        }
    }

    /** Switches the echo and noise filters on the microphone's session; null on a phone that has neither. */
    private class Filters(sessionId: Int) {
        private val echo = runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(sessionId) else null }.getOrNull()
        private val noise = runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(sessionId) else null }.getOrNull()

        fun on(enabled: Boolean) {
            runCatching { echo?.enabled = enabled }
            runCatching { noise?.enabled = enabled }
        }

        fun release() {
            runCatching { echo?.release() }
            runCatching { noise?.release() }
        }
    }

    /**
     * Keeps the microphone open until a word that counts is heard, or listening is no longer
     * wanted. Returns which word, and what was being listened for when it came.
     */
    @SuppressLint("MissingPermission")
    private fun hears(quiet: KeywordSpotter, barge: KeywordSpotter?): Pair<BargeIn.Keyword, BargeIn.Listen>? {
        val minimum = AudioRecord.getMinBufferSize(WakeCapture.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return null
        // The source stays VOICE_RECOGNITION, as for the name: the keyword model was fed that
        // sound, and VOICE_COMMUNICATION would add its own gain and filtering to what it hears.
        // Echo cancelling is asked for on the session instead, and only while Kindly is talking.
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, WakeCapture.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, WakeCapture.SAMPLE_RATE),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return null
        }
        val filters = Filters(recorder.audioSessionId)
        val slice = ShortArray(WakeCapture.SLICE)
        // The last couple of seconds, so a word that was heard can be checked against the owner's voice.
        val recent = ShortArray(WINDOW)
        var held = 0
        var current = BargeIn.Listen.NONE
        var spotter: KeywordSpotter? = null
        try {
            recorder.startRecording()
            while (job?.isActive == true) {
                val want = listenFor()
                if (want == BargeIn.Listen.NONE) return null
                if (want != current) {
                    current = want
                    spotter = if (want == BargeIn.Listen.BARGE) barge else quiet
                    spotter?.reset()
                    filters.on(want == BargeIn.Listen.BARGE)
                }
                val model = spotter ?: return null
                val read = recorder.read(slice, 0, slice.size)
                if (read <= 0) return null
                // Newest sound at the end.
                System.arraycopy(recent, read, recent, 0, WINDOW - read)
                System.arraycopy(slice, 0, recent, WINDOW - read, read)
                held = minOf(WINDOW, held + read)
                val hit = model.accept(slice, read) ?: continue
                val keyword = BargeIn.keywordOf(hit.phrase) ?: continue
                if (!BargeIn.counts(want, BargeIn.Hit(keyword, hit.confidence), moment())) continue
                val voiceLock = lock()
                if (BargeIn.needsVoiceCheck(want, voiceLock != null)) {
                    val sound = recent.copyOfRange(WINDOW - held, WINDOW)
                    val speaker = voiceLock?.let { check(sound, it) }
                    if (!BargeIn.voiceAllows(true, speaker)) continue
                }
                return keyword to want
            }
            return null
        } finally {
            runCatching { recorder.stop() }
            filters.release()
            recorder.release()
        }
    }

    private fun check(sound: ShortArray, voiceLock: VoiceLock): BargeIn.Speaker =
        when (VoiceGuard.judge(context, sound, voiceLock).first) {
            VoiceGuard.Verdict.OWNER -> BargeIn.Speaker.OWNER
            VoiceGuard.Verdict.STRANGER -> BargeIn.Speaker.STRANGER
            VoiceGuard.Verdict.TOO_SHORT -> BargeIn.Speaker.TOO_SHORT
            VoiceGuard.Verdict.NOT_READY -> BargeIn.Speaker.NOT_READY
        }

    fun stop() {
        job?.cancel()
        job = null
    }

    companion object {
        val PHRASES = listOf("stop", "Kindly stop")

        /** How sure the model must be. Higher than for the name: one short word is easier to mishear. */
        const val THRESHOLD = BargeIn.QUIET_THRESHOLD

        /** Two seconds of sound, kept for the voice check. A word alone is under the 0.8 s the speaker model needs. */
        private const val WINDOW = WakeCapture.SAMPLE_RATE * 2

        private fun asset(context: Context, name: String) = context.assets.open("wake/$name").use { it.readBytes() }

        private fun spotter(context: Context, phrases: List<String>) = KeywordSpotter(
            asset(context, "encoder.onnx"), asset(context, "decoder.onnx"), asset(context, "joiner.onnx"),
            String(asset(context, "tokens.txt")), phrases, THRESHOLD,
        )

        fun load(context: Context): KeywordSpotter = spotter(context, PHRASES)

        /** The model for while Kindly talks. It reports at the quiet threshold; [BargeIn] then applies the stricter one. */
        fun loadBarge(context: Context): KeywordSpotter = spotter(context, BargeIn.PHRASES)
    }
}
