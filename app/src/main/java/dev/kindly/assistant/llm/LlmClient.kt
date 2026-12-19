package dev.kindly.assistant.llm

import dev.kindly.assistant.core.HomeNetwork
import dev.kindly.assistant.core.UserFacingException
import dev.kindly.assistant.data.Provider
import dev.kindly.assistant.data.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/** A failure with a message that is safe and useful to show or speak to the user. */
class LlmException(message: String) : UserFacingException(message)

/** One blocking request: system prompt plus one user message in, text out. Call it off the main thread. */
interface LlmClient {
    /** [picture] is an optional JPEG of the screen, for models that can read images. */
    fun complete(system: String, user: String, picture: ByteArray? = null): String
}

object LlmFactory {
    /** [modelOverride] is the owner's fast model, for a request that may start on it; the key and address stay the same. */
    fun create(settings: Settings, modelOverride: String? = null): LlmClient {
        val provider = settings.provider
        val model = modelOverride ?: settings.model(provider)
        val key = settings.apiKey(provider)
        if (model.isBlank()) throw LlmException("Enter a model name in Kindly's settings first.")
        if (key.isBlank() && provider != Provider.CUSTOM) {
            throw LlmException("Add your ${provider.label} key in Kindly's settings first.")
        }
        return when (provider) {
            Provider.ANTHROPIC -> AnthropicLlm(key, model)
            Provider.GEMINI -> GeminiLlm(provider.baseUrl, key, model)
            Provider.OPENAI, Provider.OPENROUTER -> OpenAiCompatibleLlm(provider.baseUrl, key, model, Http::postJson)
            Provider.CUSTOM -> {
                val base = settings.customBaseUrl
                if (base.isBlank()) throw LlmException("Enter your server's address in Kindly's settings first.")
                customClient(base, key, model)
            }
        }
    }

    /**
     * Screen text and the key must never travel unencrypted, with one exception: a plain http
     * address on the owner's own network (see [LanHttp]). A written-out address is checked here
     * so a wrong one fails at once; a name is checked when it is looked up, at the moment of use.
     */
    internal fun customClient(base: String, key: String, model: String, lan: LanHttp = LanHttp()): LlmClient {
        if (base.startsWith("https://", ignoreCase = true)) return OpenAiCompatibleLlm(base, key, model, Http::postJson)
        if (!isPlainHttp(base)) throw LlmException("Your server's address must start with https://, or http:// for a computer on your home network.")
        val host = try {
            java.net.URI(base).host
        } catch (e: Exception) {
            null
        } ?: throw LlmException("The server address is not valid.")
        if (HomeNetwork.literalBytes(host)?.let { HomeNetwork.isPrivate(it) } == false) {
            throw LlmException("That address is not on a home network, so Kindly will not send anything to it over plain http. Use an https:// address instead.")
        }
        return OpenAiCompatibleLlm(base, key, model) { url, headers, body ->
            Http.interpret(lan.postJson(url, headers, body.toString()))
        }
    }

    /** True for an address that starts with http:// (not https://). */
    fun isPlainHttp(address: String): Boolean = address.trim().startsWith("http://", ignoreCase = true)
}

/**
 * Claude, through Anthropic's Messages API. It is one plain web request, the same way the other
 * providers are reached, which keeps a large library out of the app.
 */
private class AnthropicLlm(private val apiKey: String, private val model: String) : LlmClient {
    override fun complete(system: String, user: String, picture: ByteArray?): String {
        val content = JSONArray()
        if (picture != null) {
            content.put(
                JSONObject().put("type", "image").put(
                    "source",
                    JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(picture)),
                ),
            )
        }
        content.put(JSONObject().put("type", "text").put("text", user))
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 4096)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val headers = mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01")
        val response = Http.postJson("https://api.anthropic.com/v1/messages", headers, body)

        if (response.optString("stop_reason") == "refusal") throw LlmException("The model declined this request.")
        val blocks = response.optJSONArray("content") ?: JSONArray()
        val text = (0 until blocks.length()).mapNotNull { blocks.optJSONObject(it) }
            .filter { it.optString("type") == "text" }
            .joinToString("") { it.optString("text") }
        if (text.isBlank()) throw LlmException("The model sent back an empty reply.")
        return text
    }
}

/** OpenAI, OpenRouter, and local servers such as Ollama or LM Studio that speak the same chat format. */
private class OpenAiCompatibleLlm(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val post: (String, Map<String, String>, JSONObject) -> JSONObject,
) : LlmClient {
    override fun complete(system: String, user: String, picture: ByteArray?): String {
        val content: Any = if (picture == null) user else JSONArray()
            .put(JSONObject().put("type", "text").put("text", user))
            .put(
                JSONObject().put("type", "image_url").put(
                    "image_url", JSONObject().put("url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(picture)),
                )
            )
        val body = JSONObject()
            .put("model", model)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", content))
            )
        val headers = if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")
        val response = post("$baseUrl/chat/completions", headers, body)
        val choices = response.optJSONArray("choices")
        val text = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
        if (text.isBlank()) throw LlmException("The model sent back an empty reply.")
        return text
    }
}

private class GeminiLlm(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
) : LlmClient {
    override fun complete(system: String, user: String, picture: ByteArray?): String {
        val sent = JSONArray().put(JSONObject().put("text", user))
        if (picture != null) {
            sent.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(picture)),
                )
            )
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", sent)))
        val response = Http.postJson("$baseUrl/models/$model:generateContent", mapOf("x-goog-api-key" to apiKey), body)
        val parts = response.optJSONArray("candidates")
            ?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        val text = buildString {
            if (parts != null) for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text").orEmpty())
        }
        if (text.isBlank()) throw LlmException("The model sent back an empty reply.")
        return text
    }
}

internal object Http {
    fun postJson(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw LlmException("The server address is not valid.")
        }
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 120_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return interpret(LanResponse(code, text))
        } catch (e: IOException) {
            throw LlmException("Could not reach the model: ${e.message.orEmpty().take(200)}")
        } finally {
            connection.disconnect()
        }
    }

    /** Turns a finished reply into JSON, or into a plain-sentence failure. Shared by both ways of reaching a model. */
    fun interpret(response: LanResponse): JSONObject {
        val code = response.status
        if (code !in 200..299) {
            val reason = when (code) {
                401, 403 -> "the key was not accepted"
                404 -> "the model or address was not found"
                429 -> "too many requests, or no credit left"
                else -> response.body.take(200)
            }
            throw LlmException("The model returned an error ($code): $reason")
        }
        return try {
            JSONObject(response.body)
        } catch (e: org.json.JSONException) {
            throw LlmException("The model's reply was not in the expected format.")
        }
    }
}
