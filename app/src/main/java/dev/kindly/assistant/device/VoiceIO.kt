package dev.kindly.assistant.device

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.os.SystemClock
import android.speech.tts.UtteranceProgressListener
import dev.kindly.assistant.core.BargeIn
import dev.kindly.assistant.core.SpeechWait
import dev.kindly.assistant.core.CarryOn
import dev.kindly.assistant.core.ListeningStatus
import dev.kindly.assistant.core.Patience
import dev.kindly.assistant.core.Pauses
import dev.kindly.assistant.core.UserFacingException
import dev.kindly.assistant.core.YesNo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Voice in and out, using the phone's own speech services: no extra key, and the audio goes to
 * whichever speech service the phone is set up with, not to the AI model. Use from the main thread.
 */
class VoiceIO(
    private val context: Context,
    /** Read each time, so a change in Settings takes effect on the next request. */
    private val stt: () -> SttConfig = { SttConfig(SttEngine.PHONE, "", "", "", "") },
    /** Non-null when "only respond to my voice" is on. */
    private val lock: () -> VoiceLock? = { null },
    /** True when "Interrupt Kindly by voice" is on: speech is then said a sentence at a time so it is known which one is playing. */
    private val splitSpeech: () -> Boolean = { false },
    /** How long a pause ends a request, read each time. Never used for a yes-or-no answer. */
    private val patience: () -> Patience = { Patience.QUICK },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var whisperJob: Job? = null

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var tones: ToneGenerator? = null

    var isListening = false
        private set

    /**
     * True when the request just handed over ran to the longest that is listened for in one go, so its end may be
     * missing. Set before the result is delivered and cleared when listening starts again.
     */
    @Volatile
    var ranLong = false
        private set

    init {
        tts = TextToSpeech(context.applicationContext) { status -> ttsReady = status == TextToSpeech.SUCCESS }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val sentence = sentences[utteranceId ?: return] ?: return
                activeId = utteranceId
                track.started(sentence.first, sentence.second)
            }

            override fun onDone(utteranceId: String?) = over(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = over(utteranceId)

            override fun onStop(utteranceId: String?, interrupted: Boolean) = over(utteranceId)
        })
    }

    // What is being said, a sentence at a time (only when interrupting by voice is on).
    private val track = BargeIn.SpeechTrack { SystemClock.elapsedRealtime() }
    private val sentences = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Boolean>>()
    @Volatile private var activeId: String? = null
    private var speechNumber = 0

    // An end that belongs to a sentence already replaced by a newer one must not undo the newer one.
    private fun over(id: String?) {
        if (id != null) unfinished.remove(id)
        if (id != null && id == activeId) track.ended()
    }

    /**
     * Everything handed to the speech engine that it has not yet reported finished. The engine's own
     * "is speaking" answer can say no for a moment in the middle of a long answer; this cannot.
     */
    private val unfinished = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** What is being spoken now, for telling Kindly's own voice from the owner's. */
    fun speechMoment(): BargeIn.Moment = track.moment()

    fun hasMicPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Listens for one spoken request. [onPartial] gets the words so far, [onResult] the final
     * text, and [onFailure] a short reason when nothing usable was heard.
     */
    fun listen(onPartial: (String) -> Unit, onResult: (String) -> Unit, onFailure: (String) -> Unit) =
        listen(onPartial, onResult, onFailure, answer = null)

    /** A yes-or-no answer that was heard, and whether the voice could be confirmed as the owner's. */
    class Answer(val words: String, val ownerConfirmed: Boolean, val voiceMismatch: Boolean = false)

    private fun listen(
        onPartial: (String) -> Unit, onResult: (String) -> Unit, onFailure: (String) -> Unit, answer: ((Answer) -> Unit)?, near: Boolean = false,
    ) {
        val config = stt()
        if (config.engine.recordsItself) {
            listenWithWhisper(config, onPartial, onResult, onFailure, answer, near)
            return
        }
        val offline = config.engine == SttEngine.ON_DEVICE
        if (offline && !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))) {
            onFailure("This phone has no offline speech recognition. Choose another engine in Settings.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onFailure("This phone has no speech recognition service set up.")
            return
        }
        if (lock() != null) {
            // Checking whose voice it is needs the sound itself. From Android 13 Kindly can record it,
            // check it, and then hand that same recording to the phone's recogniser.
            if (Build.VERSION.SDK_INT >= 33) {
                listenCheckedWithPhone(config, offline, onPartial, onResult, onFailure, answer, near)
                return
            }
            if (answer == null) {
                onFailure("On this Android version, \"Only my voice\" needs Whisper through a service. Choose it in Settings.")
                return
            }
        }
        stopSpeaking()
        cancelListening()
        ranLong = false

        // A request, not an answer, may be carried on: if it sounds unfinished, listening restarts at once.
        // Quick keeps the old behaviour, so it never does.
        val level = patience()
        val carry = if (answer == null && level != Patience.QUICK) CarryOn(level, SystemClock::elapsedRealtime) else null
        val silences = if (answer == null) Pauses.silences(level) else null
        isListening = true
        cue(start = true)
        phoneListen(offline, config, silences, carry, onPartial, onResult, onFailure, answer, restart = false, run = PhoneRun())
    }

    /** One owner request or answer being listened for, across any restarts. */
    private class PhoneRun {
        var finished = false
    }

    /**
     * One go with the phone's recogniser. With [carry], a result that sounds unfinished starts another go at once,
     * without the start tone, and the words so far stay on screen; the next result is added on. A restart that
     * hears nothing ends the request as it stands, with no error.
     */
    private fun phoneListen(
        offline: Boolean, config: SttConfig, silences: Pauses.Silences?, carry: CarryOn?,
        onPartial: (String) -> Unit, onResult: (String) -> Unit, onFailure: (String) -> Unit, answer: ((Answer) -> Unit)?,
        restart: Boolean, run: PhoneRun,
    ) {
        val speech = if (offline && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        recognizer = speech
        var began = false

        fun deliver(text: String?, problem: String) {
            if (run.finished) return
            run.finished = true
            isListening = false
            cue(start = false)
            if (recognizer === speech) {
                recognizer = null
                runCatching { speech.destroy() }
            }
            if (text.isNullOrBlank()) onFailure(problem)
            else if (answer != null) answer(Answer(text, ownerConfirmed = lock() == null))
            else onResult(text)
        }

        /** Handles what the carry-on rule decided. Only called when there is a [carry]. */
        fun decided(decision: CarryOn.Decision) {
            when (decision) {
                is CarryOn.Decision.Finish -> deliver(decision.text, "I didn't catch that.")
                is CarryOn.Decision.Restart -> {
                    onPartial(decision.soFar)
                    if (recognizer === speech) recognizer = null
                    runCatching { speech.destroy() }
                    phoneListen(offline, config, silences, carry, onPartial, onResult, onFailure, answer, restart = true, run = run)
                }
            }
        }

        speech.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() { began = true }
            override fun onRmsChanged(rmsdB: Float) = VoiceLevel.reportDecibels(rmsdB)
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                if (run.finished || recognizer !== speech) return
                val text = best(partialResults) ?: return
                // The words from before the restart stay on screen, with the new ones after them.
                onPartial(if (carry != null && carry.soFar.isNotEmpty()) "${carry.soFar} $text" else text)
            }

            override fun onResults(results: Bundle?) {
                if (run.finished || recognizer !== speech) return
                val text = best(results)
                when {
                    carry == null -> deliver(text, "I didn't catch that.")
                    text.isNullOrBlank() -> if (carry.soFar.isEmpty()) deliver(null, "I didn't catch that.") else decided(carry.heardNothing())
                    else -> decided(carry.result(text))
                }
            }

            override fun onError(error: Int) {
                if (run.finished || recognizer !== speech) return
                // After a restart, quiet is not a failure: what was said stands.
                if (carry != null && carry.soFar.isNotEmpty()) {
                    val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    return decided(if (quiet) carry.heardNothing() else carry.failed())
                }
                deliver(
                    null,
                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Open Kindly and allow the microphone."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs a connection right now."
                        else -> "I didn't catch that."
                    },
                )
            }
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        if (config.language.isNotBlank()) intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, config.language.trim())
        // Many phones ignore these three; the carry-on above is what covers for those.
        if (silences != null) {
            intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silences.completeMillis.toLong())
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, silences.possiblyCompleteMillis.toLong())
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, silences.minimumMillis.toLong())
        }
        speech.startListening(intent)
        if (restart) {
            // Someone who has finished says nothing more. Without a word soon, the request stands as it is.
            scope.launch {
                delay(CarryOn.RESTART_WAIT_MILLIS)
                if (!began && !run.finished && recognizer === speech && carry != null) decided(carry.heardNothing())
            }
        }
    }

    /**
     * The phone's recogniser with the voice check on. Kindly records the phrase itself and compares
     * the voice with the owner's. Only a recording that passes is handed to the phone's recogniser,
     * so the words that come back are the words of the voice that was checked, and nothing else.
     */
    @androidx.annotation.RequiresApi(33)
    private fun listenCheckedWithPhone(
        config: SttConfig, offline: Boolean, onPartial: (String) -> Unit, onResult: (String) -> Unit, onFailure: (String) -> Unit,
        answer: ((Answer) -> Unit)?, near: Boolean,
    ) {
        stopSpeaking()
        cancelListening()
        ranLong = false
        isListening = true
        cue(start = true)
        whisperJob = scope.launch {
            fun fail(message: String) {
                isListening = false
                cue(start = false)
                onFailure(message)
            }
            val clip = withContext(Dispatchers.IO) { runCatching { SpeechCapture.record(answer = answer != null, near = near, patience = patience(), followUpWaitMillis = followUpWaitMillis, keepGoing = { isActive }) }.getOrNull() }
            if (clip == null) return@launch fail("I didn't catch that.")
            ranLong = answer == null && clip.ranLong
            val voiceLock = lock()
            // The owner has stopped speaking: say so at once, rather than leave the screen unchanged while the voice is compared.
            if (voiceLock != null && answer == null) onPartial(ListeningStatus.CHECKING)
            val judged = if (voiceLock == null) VoiceGuard.Verdict.OWNER to 1f else withContext(Dispatchers.IO) { VoiceGuard.judge(context, clip.pcm, voiceLock) }
            val check = if (voiceLock == null) "" else ", voice match ${"%.2f".format(judged.second)} (needs ${"%.2f".format(voiceLock.threshold)}): ${judged.first.name.lowercase().replace('_', ' ')}"
            val what = if (answer != null) "an answer" else "a request"
            when (judged.first) {
                VoiceGuard.Verdict.NOT_READY -> {
                    LastHeard.keep(clip.pcm, "(not recognised)", what + check)
                    return@launch fail("The voice check is on but isn't set up. Open Kindly's settings and record your voice again.")
                }
                VoiceGuard.Verdict.STRANGER -> {
                    LastHeard.keep(clip.pcm, "(not recognised: the voice did not match)", what + check)
                    if (answer == null) return@launch fail("That didn't sound like my owner, so I ignored it.")
                    isListening = false
                    answer(Answer("", ownerConfirmed = false, voiceMismatch = true))
                    return@launch
                }
                VoiceGuard.Verdict.TOO_SHORT -> if (answer == null) {
                    LastHeard.keep(clip.pcm, "(not recognised: too short to check)", what + check)
                    return@launch fail("That was too short to tell whose voice it was. Say a little more.")
                }
                VoiceGuard.Verdict.OWNER -> Unit
            }
            val confirmed = judged.first == VoiceGuard.Verdict.OWNER
            cue(start = false)
            if (answer == null) onPartial(ListeningStatus.WORKING)

            val speech = if (offline) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = speech
            var done = false
            fun finish(words: String?, problem: String?) {
                if (done) return
                done = true
                isListening = false
                runCatching { speech.destroy() }
                if (recognizer === speech) recognizer = null
                LastHeard.keep(clip.pcm, words ?: "(not recognised)", what + check)
                when {
                    words.isNullOrBlank() -> onFailure(problem ?: "I didn't catch that.")
                    answer != null -> answer(Answer(words, confirmed))
                    else -> onResult(words)
                }
            }
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onResults(results: Bundle?) = finish(best(results), null)
                override fun onError(error: Int) = finish(
                    null,
                    when (error) {
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs a connection right now."
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't catch that."
                        else -> CANNOT_TAKE_RECORDING
                    },
                )
            })
            // The recording goes to the recogniser through a pipe: it reads what Kindly writes, and nothing from the microphone.
            val pipe = runCatching { android.os.ParcelFileDescriptor.createPipe() }.getOrNull() ?: return@launch finish(null, CANNOT_TAKE_RECORDING)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
            if (config.language.isNotBlank()) intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, config.language.trim())
            runCatching { speech.startListening(intent) }.onFailure { return@launch finish(null, CANNOT_TAKE_RECORDING) }
            runCatching { pipe[0].close() }
            launch(Dispatchers.IO) {
                runCatching {
                    android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                        val bytes = ByteArray(clip.pcm.size * 2)
                        for (i in clip.pcm.indices) {
                            bytes[2 * i] = (clip.pcm[i].toInt() and 0xFF).toByte()
                            bytes[2 * i + 1] = ((clip.pcm[i].toInt() shr 8) and 0xFF).toByte()
                        }
                        out.write(bytes)
                        // A second of quiet, so the recogniser can tell the speaker has finished.
                        out.write(ByteArray(16000 * 2))
                    }
                }
            }
            // A recogniser that ignores the recording would wait for ever. One that reads it no faster than it was
            // spoken needs the length of the recording as well, which with a minute-long request is not short.
            delay(12_000L + clip.pcm.size / 16)
            finish(null, CANNOT_TAKE_RECORDING)
        }
    }

    /**
     * Whisper: Kindly records the phrase itself, stops when the speaker goes quiet, then sends the
     * clip to the transcription service. There are no words to show until the whole phrase is in.
     */
    private fun listenWithWhisper(
        config: SttConfig, onPartial: (String) -> Unit, onResult: (String) -> Unit, onFailure: (String) -> Unit, answer: ((Answer) -> Unit)?,
        near: Boolean = false,
    ) {
        var confirmed = true
        var mismatch = false
        stopSpeaking()
        cancelListening()
        ranLong = false
        isListening = true
        cue(start = true)
        whisperJob = scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    val clip = SpeechCapture.record(answer = answer != null, near = near, patience = patience(), followUpWaitMillis = followUpWaitMillis, keepGoing = { isActive })
                    ranLong = answer == null && clip?.ranLong == true
                    val voiceLock = lock()
                    if (clip != null && voiceLock != null && answer == null) withContext(Dispatchers.Main) { onPartial(ListeningStatus.CHECKING) }
                    val judged = if (clip != null && voiceLock != null) VoiceGuard.judge(context, clip.pcm, voiceLock) else (VoiceGuard.Verdict.OWNER to 1f)
                    val whose = judged.first
                    // What the voice check made of it, for the Last recording card.
                    val check = if (voiceLock == null) "" else ", voice match ${"%.2f".format(judged.second)} (needs ${"%.2f".format(voiceLock.threshold)}): ${whose.name.lowercase().replace('_', ' ')}"
                    // Only a voice that was actually matched counts as the owner's. An answer too short to
                    // compare is not treated as theirs: the question tells them to say a few more words.
                    confirmed = whose == VoiceGuard.Verdict.OWNER
                    if (clip == null) null to "I didn't catch that."
                    // A one-word answer is too short to tell voices apart. It is still heard, and the
                    // caller decides what an unconfirmed voice may do (it may say no, never yes).
                    // Clearly somebody else's voice: not an answer at all, whatever it said.
                    else if (answer != null && whose == VoiceGuard.Verdict.STRANGER) {
                        // Said so on the question, so the owner is not left guessing why nothing happens.
                        mismatch = true
                        LastHeard.keep(clip.pcm, "(not transcribed)", "an answer$check")
                        "" to null
                    }
                    else if (answer != null) {
                        withContext(Dispatchers.Main) { cue(start = false) }
                        val words = Transcriber.transcribe(clip.wav(), config, YesNo.EXPECTED)
                        LastHeard.keep(clip.pcm, words, "an answer$check")
                        if (words.isBlank()) null to "I didn't catch that." else words to null
                    }
                    else if (whose == VoiceGuard.Verdict.STRANGER) null to "That didn't sound like my owner, so I ignored it."
                    else if (whose == VoiceGuard.Verdict.TOO_SHORT) null to "That was too short to tell whose voice it was. Say a little more."
                    else if (whose == VoiceGuard.Verdict.NOT_READY) null to "The voice check is on but isn't set up. Open Kindly's settings and record your voice again."
                    else {
                        withContext(Dispatchers.Main) {
                            cue(start = false)
                            onPartial(ListeningStatus.WORKING)
                        }
                        val words = Transcriber.transcribe(clip.wav(), config)
                        LastHeard.keep(clip.pcm, words, "a request$check")
                        if (words.isBlank()) null to "I didn't catch that." else words to null
                    }
                } catch (e: UserFacingException) {
                    null to (e.message ?: "Speech recognition failed.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null to "Speech recognition failed."
                }
            }
            isListening = false
            val (words, problem) = outcome
            if (words != null && answer != null) answer(Answer(words, confirmed, mismatch)) else if (words != null) onResult(words) else {
                cue(start = false)
                onFailure(problem ?: "I didn't catch that.")
            }
        }
    }

    /** How long a follow-up waits for the first word. Longer during a shopping session; set just before listening. */
    @Volatile var followUpWaitMillis: Int = 5000

    /** Listens for one phrase and returns it, or null if nothing usable was heard. Cancelling stops the microphone. */
    suspend fun listenOnce(near: Boolean = false): String? = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancelListening() }
        listen(
            onPartial = {},
            onResult = { if (cont.isActive) cont.resume(it) },
            onFailure = { if (cont.isActive) cont.resume(null) },
            answer = null,
            near = near,
        )
    }

    /** Listens for a yes or no. The speech engine is told which words to expect. Null if nothing was heard. */
    suspend fun listenForAnswer(): Answer? = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancelListening() }
        listen(
            onPartial = {},
            onResult = {},
            onFailure = { if (cont.isActive) cont.resume(null) },
            answer = { if (cont.isActive) cont.resume(it) },
        )
    }

    fun cancelListening() {
        isListening = false
        whisperJob?.cancel()
        whisperJob = null
        recognizer?.let {
            it.cancel()
            it.destroy()
        }
        recognizer = null
    }

    /** When something was last handed to the speech engine, so a wait knows speech is about to begin. */
    @Volatile
    private var spokeAt = 0L

    fun speak(text: String) {
        if (!ttsReady) return
        spokeAt = android.os.SystemClock.elapsedRealtime()
        val parts = if (splitSpeech()) BargeIn.sentences(text) else emptyList()
        val round = ++speechNumber
        // Whatever was still being said is replaced, so it is no longer waited for.
        unfinished.clear()
        if (parts.isEmpty()) {
            val id = "kindly-$round"
            unfinished += id
            if (tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) unfinished -= id
            return
        }
        // One utterance per sentence. The first replaces anything still being said; the rest wait their turn.
        sentences.clear()
        parts.forEachIndexed { i, part ->
            val id = "kindly-$round-$i"
            sentences[id] = part to (i == 0)
            unfinished += id
            if (tts?.speak(part, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) unfinished -= id
        }
    }

    /** Waits until Kindly has finished talking, so the microphone never hears Kindly's own voice. */
    suspend fun awaitQuiet() {
        val wait = SpeechWait(expecting = android.os.SystemClock.elapsedRealtime() - spokeAt < SpeechWait.START_MILLIS)
        do delay(SpeechWait.STEP_MILLIS) while (!wait.look(isSpeaking))
    }

    /** A short tone when listening starts and a lower one when it stops, so it is never a guess. */
    private fun cue(start: Boolean) {
        runCatching {
            val tone = tones ?: ToneGenerator(AudioManager.STREAM_MUSIC, 45).also { tones = it }
            tone.startTone(if (start) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_ACK, 90)
        }
    }

    val isSpeaking: Boolean get() = unfinished.isNotEmpty() || tts?.isSpeaking == true

    /** A short tone meaning "I heard my name". */
    fun acknowledge() = cue(start = true)

    fun stopSpeaking() {
        unfinished.clear()
        tts?.stop()
        track.finished()
    }

    fun release() {
        cancelListening()
        scope.cancel()
        tts?.shutdown()
        runCatching { tones?.release() }
        tones = null
        tts = null
    }

    private fun best(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()


    private companion object {
        const val CANNOT_TAKE_RECORDING = "This phone's speech service did not accept Kindly's recording, so the voice check cannot be used with it. Choose Whisper through a service, or turn the voice check off."
    }
}
