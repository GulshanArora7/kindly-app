package dev.kindly.assistant.core.routes

import dev.kindly.assistant.core.Names
import dev.kindly.assistant.core.Screen
import org.json.JSONArray
import org.json.JSONObject

/*
 * Saved routes. A route is what worked last time, with the owner's own words taken out and
 * replaced by blanks. It holds names the app gives its controls ("send_button"), never anything
 * that was on the screen: no labels, no message text, no contact names.
 */

/** One piece of the request a route was learned from: a word that must be there, or a blank filled by the owner's words. */
sealed interface Part {
    data class Word(val key: String) : Part
    data class Blank(val n: Int) : Part
}

/** What a step uses as a value: text fixed in the route (never the owner's content) or blank number [slot] of the request. */
data class Arg(val fixed: String? = null, val slot: Int? = null)

/** How to find a control again: the app's own name for it and its kind; or, in a list, the row whose label is exactly blank [slot]. */
data class Control(val id: String, val role: String, val slot: Int? = null)

enum class Kind { TAP, LONG_PRESS, TYPE, ENTER, SCROLL, OPEN_APP, BACK, HOME, WAIT, USE, DONE }

data class RouteStep(
    val kind: Kind,
    /** The app whose screen the step was taken on. Empty for steps that look at no screen. */
    val pkg: String = "",
    /** What the screen looked like. Empty means nothing is checked (only for opening an app or using a shortcut). */
    val fingerprint: Set<Long> = emptySet(),
    val control: Control? = null,
    val args: Map<String, Arg> = emptyMap(),
    /** The step needs words the owner never said, so the model takes this turn. */
    val ask: Boolean = false,
    val risky: Boolean = false,
    val connection: String = "",
    val action: String = "",
)

data class Route(
    val app: String,
    val skeleton: List<Part>,
    val steps: List<RouteStep>,
    /** The version of every app the route touches when it was learned. */
    val versions: Map<String, Long>,
    val learnedAt: Long,
    /**
     * False while the route is on trial: seen once, not yet replayed. True once a second run went the same
     * way. Routes saved before this existed have no state and are read as on trial, the safe reading.
     */
    val trusted: Boolean = false,
) {
    val skeletonText: String get() = Skeleton.text(skeleton)

    /** The skeleton in plain words, for showing to the owner. Never used for matching or as a key. */
    val readable: String get() = Skeleton.plain(skeleton)
    val key: String get() = "$app|$skeletonText"
}

/** A word of the owner's request with where it sits in the original text. */
internal class Word(val key: String, val start: Int, val end: Int)

internal object Words {
    private val CHUNK = Regex("\\S+")
    const val MAX_BLANK_WORDS = 12

    /** The words of [text], lower-cased and stripped the way names are compared. Punctuation on its own is skipped. */
    fun split(text: String): List<Word> = CHUNK.findAll(text).mapNotNull {
        val key = Names.plain(it.value)
        if (key.isEmpty()) null else Word(key, it.range.first, it.range.last + 1)
    }.toList()

    /** The first run of words that reads as [wanted] (already plain), or null. Very short things never count. */
    fun find(words: List<Word>, wanted: String): IntRange? {
        if (wanted.length < 2) return null
        for (a in words.indices) {
            val joined = StringBuilder()
            for (b in a until minOf(words.size, a + MAX_BLANK_WORDS)) {
                if (b > a) joined.append(' ')
                joined.append(words[b].key)
                if (joined.length > wanted.length) break
                if (joined.length == wanted.length && joined.toString() == wanted) return a..b
            }
        }
        return null
    }

    /** The owner's own text over a run of words, without the punctuation at either end. */
    fun span(text: String, words: List<Word>, range: IntRange): String =
        text.substring(words[range.first].start, words[range.last].end).trim { !it.isLetterOrDigit() }
}

object Skeleton {
    fun text(parts: List<Part>): String = parts.joinToString(" ") {
        when (it) {
            is Part.Word -> it.key
            is Part.Blank -> "⟨${it.n}⟩"
        }
    }

    /** Words after which a blank is most likely a person, as in "message ⟨1⟩" or "reply to ⟨1⟩". */
    private val PERSON_CUES = setOf("message", "call", "text", "tell", "to", "reply", "email", "ask")

    /**
     * The skeleton as a sentence for the owner: a blank after a word that points at a person reads
     * "someone", any other blank reads "something", so "message ⟨1⟩ on chat that ⟨2⟩" shows as
     * "message someone on chat that something". For display only: the stored skeleton and the
     * matching do not change.
     */
    fun plain(parts: List<Part>): String = parts.mapIndexed { i, part ->
        when (part) {
            is Part.Word -> part.key
            is Part.Blank -> if ((parts.getOrNull(i - 1) as? Part.Word)?.key in PERSON_CUES) "someone" else "something"
        }
    }.joinToString(" ")

    /**
     * The owner's words for each blank, if [request] fits the skeleton in exactly one way; otherwise null.
     * Blanks stand for any run of the owner's words. Everything else must be the same words. In doubt, no match.
     */
    fun match(parts: List<Part>, request: String): List<String>? {
        val words = Words.split(request)
        val found = ArrayList<List<IntRange>>()
        fun go(p: Int, w: Int, taken: List<IntRange>) {
            if (found.size > 1) return
            if (p == parts.size) {
                if (w == words.size) found.add(taken)
                return
            }
            when (val part = parts[p]) {
                is Part.Word -> if (w < words.size && words[w].key == part.key) go(p + 1, w + 1, taken)
                is Part.Blank -> for (len in 1..Words.MAX_BLANK_WORDS) {
                    if (w + len > words.size) break
                    go(p + 1, w + len, taken + listOf(w until w + len))
                }
            }
        }
        go(0, 0, emptyList())
        if (found.size != 1) return null
        val values = found.single().map { Words.span(request, words, it) }
        return if (values.any { it.isBlank() }) null else values
    }
}

/** A cheap description of what is on screen that holds no text: only the kinds and internal names of the controls. */
object Fingerprint {
    /** A screen with fewer named controls than this says too little to be recognised again. */
    const val MIN_NAMED = 3
    const val SAME = 0.8

    /** Empty when the app names too few of its controls to be recognised again. */
    fun of(screen: Screen): Set<Long> {
        val named = screen.elements.filter { it.id.isNotBlank() && (it.clickable || it.longClickable || it.editable || it.scrollable || it.checkable) }
        val hashes = named.map {
            // Whether a box is focused or a switch is on changes from one visit to the next, so it is left out.
            val flags = "${flag(it.clickable)}${flag(it.longClickable)}${flag(it.editable)}${flag(it.scrollable)}${flag(it.checkable)}${flag(it.password)}"
            fnv("${screen.pkg}|${it.role}|${it.id}|$flags")
        }.toSet()
        return if (hashes.size < MIN_NAMED) emptySet() else hashes
    }

    /** How much of the larger of the two sets they share. A list of any length gives the same set. */
    fun similarity(expected: Set<Long>, live: Set<Long>): Double {
        if (expected.isEmpty() || live.isEmpty()) return 0.0
        return expected.intersect(live).size.toDouble() / maxOf(expected.size, live.size)
    }

    fun matches(expected: Set<Long>, screen: Screen?, pkg: String): Boolean =
        screen != null && screen.pkg == pkg && similarity(expected, of(screen)) >= SAME

    private fun flag(on: Boolean) = if (on) '1' else '0'

    // FNV-1a, so the same control gives the same number on every run and on every phone.
    private fun fnv(text: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (c in text) {
            h = h xor c.code.toLong()
            h *= 0x100000001b3L
        }
        return h
    }
}

/** Turns routes into text for the phone's storage and back. Anything unreadable is dropped, never guessed at. */
object RouteCodec {
    fun encode(routes: List<Route>): String {
        val all = JSONArray()
        routes.forEach { r ->
            all.put(
                JSONObject()
                    .put("app", r.app)
                    .put("at", r.learnedAt)
                    .put("trusted", r.trusted)
                    .put("skeleton", JSONArray(r.skeleton.map { if (it is Part.Word) "w:${it.key}" else "b:${(it as Part.Blank).n}" }))
                    .put("versions", JSONObject().also { v -> r.versions.forEach { (pkg, n) -> v.put(pkg, n) } })
                    .put("steps", JSONArray(r.steps.map(::step))),
            )
        }
        return all.toString()
    }

    private fun step(s: RouteStep): JSONObject = JSONObject()
        .put("kind", s.kind.name)
        .put("pkg", s.pkg)
        .put("fp", JSONArray(s.fingerprint.map { it.toString() }))
        .put("ask", s.ask)
        .put("risky", s.risky)
        .put("connection", s.connection)
        .put("action", s.action)
        .apply {
            s.control?.let { put("control", JSONObject().put("id", it.id).put("role", it.role).put("slot", it.slot ?: JSONObject.NULL)) }
            put("args", JSONObject().also { o -> s.args.forEach { (k, a) -> o.put(k, JSONObject().put("fixed", a.fixed ?: JSONObject.NULL).put("slot", a.slot ?: JSONObject.NULL)) } })
        }

    fun decode(text: String?): List<Route> = runCatching {
        if (text.isNullOrBlank()) return emptyList()
        val all = JSONArray(text)
        (0 until all.length()).mapNotNull { i -> runCatching { route(all.getJSONObject(i)) }.getOrNull() }
    }.getOrDefault(emptyList())

    private fun route(o: JSONObject): Route {
        val skeleton = o.getJSONArray("skeleton").let { a ->
            (0 until a.length()).map { i ->
                val v = a.getString(i)
                if (v.startsWith("w:")) Part.Word(v.removePrefix("w:")) else Part.Blank(v.removePrefix("b:").toInt())
            }
        }
        val versions = o.getJSONObject("versions").let { v -> v.keys().asSequence().associateWith { v.getLong(it) } }
        val steps = o.getJSONArray("steps").let { a -> (0 until a.length()).map { step(a.getJSONObject(it)) } }
        return Route(o.getString("app"), skeleton, steps, versions, o.getLong("at"), o.optBoolean("trusted", false))
    }

    private fun step(o: JSONObject): RouteStep {
        val fp = o.getJSONArray("fp").let { a -> (0 until a.length()).map { a.getString(it).toLong() }.toSet() }
        val control = o.optJSONObject("control")?.let { Control(it.getString("id"), it.getString("role"), if (it.isNull("slot")) null else it.getInt("slot")) }
        val args = o.getJSONObject("args").let { a ->
            a.keys().asSequence().associateWith { k ->
                val v = a.getJSONObject(k)
                Arg(if (v.isNull("fixed")) null else v.getString("fixed"), if (v.isNull("slot")) null else v.getInt("slot"))
            }
        }
        return RouteStep(
            Kind.valueOf(o.getString("kind")), o.getString("pkg"), fp, control, args, o.getBoolean("ask"), o.getBoolean("risky"),
            o.getString("connection"), o.getString("action"),
        )
    }
}
