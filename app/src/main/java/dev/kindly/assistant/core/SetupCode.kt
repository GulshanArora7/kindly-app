package dev.kindly.assistant.core

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A setup the owner can hand to someone they trust: which model to use, the key, and which tools
 * and apps are on. It is one block of text to paste. With a password it is encrypted, so the
 * message it travels in is not enough by itself; without one it is only packed, not hidden.
 * The code holds a real key, so it is made and used only after the screen lock.
 */
object SetupCode {
    private const val PREFIX = "KINDLY1"
    private const val ROUNDS = 120_000

    /** Plain settings by name, and the apps to allow. What each name means is the business of whoever stores them. */
    data class Setup(val values: Map<String, String>, val apps: List<AppPolicy> = emptyList())

    sealed interface Read {
        data class Ok(val setup: Setup) : Read
        data object NeedsPassword : Read
        data object WrongPassword : Read
        data object NotACode : Read
    }

    fun write(setup: Setup, password: String = ""): String {
        val json = JSONObject()
            .put("v", JSONObject(setup.values))
            .put("apps", JSONArray(setup.apps.map { p ->
                JSONObject().put("pkg", p.pkg).put("label", p.label).put("read", p.canRead).put("tap", p.canTap).put("type", p.canType)
                    .put("block", p.blockSensitive).put("every", p.confirmEveryStep).put("see", p.canSee)
                    .put("connection", p.connection).put("shopping", p.shopping)
            }))
        val plain = json.toString().toByteArray(Charsets.UTF_8)
        val encoder = Base64.getUrlEncoder().withoutPadding()
        if (password.isEmpty()) return "$PREFIX.O.${encoder.encodeToString(plain)}"
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
        return "$PREFIX.P.${encoder.encodeToString(salt + iv + cipher.doFinal(plain))}"
    }

    fun read(code: String, password: String = ""): Read {
        // Messages wrap long text and add spaces; none of those belong to the code.
        val parts = code.filterNot { it.isWhitespace() }.split('.')
        if (parts.size != 3 || parts[0] != PREFIX) return Read.NotACode
        val bytes = runCatching { Base64.getUrlDecoder().decode(parts[2]) }.getOrNull() ?: return Read.NotACode
        val plain = when (parts[1]) {
            "O" -> bytes
            "P" -> {
                if (password.isEmpty()) return Read.NeedsPassword
                if (bytes.size < 16 + 12 + 16) return Read.NotACode
                runCatching {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key(password, bytes.copyOfRange(0, 16)), GCMParameterSpec(128, bytes.copyOfRange(16, 28)))
                    cipher.doFinal(bytes.copyOfRange(28, bytes.size))
                }.getOrNull() ?: return Read.WrongPassword
            }
            else -> return Read.NotACode
        }
        return runCatching {
            val json = JSONObject(String(plain, Charsets.UTF_8))
            val v = json.getJSONObject("v")
            val values = v.keys().asSequence().associateWith { v.getString(it) }
            val arr = json.optJSONArray("apps") ?: JSONArray()
            val apps = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                AppPolicy(
                    pkg = o.getString("pkg"), label = o.optString("label", o.getString("pkg")), canRead = o.optBoolean("read", true),
                    canTap = o.optBoolean("tap", true), canType = o.optBoolean("type", false), blockSensitive = o.optBoolean("block", false),
                    confirmEveryStep = o.optBoolean("every", false), canSee = o.optBoolean("see", false),
                    connection = o.optString("connection", ""), shopping = o.optBoolean("shopping", false),
                )
            }
            Read.Ok(Setup(values, apps))
        }.getOrDefault(Read.NotACode)
    }

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }

    /**
     * Which of the apps in a setup may be added on this phone: installed here, not already set up
     * by this phone's owner, and never a system-protected or money app, which each owner adds
     * themselves if they want it.
     */
    fun appsToAdd(offered: List<AppPolicy>, existing: List<AppPolicy>, installed: (String) -> Boolean): List<AppPolicy> {
        val have = existing.map { it.pkg }.toSet()
        return offered.filter { it.pkg !in have && AppRules.risk(it.pkg) == AppRisk.NORMAL && installed(it.pkg) }.distinctBy { it.pkg }
    }
}
