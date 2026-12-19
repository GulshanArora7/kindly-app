package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A setup code carries a real key, so what opens it, and what it may add, are pinned down here. */
class SetupCodeTest {
    private val apps = listOf(
        AppPolicy("in.amazon.mShop.android.shopping", "Amazon", canType = true, canSee = true, shopping = true),
        AppPolicy("com.whatsapp", "WhatsApp", blockSensitive = true, connection = "whatsapp"),
    )
    private val setup = SetupCode.Setup(mapOf("provider" to "OPENROUTER", "model" to "vendor/model-x", "key" to "sk-secret-123", "tool_answers" to "ACT"), apps)

    @Test
    fun aCodeComesBackAsItWentIn() {
        val read = SetupCode.read(SetupCode.write(setup))
        assertEquals(SetupCode.Read.Ok(setup), read)
    }

    @Test
    fun aPasswordedCodeComesBackWithThePassword() {
        val code = SetupCode.write(setup, "mango42")
        assertEquals(SetupCode.Read.Ok(setup), SetupCode.read(code, "mango42"))
    }

    @Test
    fun withoutThePasswordNothingIsRead() {
        val code = SetupCode.write(setup, "mango42")
        assertEquals(SetupCode.Read.NeedsPassword, SetupCode.read(code))
        assertEquals(SetupCode.Read.WrongPassword, SetupCode.read(code, "mango43"))
    }

    @Test
    fun aPasswordedCodeDoesNotShowTheKey() {
        val code = SetupCode.write(setup, "mango42")
        val packed = java.util.Base64.getUrlDecoder().decode(code.substringAfterLast('.'))
        assertFalse(String(packed, Charsets.ISO_8859_1).contains("sk-secret-123"))
        // The same setup and password never give the same code twice.
        assertFalse(code == SetupCode.write(setup, "mango42"))
    }

    @Test
    fun aCodeBrokenUpByAMessageStillReads() {
        val code = SetupCode.write(setup, "mango42")
        val wrapped = "  " + code.chunked(40).joinToString("\n ") + " \n"
        assertEquals(SetupCode.Read.Ok(setup), SetupCode.read(wrapped, "mango42"))
    }

    @Test
    fun anythingElseIsNotACode() {
        assertEquals(SetupCode.Read.NotACode, SetupCode.read(""))
        assertEquals(SetupCode.Read.NotACode, SetupCode.read("hello there"))
        assertEquals(SetupCode.Read.NotACode, SetupCode.read("KINDLY1.O.not-base64-json!!"))
        assertEquals(SetupCode.Read.NotACode, SetupCode.read("KINDLY9.O.abcd"))
        assertEquals(SetupCode.Read.NotACode, SetupCode.read("KINDLY1.P.abcd", "x"))
    }

    @Test
    fun aCodeThatWasChangedOnTheWayIsRefused() {
        val code = SetupCode.write(setup, "mango42")
        // A character in the middle: the very last one can carry spare bits that change nothing.
        val at = code.length - 20
        val tampered = code.substring(0, at) + (if (code[at] == 'A') 'B' else 'A') + code.substring(at + 1)
        assertTrue(SetupCode.read(tampered, "mango42") != SetupCode.Read.Ok(setup))
    }

    @Test
    fun aSetupWithoutAKeyOrAppsStillReads() {
        val bare = SetupCode.Setup(mapOf("provider" to "OPENROUTER", "model" to "vendor/model-x", "wake_word" to "true"))
        val read = SetupCode.read(SetupCode.write(bare)) as SetupCode.Read.Ok
        assertEquals(bare, read.setup)
        assertFalse(read.setup.values.containsKey("key"))
        assertTrue(read.setup.apps.isEmpty())
    }

    @Test
    fun onlyAppsInstalledHereAreAdded() {
        val added = SetupCode.appsToAdd(apps, emptyList()) { it == "com.whatsapp" }
        assertEquals(listOf("com.whatsapp"), added.map { it.pkg })
    }

    @Test
    fun anAppTheOwnerAlreadySetUpIsLeftAsItIs() {
        val mine = listOf(AppPolicy("com.whatsapp", "WhatsApp", canTap = false))
        assertEquals(listOf("in.amazon.mShop.android.shopping"), SetupCode.appsToAdd(apps, mine) { true }.map { it.pkg })
    }

    @Test
    fun moneyAndSystemAppsAreNeverAddedByACode() {
        val offered = listOf(
            AppPolicy("com.mybank.app", "Bank"), AppPolicy("com.android.settings", "Settings"), AppPolicy("com.android.systemui", "System"),
            AppPolicy("net.one97.paytm.wallet", "Wallet"), AppPolicy(AppRules.OWN_PACKAGE, "Kindly"), AppPolicy("com.spotify.music", "Spotify"),
        )
        assertEquals(listOf("com.spotify.music"), SetupCode.appsToAdd(offered, emptyList()) { true }.map { it.pkg })
    }
}
