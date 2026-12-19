package dev.kindly.assistant.device

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.kindly.assistant.core.Patience
import dev.kindly.assistant.core.UserFacingException
import dev.kindly.assistant.core.WakeWord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hands-free: listens for the name and passes on what follows.
 *
 * The name is caught by a small model made for exactly that ([KeywordSpotter]), which answers in
 * a fraction of a second, so the full speech engine only ever works on the request itself. The
 * name is recognised on the phone; nothing is sent anywhere until a request has followed it.
 *
 * It listens only while [mayListen] says so (the phone unlocked, screen on, Kindly idle, no call).
 */
class WakeListener(
    private val context: Context,
    private val scope: CoroutineScope,
    private val mayListen: () -> Boolean,
    /** Whether the phone is locked: a microphone refused there is not tried again until it is unlocked. */
    private val locked: () -> Boolean = { false },
    /** Why listening is paused to spare the battery, or null when it is not. Shown on the Hands-free page. */
    private val savingWhy: () -> String? = { null },
    private val stt: () -> SttConfig,
    private val lock: () -> VoiceLock?,
    /** How long a pause ends a request, read afresh for each one. */
    private val patience: () -> Patience = { Patience.QUICK },
    /** The request ran to the longest that is listened for in one breath. Called, with the words, just before [onCalled]. Main thread. */
    private val onRanLong: (String) -> Unit = {},
    /** The name has just been heard and the request is being listened to. Main thread. */
    private val onName: () -> Unit,
    /** The request that followed the name; empty when only the name was said. Main thread. */
    private val onCalled: (String) -> Unit,
    /** The name was heard but nothing came of it; the reason is empty when there is nothing to tell. Main thread. */
    private val onDropped: (String) -> Unit,
) {
    private var job: Job? = null

    /** What hands-free last heard and how long it took, so its behaviour can be seen instead of guessed at. */
    val status = MutableStateFlow("Not listening yet.")

    val isRunning: Boolean get() = job?.isActive == true

    fun start() {
        if (isRunning) return
        job = scope.launch(Dispatchers.IO) {
            val spotter = try {
                load(context)
            } catch (e: Exception) {
                status.value = "Hands-free could not start on this phone: ${e.message ?: "the listening model did not load"}"
                return@launch
            }
            try {
                status.value = READY
                var blockedOnLock = false
                var saving = false
                while (isActive) {
                    // The phone refused the microphone on the lock screen: leave it alone until unlocked.
                    if (blockedOnLock && !locked()) {
                        blockedOnLock = false
                        status.value = READY
                    }
                    if (blockedOnLock || !mayListen()) {
                        if (!blockedOnLock) savingWhy()?.let { status.value = it; saving = true }
                        delay(300)
                        continue
                    }
                    if (saving) {
                        saving = false
                        status.value = READY
                    }
                    val event = try {
                        listen(spotter)
                    } catch (e: UserFacingException) {
                        if (locked()) {
                            blockedOnLock = true
                            status.value = BLOCKED_ON_LOCK
                        } else {
                            status.value = e.message ?: "The microphone could not be opened."
                            delay(3000)
                        }
                        null
                    }
                    when (event) {
                        null -> Unit
                        is WakeCapture.Event.Request -> handle(event)
                        else -> {
                            status.value = "Heard \"${WakeWord.NAME}\" on its own. Listening for the request."
                            withContext(Dispatchers.Main) { onCalled("") }
                            delay(1000)
                        }
                    }
                }
            } finally {
                spotter.close()
            }
        }
    }

    /** Keeps the microphone open until the name is heard and the request after it is complete. */
    @SuppressLint("MissingPermission")
    private suspend fun listen(spotter: NameSpotter): WakeCapture.Event? {
        val minimum = AudioRecord.getMinBufferSize(WakeCapture.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) throw UserFacingException("The microphone could not be opened.")
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, WakeCapture.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, WakeCapture.SAMPLE_RATE),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw UserFacingException("The microphone could not be opened. Open Kindly and allow the microphone.")
        }
        val capture = WakeCapture(spotter, oneBreath = stt().engine.recordsItself, patience = patience())
        val slice = ShortArray(WakeCapture.SLICE)
        // The microphone is read a tenth of a second at a time, so the processor wakes ten times a second and
        // not fifty. The sound is still handed on in the same small slices, so the name is heard exactly as before.
        val chunk = ShortArray(WakeCapture.SLICE * SLICES_PER_READ)
        var named = false
        try {
            recorder.startRecording()
            // Some phones refuse the microphone without saying so (another app holds it, or the lock
            // screen blocks it). Treat that like a microphone that would not open, so the loop above
            // waits before trying again instead of reopening it hundreds of times a second.
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw UserFacingException(MIC_BUSY)
            capture.reset()
            while (scope.isActive && job?.isActive == true && mayListen()) {
                val got = recorder.read(chunk, 0, chunk.size)
                if (got <= 0) throw UserFacingException(MIC_BUSY)
                var at = 0
                while (at < got) {
                    val read = minOf(slice.size, got - at)
                    System.arraycopy(chunk, at, slice, 0, read)
                    at += read
                    if (named) VoiceLevel.report(slice, read)
                    when (val event = capture.feed(slice, read)) {
                        is WakeCapture.Event.None -> Unit
                        is WakeCapture.Event.Named -> {
                            named = true
                            status.value = "Heard \"${WakeWord.NAME}\". Listening to the request…"
                            withContext(Dispatchers.Main) { onName() }
                        }
                        else -> {
                            named = false
                            return event
                        }
                    }
                }
            }
            return null
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
            // Interrupted part-way through a request: let the screen stop saying "listening".
            if (named) withContext(Dispatchers.Main) { onDropped("") }
        }
    }

    private suspend fun handle(event: WakeCapture.Event.Request) {
        val config = stt()
        val voiceLock = lock()
        if (voiceLock != null && VoiceGuard.judge(context, event.whole, voiceLock).first != VoiceGuard.Verdict.OWNER) {
            LastHeard.keep(event.whole, "(not transcribed: the voice check turned it away)", "hands-free")
            status.value = "Heard \"${WakeWord.NAME}\", but it was not your voice. Ignored."
            withContext(Dispatchers.Main) { onDropped("That didn't sound like my owner, so I ignored it.") }
            return
        }
        val began = System.currentTimeMillis()
        val words = try {
            Transcriber.transcribe(SpeechCapture.Clip(event.request).wav(), config)
        } catch (e: Exception) {
            val reason = (e as? UserFacingException)?.message ?: "Speech recognition failed."
            status.value = "Heard \"${WakeWord.NAME}\", but the request could not be worked out: $reason"
            withContext(Dispatchers.Main) { onDropped(reason) }
            return
        }
        LastHeard.keep(event.whole, words, "hands-free")
        val took = (System.currentTimeMillis() - began) / 100 / 10.0
        // If a trace of the name was left at the front of the clip, drop it.
        val request = (WakeWord.match(words) ?: words).trim().trim(',', '.', ' ')
        status.value = if (request.isBlank()) {
            "Heard \"${WakeWord.NAME}\", but not what came after it."
        } else {
            "Heard \"${WakeWord.NAME}\", then \"${request.take(60)}\" (${took}s to work out)."
        }
        withContext(Dispatchers.Main) {
            if (event.ranLong && request.isNotBlank()) onRanLong(request)
            onCalled(request)
        }
        delay(1000)
    }

    fun stop() {
        job?.cancel()
        job = null
        status.value = "Hands-free is off."
    }

    companion object {
        private val READY = "Listening for \"${WakeWord.NAME}\"."
        private const val BLOCKED_ON_LOCK = "This phone does not let Kindly use the microphone on the lock screen. It will listen again once the phone is unlocked."
        private const val SLICES_PER_READ = 5
        private const val MIC_BUSY = "The microphone is busy or blocked right now. Trying again in a few seconds."

        /** How sure the model must be that it heard the name. Lower catches more and mistakes more. */
        const val THRESHOLD = 0.12f

        /** Builds the spotter from the model that ships inside the app. */
        fun load(context: Context): KeywordSpotter {
            fun asset(name: String) = context.assets.open("wake/$name").use { it.readBytes() }
            return KeywordSpotter(
                asset("encoder.onnx"), asset("decoder.onnx"), asset("joiner.onnx"),
                String(asset("tokens.txt")), listOf(WakeWord.NAME), THRESHOLD,
            )
        }
    }
}
