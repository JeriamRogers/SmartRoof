package com.smartroof.iot.data

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId
import javax.net.ssl.HttpsURLConnection
import kotlin.math.roundToInt

data class Locality(val name: String, val region: String, val lat: Double, val lon: Double)
data class ForecastDay(val date: LocalDate, val code: Int, val low: Int, val high: Int, val rain: Int?)
data class Week(val days: List<ForecastDay>, val zone: ZoneId, val fetched: Long) {
    fun current(now: Long, today: LocalDate) =
        days.firstOrNull()?.date == today && now - fetched in 0 until 3_600_000L
}

fun weatherLabel(code: Int) = when (code) {
    0 -> "Despejado"
    1 -> "Poco nublado"
    2 -> "Sol y nubes"
    3 -> "Nublado"
    45, 48 -> "Niebla"
    in 51..57 -> "Llovizna"
    in 61..67 -> "Lluvia"
    in 71..77, 85, 86 -> "Nieve"
    in 80..82 -> "Chubascos"
    95, 96, 99 -> "Tormenta"
    else -> "Sin dato"
}

/** Pronóstico informativo independiente de la telemetría y las órdenes del techo. */
class WeatherRepository(private val prefs: SharedPreferences) {
    fun location() = Locality(
        prefs.getString("place", null) ?: "Santiago",
        prefs.getString("region", null) ?: "Metropolitana",
        prefs.getString("lat", null)?.toDoubleOrNull() ?: -33.45694,
        prefs.getString("lon", null)?.toDoubleOrNull() ?: -70.64827
    )

    fun select(place: Locality) {
        prefs.edit().putString("place", place.name).putString("region", place.region)
            .putString("lat", place.lat.toString()).putString("lon", place.lon.toString())
            .remove("week").remove("fetched").apply()
    }

    fun cached(): Week? = runCatching {
        decode(JSONObject(prefs.getString("week", null) ?: return null), prefs.getLong("fetched", 0))
    }.getOrNull()

    suspend fun search(query: String) = withContext(Dispatchers.IO) {
        val name = URLEncoder.encode(query.trim(), "UTF-8")
        val results = get("https://geocoding-api.open-meteo.com/v1/search?name=$name&countryCode=CL&language=es&count=5")
            .optJSONArray("results")
        List(results?.length() ?: 0) { i ->
            val row = requireNotNull(results).getJSONObject(i)
            Locality(row.getString("name"), row.optString("admin1", "Chile"),
                row.getDouble("latitude"), row.getDouble("longitude"))
        }
    }

    suspend fun fetch(place: Locality) = withContext(Dispatchers.IO) {
        val json = get("https://api.open-meteo.com/v1/forecast?latitude=${place.lat}&longitude=${place.lon}" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=auto&forecast_days=7")
        val week = decode(json, System.currentTimeMillis())
        if (place == location()) {
            prefs.edit().putString("week", json.toString()).putLong("fetched", week.fetched).apply()
        }
        week
    }

    private fun decode(json: JSONObject, fetched: Long): Week {
        val daily = json.getJSONObject("daily")
        val days = List(7) { i ->
            ForecastDay(LocalDate.parse(daily.getJSONArray("time").getString(i)),
                daily.getJSONArray("weather_code").optInt(i, -1),
                daily.getJSONArray("temperature_2m_min").getDouble(i).roundToInt(),
                daily.getJSONArray("temperature_2m_max").getDouble(i).roundToInt(),
                daily.optJSONArray("precipitation_probability_max")?.optInt(i, -1)?.takeIf { it in 0..100 })
        }
        return Week(days, ZoneId.of(json.getString("timezone")), fetched)
    }

    private fun get(url: String): JSONObject {
        val connection = URL(url).openConnection() as HttpsURLConnection
        return try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = false
            check(connection.responseCode == 200)
            connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            connection.disconnect()
        }
    }
}
