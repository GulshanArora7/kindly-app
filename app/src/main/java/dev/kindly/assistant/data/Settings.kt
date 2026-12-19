package dev.kindly.assistant.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.core.Catalog
import dev.kindly.assistant.web.SearchChoice
import dev.kindly.assistant.core.Reach
import dev.kindly.assistant.core.EntryKind
import dev.kindly.assistant.core.Profile
import dev.kindly.assistant.core.ProfileEntry
import dev.kindly.assistant.core.ReplyLanguage
import dev.kindly.assistant.core.Routine
import dev.kindly.assistant.core.Shopping
import dev.kindly.assistant.core.SetupCode
import dev.kindly.assistant.core.Patience
import dev.kindly.assistant.core.Trigger
import dev.kindly.assistant.core.Triggers
import dev.kindly.assistant.core.Tone
import dev.kindly.assistant.core.VoiceStrictness
import dev.kindly.assistant.core.Voiceprint
import dev.kindly.assistant.device.Look
import dev.kindly.assistant.device.SttConfig
import dev.kindly.assistant.device.VoiceLock
import dev.kindly.assistant.device.SttEngine
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A model provider the user can pick. Only Claude has a default model; the others need a name typed in. */
enum class Provider(val label: String, val baseUrl: String, val defaultModel: String, val modelHint: String) {
    ANTHROPIC("Claude (Anthropic)", "", "claude-opus-5-5", "claude-opus-5-5"),
    OPENAI("OpenAI", "https://api.openai.com/v1", "", "Model name from your OpenAI account"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "", "vendor/model, as listed on OpenRouter"),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "", "Model name from Google AI Studio"),
    CUSTOM("Custom (OpenAI-compatible)", "", "", "Model name on your server"),
}

private const val MAX_ENTRIES = 60
private const val MAX_NOTE_LENGTH = 140

class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var provider: Provider
        get() = runCatching { Provider.valueOf(prefs.getString("provider", null) ?: "") }
            .getOrDefault(Provider.ANTHROPIC)
        set(value) = prefs.edit().putString("provider", value.name).apply()

    fun model(p: Provider): String = prefs.getString("model_${p.name}", null) ?: p.defaultModel

    fun setModel(p: Provider, model: String) =
        prefs.edit().putString("model_${p.name}", model.trim()).apply()

    /** A quicker model for plain questions. Only Claude has one filled in; empty means one model for everything. */
    fun fastModel(p: Provider): String = prefs.getString("fast_model_${p.name}", null) ?: if (p == Provider.ANTHROPIC) "claude-haiku-5-5" else ""

    fun setFastModel(p: Provider, model: String) =
        prefs.edit().putString("fast_model_${p.name}", model.trim()).apply()

    var useFastModel: Boolean
        get() = prefs.getBoolean("use_fast_model", true)
        set(value) = prefs.edit().putBoolean("use_fast_model", value).apply()

    /** The fast model to start plain questions on, or null when there is none to use. */
    fun fastModelInUse(): String? = fastModel(provider).takeIf { useFastModel && it.isNotBlank() && it != model(provider) }

    /** Time, sums, timers, torch and the like are answered on the phone, with no model. */
    var instantCommands: Boolean
        get() = prefs.getBoolean("instant_commands", true)
        set(value) = prefs.edit().putBoolean("instant_commands", value).apply()

    /** Weather for a named place is asked of the weather service directly. Off until the owner turns it on, because the place name goes out. */
    var weatherDirect: Boolean
        get() = prefs.getBoolean("weather_direct", false)
        set(value) = prefs.edit().putBoolean("weather_direct", value).apply()

    var customBaseUrl: String
        get() = prefs.getString("custom_base_url", "") ?: ""
        set(value) = prefs.edit().putString("custom_base_url", value.trim().trimEnd('/')).apply()

    /** On by default: the assistant says what it would do and touches nothing, until you turn this off. */
    var dryRun: Boolean
        get() = prefs.getBoolean("dry_run", true)
        set(value) = prefs.edit().putBoolean("dry_run", value).apply()

    /** Ask for the screen lock before any change that gives the assistant more room. */
    /** Also hide phone numbers and email addresses from the model. */
    var strictPrivacy: Boolean
        get() = prefs.getBoolean("strict_privacy", false)
        set(value) = prefs.edit().putBoolean("strict_privacy", value).apply()

    var protectSettings: Boolean
        get() = prefs.getBoolean("protect_settings", true)
        set(value) = prefs.edit().putBoolean("protect_settings", value).apply()

    /** Keep the steps of a task that worked and replay them next time, with every step still checked. On unless switched off. */
    var savedRoutes: Boolean
        get() = prefs.getBoolean("saved_routes", true)
        set(value) = prefs.edit().putBoolean("saved_routes", value).apply()

    /** The most model requests allowed in one day, so a task that goes wrong cannot run up a bill. */
    var dailyLimit: Int
        get() = prefs.getInt("daily_limit", 300)
        set(value) = prefs.edit().putInt("daily_limit", value).apply()

    val usedToday: Int
        get() = if (prefs.getString("usage_day", null) == today()) prefs.getInt("usage_count", 0) else 0

    /** Counts one model request against today's limit. False when the limit is already reached. */
    @Synchronized
    fun takeModelCall(): Boolean {
        val used = usedToday
        if (used >= dailyLimit) return false
        prefs.edit().putString("usage_day", today()).putInt("usage_count", used + 1).apply()
        return true
    }

    private fun today(): String = java.time.LocalDate.now().toString()

    var introSeen: Boolean
        get() = prefs.getBoolean("intro_seen", false)
        set(value) = prefs.edit().putBoolean("intro_seen", value).apply()

    /** Let a spoken "yes" or "no" answer the Allow / Cancel prompt. */
    var voiceConfirm: Boolean
        get() = prefs.getBoolean("voice_confirm", true)
        set(value) = prefs.edit().putBoolean("voice_confirm", value).apply()

    /** Show the small round button over other apps. */
    var floatingButton: Boolean
        // Off unless chosen: Kindly appears when called and stays out of the way otherwise.
        get() = prefs.getBoolean("always_on_button", false)
        set(value) = prefs.edit().putBoolean("always_on_button", value).apply()

    /** After each task, listen for the next request without being asked. */
    var conversation: Boolean
        get() = prefs.getBoolean("conversation", true)
        set(value) = prefs.edit().putBoolean("conversation", value).apply()

    /** Let the assistant place ordinary phone calls, after asking each time. Off until switched on. */
    var allowCalls: Boolean
        get() = prefs.getBoolean("allow_calls", false)
        set(value) = prefs.edit().putBoolean("allow_calls", value).apply()

    // ---- Routines and hands-free ----

    fun routines(): List<Routine> {
        val raw = prefs.getString("routines", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val days = o.optJSONArray("days") ?: JSONArray()
                Routine(
                    id = o.getLong("id"), text = o.getString("text"), hour = o.getInt("hour"), minute = o.getInt("minute"),
                    days = (0 until days.length()).map { days.getInt(it) }.toSet(),
                    enabled = o.optBoolean("enabled", true), askFirst = o.optBoolean("askFirst", true),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveRoutines(list: List<Routine>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject().put("id", r.id).put("text", r.text).put("hour", r.hour).put("minute", r.minute)
                    .put("days", JSONArray(r.days.sorted())).put("enabled", r.enabled).put("askFirst", r.askFirst)
            )
        }
        prefs.edit().putString("routines", arr.toString()).apply()
    }

    /** Notification triggers. The sender names stay on the phone, in these preferences only. */
    fun triggers(): List<Trigger> = Triggers.fromJson(prefs.getString("triggers", null))

    fun saveTriggers(list: List<Trigger>) = prefs.edit().putString("triggers", Triggers.toJson(list)).apply()

    /** Listen for "Kindly, ..." while the phone is unlocked. Off until switched on. */
    var wakeWord: Boolean
        get() = prefs.getBoolean("wake_word", false)
        set(value) = prefs.edit().putBoolean("wake_word", value).apply()

    /**
     * Say "Kindly" or "stop" to cut Kindly off while it is talking. Off until chosen; turning on
     * hands-free offers it on, but it is its own switch because it keeps the microphone open
     * while Kindly speaks.
     */
    var interruptByVoice: Boolean
        get() = prefs.getBoolean("interrupt_by_voice", false)
        set(value) = prefs.edit().putBoolean("interrupt_by_voice", value).apply()

    /**
     * Answer to the name on a locked phone, for the few things that touch no app: taking a
     * reminder or a note, and looking something up. Off until the owner switches it on.
     */
    var wakeWhileLocked: Boolean
        get() = prefs.getBoolean("wake_while_locked", false)
        set(value) = prefs.edit().putBoolean("wake_while_locked", value).apply()

    /** True once the owner (or turning on hands-free) has made a choice, so a default is not applied over it. */
    val interruptChosen: Boolean get() = prefs.contains("interrupt_by_voice")

    // ---- Only respond to my voice ----

    var voiceLock: Boolean
        get() = prefs.getBoolean("voice_lock", false)
        set(value) = prefs.edit().putBoolean("voice_lock", value).apply()

    var voiceStrictness: VoiceStrictness
        get() = runCatching { VoiceStrictness.valueOf(prefs.getString("voice_strictness", null) ?: "") }.getOrDefault(VoiceStrictness.BALANCED)
        set(value) = prefs.edit().putString("voice_strictness", value.name).apply()

    /** How long Kindly waits while the owner speaks a request. Normal until chosen; an unknown stored value reads as Normal. */
    var patience: Patience
        get() = Patience.from(prefs.getString("patience", null))
        set(value) = prefs.edit().putString("patience", value.name).apply()

    /** The owner's voiceprint, stored encrypted. Null until a voice has been set up. */
    var voiceprint: FloatArray?
        get() = prefs.getString("voiceprint", null)?.let { runCatching { Crypto.decrypt(it) }.getOrNull() }?.let { Voiceprint.decode(it) }
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("voiceprint") else editor.putString("voiceprint", Crypto.encrypt(Voiceprint.encode(value)))
            editor.apply()
        }

    /**
     * What the microphone path needs to check a voice, or null when the owner has the check off.
     * If the check is on but the voiceprint cannot be read, a lock that nobody passes is returned:
     * a broken check must refuse, never wave everyone through.
     */
    fun voiceLockConfig(): VoiceLock? {
        if (!voiceLock) return null
        return VoiceLock(voiceprint ?: FloatArray(0), voiceStrictness.threshold)
    }

    // ---- Speech recognition ----

    /**
     * Whisper used to run on the phone as well. It misheard too much and was taken out. A phone
     * that had it chosen moves to the phone's own speech service. Before Android 13 the voice check
     * cannot work with that, so there the check is switched off and the owner is told once.
     */
    var voiceCheckDropped: Boolean
        get() = prefs.getBoolean("voice_check_dropped", false)
        set(value) = prefs.edit().putBoolean("voice_check_dropped", value).apply()

    init {
        if (prefs.getString("stt_engine", null) == "LOCAL") {
            // From Android 13 the voice check works with the phone's recogniser, so it stays on there.
            val keepsCheck = android.os.Build.VERSION.SDK_INT >= 33
            val hadCheck = prefs.getBoolean("voice_lock", false)
            prefs.edit().putString("stt_engine", SttEngine.PHONE.name)
                .putBoolean("voice_lock", hadCheck && keepsCheck).putBoolean("voice_check_dropped", hadCheck && !keepsCheck).apply()
        }
    }

    var sttEngine: SttEngine
        get() = runCatching { SttEngine.valueOf(prefs.getString("stt_engine", null) ?: "") }.getOrDefault(SttEngine.PHONE)
        set(value) = prefs.edit().putString("stt_engine", value.name).apply()

    var sttBaseUrl: String
        get() = prefs.getString("stt_base_url", null) ?: "https://api.openai.com/v1"
        set(value) = prefs.edit().putString("stt_base_url", value.trim().trimEnd('/')).apply()

    var sttModel: String
        get() = prefs.getString("stt_model", null) ?: "whisper-1"
        set(value) = prefs.edit().putString("stt_model", value.trim()).apply()

    var sttLanguage: String
        get() = prefs.getString("stt_language", "") ?: ""
        set(value) = prefs.edit().putString("stt_language", value.trim()).apply()

    /** Stored encrypted, like the model keys. */
    var sttKey: String
        get() = prefs.getString("stt_key", null)?.let { runCatching { Crypto.decrypt(it) }.getOrDefault("") } ?: ""
        set(value) {
            val editor = prefs.edit()
            if (value.isBlank()) editor.remove("stt_key") else editor.putString("stt_key", Crypto.encrypt(value.trim()))
            editor.apply()
        }

    fun sttConfig() = SttConfig(sttEngine, sttBaseUrl, sttModel, sttKey, sttLanguage)


    var speakReplies: Boolean
        get() = prefs.getBoolean("speak_replies", true)
        set(value) = prefs.edit().putBoolean("speak_replies", value).apply()

    /** API keys are encrypted with a key held in the Android Keystore; they never leave it in plain form on disk. */
    fun apiKey(p: Provider): String {
        val stored = prefs.getString("key_${p.name}", null) ?: return ""
        return runCatching { Crypto.decrypt(stored) }.getOrDefault("")
    }

    fun setApiKey(p: Provider, key: String) {
        val trimmed = key.trim()
        val editor = prefs.edit()
        if (trimmed.isEmpty()) editor.remove("key_${p.name}") else editor.putString("key_${p.name}", Crypto.encrypt(trimmed))
        editor.apply()
    }

    /**
     * Who the owner is to Kindly. Stored encrypted. Only the parts a request needs are ever sent
     * to a model; that choice is made in [dev.kindly.assistant.core.Disclosure].
     */
    var profile: Profile
        get() {
            val stored = prefs.getString("profile", null)?.let { runCatching { Crypto.decrypt(it) }.getOrNull() }
            val saved = stored?.let { runCatching { decodeProfile(JSONObject(it)) }.getOrNull() } ?: Profile()
            // Notes kept by earlier versions become ordinary entries.
            val old = prefs.getString("notes", null)?.let { raw ->
                runCatching { JSONArray(raw).let { arr -> (0 until arr.length()).map { arr.getString(it) } } }.getOrNull()
            }.orEmpty()
            return if (old.isEmpty()) saved else saved.copy(entries = saved.entries + old.map { ProfileEntry("note", it) })
        }
        set(value) {
            val json = JSONObject()
                .put("name", value.name.trim())
                .put("callMe", value.callMe.trim())
                .put("tone", value.tone.name)
                .put("language", value.language.name)
                .put("useName", value.useName)
                .put("entries", JSONArray().also { arr ->
                    value.entries.take(MAX_ENTRIES).forEach { e ->
                        arr.put(JSONObject().put("label", e.label).put("value", e.value).put("kind", e.kind.name).put("private", e.private))
                    }
                })
            prefs.edit().putString("profile", Crypto.encrypt(json.toString())).remove("notes").apply()
        }

    private fun decodeProfile(o: JSONObject): Profile {
        val arr = o.optJSONArray("entries") ?: JSONArray()
        return Profile(
            name = o.optString("name"),
            callMe = o.optString("callMe"),
            tone = runCatching { Tone.valueOf(o.optString("tone")) }.getOrDefault(Tone.FRIENDLY),
            language = runCatching { ReplyLanguage.valueOf(o.optString("language")) }.getOrDefault(ReplyLanguage.MATCH),
            useName = o.optBoolean("useName", true),
            entries = (0 until arr.length()).map { i ->
                val e = arr.getJSONObject(i)
                ProfileEntry(
                    e.optString("label"), e.optString("value"),
                    runCatching { EntryKind.valueOf(e.optString("kind")) }.getOrDefault(EntryKind.THING),
                    e.optBoolean("private", false),
                )
            },
        )
    }

    @Synchronized
    fun addProfileEntry(entry: ProfileEntry) {
        val clean = entry.copy(label = entry.label.trim().take(40), value = entry.value.trim().take(MAX_NOTE_LENGTH))
        if (clean.value.isEmpty()) return
        val current = profile
        // A new value for the same label replaces the old one, except for free-form notes.
        val kept = current.entries.filterNot {
            it.label.equals(clean.label, ignoreCase = true) && (clean.label != "note" || it.value.equals(clean.value, ignoreCase = true))
        }
        profile = current.copy(entries = kept + clean)
    }

    /** How large the app is drawn: the name of a size. The phone's own size unless the owner chose otherwise. */
    var displaySize: String
        get() = prefs.getString("display_size", null) ?: "REGULAR"
        set(value) = prefs.edit().putString("display_size", value).apply()

    /** The colour theme the owner chose. */
    var look: Look
        get() = Look.named(prefs.getString("look", null))
        set(value) = prefs.edit().putString("look", value.name).apply()

    fun policies(): List<AppPolicy> {
        val raw = prefs.getString("policies", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                AppPolicy(
                    pkg = o.getString("pkg"),
                    label = o.optString("label", o.getString("pkg")),
                    canRead = o.optBoolean("read", true),
                    canTap = o.optBoolean("tap", true),
                    canType = o.optBoolean("type", false),
                    blockSensitive = o.optBoolean("block", false),
                    confirmEveryStep = o.optBoolean("every", false),
                    canSee = o.optBoolean("see", false),
                    connection = o.optString("connection", ""),
                    // Apps added before this choice existed take the usual answer for that app.
                    shopping = if (o.has("shopping")) o.optBoolean("shopping", false) else Shopping.isKnown(o.getString("pkg")),
                )
            }
        }.getOrDefault(emptyList())
    }

    // ---- Phone tools: things Kindly can do that belong to no single app. All off until switched on. ----

    fun toolReach(id: String): Reach =
        Reach.entries.firstOrNull { it.name == prefs.getString("tool_$id", null) } ?: Reach.OFF

    fun setToolReach(id: String, reach: Reach) = prefs.edit().putString("tool_$id", reach.name).apply()

    fun toolReaches(): Map<String, Reach> = Catalog.TOOLS.associate { it.id to toolReach(it.id) }.filterValues { it != Reach.OFF }

    // Web answers: which search service to use, and the key for the one that needs it (stored encrypted, like the model keys).
    var searchUsesBrave: Boolean
        get() = prefs.getBoolean("search_brave", false)
        set(value) = prefs.edit().putBoolean("search_brave", value).apply()

    var searchKey: String
        get() = prefs.getString("search_key", null)?.let { runCatching { Crypto.decrypt(it) }.getOrDefault("") } ?: ""
        set(value) {
            val editor = prefs.edit()
            if (value.isBlank()) editor.remove("search_key") else editor.putString("search_key", Crypto.encrypt(value.trim()))
            editor.apply()
        }

    fun searchChoice() = SearchChoice(searchUsesBrave, searchKey)

    // ---- Setup code: this phone's model, key and choices, to hand to someone the owner trusts ----

    /** With [includeKeys] off, the model, speech and search keys stay behind and the other person enters their own. */
    fun exportSetup(includeKeys: Boolean = true): SetupCode.Setup {
        val p = provider
        val values = linkedMapOf(
            "provider" to p.name, "model" to model(p), "fast_model" to fastModel(p), "use_fast" to useFastModel.toString(),
            "key" to apiKey(p), "base_url" to customBaseUrl, "daily_limit" to dailyLimit.toString(),
            "instant" to instantCommands.toString(), "weather" to weatherDirect.toString(),
            "stt_engine" to sttEngine.name, "stt_url" to sttBaseUrl, "stt_model" to sttModel, "stt_key" to sttKey, "stt_language" to sttLanguage,
            "search_brave" to searchUsesBrave.toString(), "search_key" to searchKey,
        )
        if (!includeKeys) listOf("key", "stt_key", "search_key").forEach(values::remove)
        // The rest of how Kindly behaves. Left out on purpose: the allowed apps and the profile (each person adds their
        // own), the voice check (it is this owner's voice), triggers (they hold the names of this owner's contacts),
        // and the screen-lock protection of settings (each owner keeps their own).
        values += mapOf(
            "wake_word" to wakeWord.toString(), "wake_locked" to wakeWhileLocked.toString(), "interrupt" to interruptByVoice.toString(),
            "floating" to floatingButton.toString(), "conversation" to conversation.toString(), "speak" to speakReplies.toString(),
            "voice_confirm" to voiceConfirm.toString(), "patience" to patience.name, "allow_calls" to allowCalls.toString(),
            "dry_run" to dryRun.toString(), "strict_privacy" to strictPrivacy.toString(), "saved_routes" to savedRoutes.toString(),
            "look" to look.name, "display_size" to displaySize,
        )
        prefs.getString("routines", null)?.let { values["routines"] = it }
        Catalog.TOOLS.forEach { values["tool_${it.id}"] = toolReach(it.id).name }
        return SetupCode.Setup(values)
    }

    /** Applies a setup that was read from a code. Anything it does not recognise is left as it is. Returns how many apps were added. */
    fun importSetup(setup: SetupCode.Setup, installed: (String) -> Boolean): Int {
        val v = setup.values
        val p = Provider.entries.firstOrNull { it.name == v["provider"] }
        if (p != null) {
            provider = p
            v["model"]?.let { setModel(p, it) }
            v["fast_model"]?.let { setFastModel(p, it) }
            v["key"]?.let { setApiKey(p, it) }
        }
        v["use_fast"]?.toBooleanStrictOrNull()?.let { useFastModel = it }
        v["base_url"]?.let { customBaseUrl = it }
        // A code can lower the daily limit or keep it, never push it past the most the app offers.
        v["daily_limit"]?.toIntOrNull()?.takeIf { it in 1..1000 }?.let { dailyLimit = it }
        v["instant"]?.toBooleanStrictOrNull()?.let { instantCommands = it }
        v["weather"]?.toBooleanStrictOrNull()?.let { weatherDirect = it }
        SttEngine.entries.firstOrNull { it.name == v["stt_engine"] }?.let { sttEngine = it }
        v["stt_url"]?.let { sttBaseUrl = it }
        v["stt_model"]?.let { sttModel = it }
        v["stt_key"]?.let { sttKey = it }
        v["stt_language"]?.let { sttLanguage = it }
        v["search_brave"]?.toBooleanStrictOrNull()?.let { searchUsesBrave = it }
        v["search_key"]?.let { searchKey = it }
        fun flag(name: String, set: (Boolean) -> Unit) = v[name]?.toBooleanStrictOrNull()?.let(set)
        flag("wake_word") { wakeWord = it }
        flag("wake_locked") { wakeWhileLocked = it }
        flag("interrupt") { interruptByVoice = it }
        flag("floating") { floatingButton = it }
        flag("conversation") { conversation = it }
        flag("speak") { speakReplies = it }
        flag("voice_confirm") { voiceConfirm = it }
        flag("allow_calls") { allowCalls = it }
        flag("dry_run") { dryRun = it }
        flag("strict_privacy") { strictPrivacy = it }
        flag("saved_routes") { savedRoutes = it }
        Patience.entries.firstOrNull { it.name == v["patience"] }?.let { patience = it }
        Look.entries.firstOrNull { it.name == v["look"] }?.let { look = it }
        v["display_size"]?.takeIf { it.isNotBlank() }?.let { displaySize = it }
        Catalog.TOOLS.forEach { tool -> Reach.entries.firstOrNull { it.name == v["tool_${tool.id}"] }?.let { setToolReach(tool.id, it) } }
        // Routines are added to the ones already here, never over them, and each asks before it starts on this phone.
        v["routines"]?.let { raw ->
            runCatching {
                val arr = JSONArray(raw)
                val mine = routines()
                var nextId = System.currentTimeMillis()
                val fresh = (0 until arr.length()).map { arr.getJSONObject(it) }.mapNotNull { o ->
                    val days = o.optJSONArray("days") ?: JSONArray()
                    val routine = Routine(
                        id = nextId++, text = o.getString("text").take(300), hour = o.getInt("hour").coerceIn(0, 23), minute = o.getInt("minute").coerceIn(0, 59),
                        days = (0 until days.length()).map { days.getInt(it) }.toSet(), enabled = o.optBoolean("enabled", true), askFirst = true,
                    )
                    routine.takeIf { r -> mine.none { it.text == r.text && it.hour == r.hour && it.minute == r.minute } }
                }
                if (fresh.isNotEmpty()) saveRoutines(mine + fresh)
            }
        }
        val existing = policies()
        val added = SetupCode.appsToAdd(setup.apps, existing, installed)
        if (added.isNotEmpty()) savePolicies(existing + added)
        return added.size
    }

    fun savePolicies(list: List<AppPolicy>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("pkg", p.pkg)
                    .put("label", p.label)
                    .put("read", p.canRead)
                    .put("tap", p.canTap)
                    .put("type", p.canType)
                    .put("block", p.blockSensitive)
                    .put("every", p.confirmEveryStep)
                    .put("see", p.canSee)
                    .put("connection", p.connection)
                    .put("shopping", p.shopping)
            )
        }
        prefs.edit().putString("policies", arr.toString()).apply()
    }
}

/** Also used by the stores that keep the owner's own words (reminders and notes), so they are encrypted the same way. */
internal object Crypto {
    private const val ALIAS = "kindly_api_keys"
    private const val IV_BYTES = 12

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    fun decrypt(data: String): String {
        val raw = Base64.decode(data, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, IV_BYTES))
        return String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
    }
}
