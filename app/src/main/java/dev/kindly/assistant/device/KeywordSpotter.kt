package dev.kindly.assistant.device

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import dev.kindly.assistant.core.FbankStream
import dev.kindly.assistant.core.KeywordGraph
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.exp
import kotlin.math.ln

/** What [WakeCapture] needs from the name listener, so the capture can be tested without the model. */
interface NameSpotter {
    fun reset()
    fun accept(pcm: ShortArray, length: Int): KeywordSpotter.Hit?
}

/**
 * Listens for a few chosen phrases in sound that keeps arriving, and reports one within a
 * fraction of a second of it being said. It is a very small speech model (about 5 MB) that only
 * follows the phrases it was given, so it is cheap enough to leave running.
 *
 * The model is the open "zipformer" keyword spotter from the k2/sherpa project; this class feeds
 * it the way that project does. Everything stays on the phone. Not safe to share between threads.
 */
class KeywordSpotter(
    encoder: ByteArray,
    decoder: ByteArray,
    joiner: ByteArray,
    tokens: String,
    phrases: List<String>,
    /** How sure the model must be, from 0 to 1, averaged over the pieces of the phrase. */
    private val threshold: Float = 0.25f,
    boost: Float = 1.0f,
) : NameSpotter, AutoCloseable {
    /** A phrase that was heard, and where it sat in the audio fed in since the last [reset], in samples. */
    class Hit(val phrase: String, val startSample: Long, val endSample: Long, val confidence: Float)

    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1)
        setInterOpNumThreads(1)
    }
    private val enc = env.createSession(encoder, options)
    private val dec = env.createSession(decoder, options)
    private val join = env.createSession(joiner, options)

    private val chunk = enc.metadata.customMetadata.getValue("T").toInt()
    private val shift = enc.metadata.customMetadata.getValue("decode_chunk_len").toInt()
    private val contextSize = dec.metadata.customMetadata["context_size"]?.toInt() ?: 2
    private val stateNames = enc.inputNames.filter { it != "x" }
    private val joinInputs = join.inputNames.toList()

    private val vocabulary: Map<String, Int> = tokens.lineSequence().filter { it.isNotBlank() }
        .associate { it.substringBeforeLast(' ') to it.substringAfterLast(' ').trim().toInt() }
    private val unknown = vocabulary["<unk>"] ?: -1
    private val graph: KeywordGraph

    /** The phrases that could be spelled in the model's vocabulary; the others cannot be listened for. */
    val listeningFor: List<String>

    private class Hyp(
        val ys: LongArray,
        var logProb: Double,
        val probs: FloatArray,
        val times: IntArray,
        val node: KeywordGraph.Node,
        val trailingBlanks: Int,
    )

    private val features = FbankStream()
    private val rows = ArrayList<FloatArray>()
    private var states: Map<String, OnnxTensor> = emptyMap()
    private var held: OrtSession.Result? = null
    private var hyps: List<Hyp> = emptyList()
    private var frame = 0
    private var encoderWidth = 1
    private val decoded = HashMap<Long, FloatArray>()

    init {
        val usable = phrases.mapNotNull { phrase -> KeywordGraph.pieces(phrase, vocabulary)?.let { phrase to it } }
        listeningFor = usable.map { it.first }
        graph = KeywordGraph(usable, boost)
        reset()
    }

    /** Forgets everything heard so far. Call after a gap in the audio. */
    override fun reset() {
        features.reset()
        rows.clear()
        held?.close()
        held = null
        states.values.forEach { it.close() }
        states = stateNames.associateWith { name ->
            // One stream at a time, so any size the model leaves open is 1.
            val shape = (enc.inputInfo.getValue(name).info as TensorInfo).shape.map { if (it < 0) 1L else it }.toLongArray()
            val size = shape.fold(1L) { a, b -> a * b }.toInt()
            if (name == "processed_lens") OnnxTensor.createTensor(env, LongBuffer.allocate(size), shape)
            else OnnxTensor.createTensor(env, FloatBuffer.allocate(size), shape)
        }
        hyps = listOf(blank())
        frame = 0
    }

    private fun blank() = Hyp(LongArray(contextSize), 0.0, FloatArray(0), IntArray(0), graph.root, 0)

    /** Feeds more microphone audio. Returns a phrase if one has just been completed. */
    fun accept(pcm: ShortArray): Hit? = accept(pcm, pcm.size)

    override fun accept(pcm: ShortArray, length: Int): Hit? {
        rows += features.accept(pcm, length)
        var hit: Hit? = null
        while (rows.size >= chunk) {
            val out = encode()
            repeat(shift) { rows.removeAt(0) }
            val width = encoderWidth
            for (t in 0 until out.size / width) {
                val found = decodeFrame(out, t * width, width)
                frame++
                if (found != null && hit == null) hit = found
            }
        }
        return hit
    }

    private fun encode(): FloatArray {
        val x = FloatBuffer.allocate(chunk * 80)
        for (i in 0 until chunk) x.put(rows[i])
        x.rewind()
        OnnxTensor.createTensor(env, x, longArrayOf(1, chunk.toLong(), 80)).use { input ->
            val result = enc.run(mapOf("x" to input) + states)
            val encoded = result.get("encoder_out").get() as OnnxTensor
            encoderWidth = encoded.info.shape.last().toInt()
            val out = encoded.floatBuffer
            val copy = FloatArray(out.remaining()).also { out.get(it) }
            val old = held
            val oldStates = states
            states = stateNames.associateWith { result.get("new_$it").get() as OnnxTensor }
            held = result
            if (old != null) old.close() else oldStates.values.forEach { it.close() }
            return copy
        }
    }

    private fun decoderOut(ys: LongArray): FloatArray {
        val key = ys.fold(0L) { acc, y -> acc * 100_000 + y }
        return decoded.getOrPut(key) {
            OnnxTensor.createTensor(env, LongBuffer.wrap(ys.copyOfRange(ys.size - contextSize, ys.size)), longArrayOf(1, contextSize.toLong())).use { y ->
                dec.run(mapOf(dec.inputNames.first() to y)).use { r ->
                    val buffer = (r.get(0) as OnnxTensor).floatBuffer
                    FloatArray(buffer.remaining()).also { buffer.get(it) }
                }
            }
        }
    }

    private fun decodeFrame(encoded: FloatArray, offset: Int, width: Int): Hit? {
        // Every path so far, extended by every possible next piece; keep the few most likely.
        class Step(val from: Hyp, val piece: Int, val logProb: Double, val pieceLogProb: Double)
        val steps = ArrayList<Step>()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(encoded, offset, width), longArrayOf(1, width.toLong())).use { e ->
            for (hyp in hyps) {
                val d = decoderOut(hyp.ys)
                val logits = OnnxTensor.createTensor(env, FloatBuffer.wrap(d), longArrayOf(1, d.size.toLong())).use { dt ->
                    join.run(mapOf(joinInputs[0] to e, joinInputs[1] to dt)).use { r ->
                        val buffer = (r.get(0) as OnnxTensor).floatBuffer
                        FloatArray(buffer.remaining()).also { buffer.get(it) }
                    }
                }
                var highest = Float.NEGATIVE_INFINITY
                for (v in logits) if (v > highest) highest = v
                var sum = 0.0
                for (v in logits) sum += exp((v - highest).toDouble())
                val norm = highest + ln(sum)
                // Only the best few of this path can make the overall best few.
                val best = logits.indices.sortedByDescending { logits[it] }.take(PATHS)
                for (piece in best) steps += Step(hyp, piece, hyp.logProb + logits[piece] - norm, logits[piece] - norm)
            }
        }
        val merged = LinkedHashMap<String, Hyp>()
        for (step in steps.sortedByDescending { it.logProb }.take(PATHS)) {
            val from = step.from
            val next = if (step.piece == BLANK || step.piece == unknown) {
                Hyp(from.ys, step.logProb, from.probs, from.times, from.node, from.trailingBlanks + 1)
            } else {
                val (bonus, node) = graph.step(from.node, step.piece)
                if (node.isRoot) {
                    // Not part of any phrase: forget it, so only phrase pieces are ever remembered.
                    Hyp(LongArray(contextSize), step.logProb + bonus, FloatArray(0), IntArray(0), node, 0)
                } else {
                    Hyp(from.ys + step.piece.toLong(), step.logProb + bonus, from.probs + exp(step.pieceLogProb).toFloat(), from.times + frame, node, 0)
                }
            }
            val key = next.ys.joinToString(",")
            val same = merged[key]
            if (same == null) merged[key] = next else same.logProb = logAdd(same.logProb, next.logProb)
        }
        hyps = merged.values.toList()

        val best = hyps.maxByOrNull { it.logProb } ?: return null
        val end = graph.matched(best.node) ?: return null
        if (best.trailingBlanks <= TRAILING_BLANKS || best.probs.size < end.level) return null
        var sure = 0f
        for (i in 0 until end.level) sure += best.probs[best.probs.size - 1 - i]
        sure /= end.level
        if (sure < threshold) return null
        val first = best.times[best.times.size - end.level]
        val last = best.times.last()
        hyps = listOf(blank())
        return Hit(end.phrase!!, first.toLong() * SAMPLES_PER_FRAME_OUT, (last + 1).toLong() * SAMPLES_PER_FRAME_OUT, sure)
    }

    private fun logAdd(a: Double, b: Double): Double {
        val hi = maxOf(a, b)
        val lo = minOf(a, b)
        return hi + ln(1.0 + exp(lo - hi))
    }

    override fun close() {
        held?.close() ?: states.values.forEach { it.close() }
        enc.close()
        dec.close()
        join.close()
        options.close()
    }

    private companion object {
        const val BLANK = 0
        const val PATHS = 4
        const val TRAILING_BLANKS = 1
        const val SAMPLES_PER_FRAME_OUT = 640 // the model answers once per 40 ms
    }
}
