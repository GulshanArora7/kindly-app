package dev.kindly.assistant.web

import dev.kindly.assistant.core.WeatherReport
import org.json.JSONObject
import java.net.URLEncoder

/**
 * The weather for a named place, asked of the Open-Meteo service directly. Only the place name
 * the owner said goes out (then the coordinates the service gave back for it); never the phone's
 * own location. Fetched through [SafeFetch], like every other page Kindly reads.
 */
class Weather(private val fetch: SafeFetch) {
    /** A sentence to say, or null when the place was not found or the service did not answer. */
    fun report(place: String, tomorrow: Boolean): String? = runCatching {
        val found = json("https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=" + URLEncoder.encode(place, "UTF-8"))
            ?.optJSONArray("results")?.optJSONObject(0) ?: return null
        val name = found.optString("name").ifBlank { place }
        val forecast = json(
            "https://api.open-meteo.com/v1/forecast?latitude=${found.getDouble("latitude")}&longitude=${found.getDouble("longitude")}" +
                "&current=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=2",
        ) ?: return null
        val daily = forecast.getJSONObject("daily")
        val day = if (tomorrow) 1 else 0
        val high = daily.getJSONArray("temperature_2m_max").getDouble(day)
        val low = daily.getJSONArray("temperature_2m_min").getDouble(day)
        val rain = daily.optJSONArray("precipitation_probability_max")?.takeIf { !it.isNull(day) }?.getInt(day)
        if (tomorrow) {
            WeatherReport.tomorrow(name, daily.getJSONArray("weather_code").getInt(day), high, low, rain)
        } else {
            val current = forecast.getJSONObject("current")
            WeatherReport.today(name, current.getDouble("temperature_2m"), current.getInt("weather_code"), high, low, rain)
        }
    }.getOrNull()

    private fun json(address: String): JSONObject? =
        (fetch.get(address, follow = false) as? Fetched.Page)?.let { JSONObject(String(it.body, Charsets.UTF_8)) }

    companion object {
        fun live() = Weather(SafeFetch(SystemResolver, OkTransport))
    }
}
