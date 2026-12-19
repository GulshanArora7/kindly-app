package dev.kindly.assistant.device

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.kindly.assistant.core.Patience
import dev.kindly.assistant.core.SpeechGate
import dev.kindly.assistant.core.UserFacingException
import dev.kindly.assistant.core.Wav
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Which engine turns speech into text. */
enum class SttEngine(val label: String, val detail: String) {
    PHONE("Phone's speech service", "Recommended. What your phone uses for voice typing."),
    ON_DEVICE("On this phone only", "The phone's offline recogniser. Not on every phone."),
    WHISPER("Whisper through a service", "Most accurate. Needs a key; your voice is sent to that service."),
    ;

    /** True for the engines where Kindly records the audio itself, which the voice check needs. */
    val recordsItself: Boolean get() = this == WHISPER

    /**
     * True when "Only respond to my voice" can work with this engine. Whisper through a service
     * always can. The phone's own recogniser can from Android 13, where Kindly may make the
     * recording itself, check the voice, and only then hand the recording over to be recognised.
     */
    val canCheckVoice: Boolean get() = recordsItself || android.os.Build.VERSION.SDK_INT >= 33
}

data class SttConfig(
    val engine: SttEngine,
    val baseUrl: String,
    val model: String,
    val key: String,
    /** A language code such as "hi" or "en", or blank to let the engine detect it. */
    val language: String,
)

/** Records one spoken phrase, stopping by itself when the speaker goes quiet. Blocking: call off the main thread. */
object SpeechCapture {
    private const val SAMPLE_RATE = 16000
    private const val FRAME_SAMPLES = SAMPLE_RATE / 50 // 20 ms

    /** One spoken phrase with the silence before and after it removed. */
    class Clip(val pcm: ShortArray, /** The speaker was still going at the time limit, so the end of the request is missing. */ val ranLong: Boolean = false) {
        fun wav(): ByteArray {
            val bytes = ByteArray(pcm.size * 2)
            for (i in pcm.indices) {
                bytes[2 * i] = (pcm[i].toInt() and 0xFF).toByte()
                bytes[2 * i + 1] = ((pcm[i].toInt() shr 8) and 0xFF).toByte()
            }
            return Wav.wrap(bytes, SAMPLE_RATE)
        }
    }

    /** Returns the spoken phrase, or null when nobody spoke. [keepGoing] is checked so a cancel stops the microphone. */
    @SuppressLint("MissingPermission")
    /** With [answer] set, only a short reply spoken close to the phone is returned; anything else is treated as nothing heard. */
    fun record(answer: Boolean = false, near: Boolean = false, patience: Patience = Patience.QUICK, followUpWaitMillis: Int = 5000, keepGoing: () -> Boolean): Clip? {
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) throw UserFacingException("The microphone could not be opened.")
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, FRAME_SAMPLES * 8),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw UserFacingException("The microphone could not be opened.")
        }
        // An answer keeps its own short rule whatever the setting says; only a request is given more patience.
        val gate = if (answer) SpeechGate.forAnswer() else if (near) SpeechGate.forFollowUp(patience, followUpWaitMillis) else SpeechGate.forRequest(patience)
        var audio = ShortArray(SAMPLE_RATE * 8)
        var filled = 0
        val frame = ShortArray(FRAME_SAMPLES)
        try {
            recorder.startRecording()
            while (keepGoing()) {
                val read = recorder.read(frame, 0, frame.size)
                if (read <= 0) break
                if (filled + read > audio.size) audio = audio.copyOf(audio.size * 2)
                System.arraycopy(frame, 0, audio, filled, read)
                filled += read
                VoiceLevel.report(frame, read)
                when (gate.feed(frame, read)) {
                    SpeechGate.State.FINISHED -> {
                        // Someone still talking at the limit is conversation nearby, not a reply.
                        if (answer && gate.ranLong) return null
                        // Keep a fifth of a second either side of the speech; drop the waiting and the trailing quiet.
                        val from = ((gate.speechStartMillis - 200).coerceAtLeast(0) * (SAMPLE_RATE / 1000)).coerceAtMost(filled)
                        val to = ((gate.lastSpeechMillis + 200) * (SAMPLE_RATE / 1000)).coerceIn(from, filled)
                        return Clip(audio.copyOfRange(from, to), ranLong = gate.ranLong)
                    }
                    SpeechGate.State.NOTHING_HEARD -> return null
                    else -> Unit
                }
            }
            return null
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }
}

/** Sends a clip to an OpenAI-compatible transcription endpoint and returns the words. Blocking. */
internal object Transcriber {
    /** [expect] is a few ordinary words the answer is likely to contain. Names from the owner's phone are never passed here. */
    fun transcribe(wav: ByteArray, config: SttConfig, expect: List<String> = emptyList()): String {
        if (config.engine != SttEngine.WHISPER) throw UserFacingException("Choose the Whisper speech engine in Settings.")
        val base = config.baseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://")) throw UserFacingException("The transcription service's address must start with https://")
        if (config.key.isBlank()) throw UserFacingException("Add a key for the transcription service in Settings.")
        if (config.model.isBlank()) throw UserFacingException("Enter the transcription model's name in Settings.")

        val boundary = "kindly" + System.nanoTime()
        val body = ByteArrayOutputStream()
        fun field(name: String, value: String) {
            body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
        }
        field("model", config.model.trim())
        field("response_format", "json")
        if (expect.isNotEmpty()) field("prompt", expect.joinToString(", ") + ".")
        if (config.language.isNotBlank()) field("language", config.language.trim().substringBefore('-'))
        body.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
        body.write(wav)
        body.write("\r\n--$boundary--\r\n".toByteArray())

        val connection = try {
            URL("$base/audio/transcriptions").openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw UserFacingException("The transcription service's address is not valid.")
        }
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer ${config.key.trim()}")
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw UserFacingException(
                    when (code) {
                        401, 403 -> "The transcription service did not accept the key."
                        404 -> "The transcription model or address was not found."
                        429 -> "The transcription service is busy, or the account is out of credit."
                        else -> "The transcription service returned an error ($code)."
                    }
                )
            }
            return runCatching { JSONObject(text).optString("text") }.getOrDefault("").trim()
        } catch (e: java.io.IOException) {
            throw UserFacingException("Could not reach the transcription service.")
        } finally {
            connection.disconnect()
        }
    }
}
