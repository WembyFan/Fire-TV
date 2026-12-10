package com.glassdock.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Fetches current weather from Open-Meteo using IP-based geolocation (cached locally),
 * periodic 30-minute refresh throttling, and configurable °C / °F units.
 */
object WeatherClient {

    private const val PREFS_NAME = "glassdock_weather"
    private const val KEY_LAT = "lat"
    private const val KEY_LON = "lon"
    private const val KEY_CITY = "city"
    private const val KEY_GEO_TS = "geo_ts"
    private const val KEY_TEMP_C = "temp_c"
    private const val KEY_WEATHER_CODE = "weather_code"
    private const val KEY_WEATHER_TS = "weather_ts"
    private const val KEY_USE_FAHRENHEIT = "use_fahrenheit"

    private const val WEATHER_TTL_MS = 30L * 60L * 1000L
    private const val GEO_TTL_MS = 24L * 60L * 60L * 1000L
    private const val TIMEOUT_MS = 5_000

    private const val GEO_PRIMARY_URL = "https://get.geojs.io/v1/ip/geo.json"
    private const val GEO_FALLBACK_URL = "https://ipwho.is/"

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "glassdock-weather").apply { isDaemon = true }
    }
    private val inFlight = AtomicBoolean(false)

    private data class GeoLocation(
        val latitude: Double,
        val longitude: Double,
        val city: String
    )

    fun isFahrenheit(context: Context): Boolean {
        val prefs = prefs(context)
        if (prefs.contains(KEY_USE_FAHRENHEIT)) {
            return prefs.getBoolean(KEY_USE_FAHRENHEIT, false)
        }
        return Locale.getDefault().country in setOf("US", "BS", "BZ", "KY", "PW", "LR")
    }

    fun setFahrenheit(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_USE_FAHRENHEIT, enabled).apply()
    }

    fun cachedCity(context: Context): String? {
        return prefs(context).getString(KEY_CITY, null)?.takeIf { it.isNotBlank() }
    }

    fun getCachedFormatted(context: Context): String? {
        val p = prefs(context)
        if (!p.contains(KEY_TEMP_C) || !p.contains(KEY_WEATHER_CODE)) return null
        val tempC = p.getFloat(KEY_TEMP_C, Float.NaN)
        if (tempC.isNaN()) return null
        val code = p.getInt(KEY_WEATHER_CODE, -1)
        return formatWeather(tempC.toDouble(), code, isFahrenheit(context))
    }

    fun fetchIfStaleAsync(
        context: Context,
        force: Boolean = false,
        onResult: (String) -> Unit
    ) {
        val appContext = context.applicationContext
        getCachedFormatted(appContext)?.let { cached ->
            mainHandler.post { onResult(cached) }
        }

        val p = prefs(appContext)
        val lastFetch = p.getLong(KEY_WEATHER_TS, 0L)
        val isFresh = System.currentTimeMillis() - lastFetch < WEATHER_TTL_MS && p.contains(KEY_TEMP_C)
        if (!force && isFresh) return
        if (!inFlight.compareAndSet(false, true)) return

        executor.execute {
            try {
                val geo = resolveLocation(appContext, forceGeo = force) ?: return@execute
                val (tempC, code) = queryWeather(geo.latitude, geo.longitude)
                p.edit()
                    .putFloat(KEY_TEMP_C, tempC.toFloat())
                    .putInt(KEY_WEATHER_CODE, code)
                    .putLong(KEY_WEATHER_TS, System.currentTimeMillis())
                    .apply()
                val formatted = formatWeather(tempC, code, isFahrenheit(appContext))
                mainHandler.post { onResult(formatted) }
            } catch (_: Exception) {
                // Keep showing cached or placeholder weather when offline
            } finally {
                inFlight.set(false)
            }
        }
    }

    private fun resolveLocation(context: Context, forceGeo: Boolean): GeoLocation? {
        val p = prefs(context)
        val hasCached = p.contains(KEY_LAT) && p.contains(KEY_LON)
        val geoAge = System.currentTimeMillis() - p.getLong(KEY_GEO_TS, 0L)
        if (!forceGeo && hasCached && geoAge < GEO_TTL_MS) {
            return GeoLocation(
                latitude = p.getFloat(KEY_LAT, 0f).toDouble(),
                longitude = p.getFloat(KEY_LON, 0f).toDouble(),
                city = p.getString(KEY_CITY, "").orEmpty()
            )
        }

        val resolved = runCatching { queryGeoJs() }.getOrNull()
            ?: runCatching { queryIpWhoIs() }.getOrNull()

        if (resolved != null) {
            p.edit()
                .putFloat(KEY_LAT, resolved.latitude.toFloat())
                .putFloat(KEY_LON, resolved.longitude.toFloat())
                .putString(KEY_CITY, resolved.city)
                .putLong(KEY_GEO_TS, System.currentTimeMillis())
                .apply()
            return resolved
        }

        if (hasCached) {
            return GeoLocation(
                latitude = p.getFloat(KEY_LAT, 0f).toDouble(),
                longitude = p.getFloat(KEY_LON, 0f).toDouble(),
                city = p.getString(KEY_CITY, "").orEmpty()
            )
        }
        return null
    }

    private fun queryGeoJs(): GeoLocation? {
        val body = httpGet(GEO_PRIMARY_URL)
        val json = JSONObject(body)
        val lat = json.optString("latitude", "").toDoubleOrNull() ?: return null
        val lon = json.optString("longitude", "").toDoubleOrNull() ?: return null
        val city = json.optString("city", "").trim()
        return GeoLocation(lat, lon, city)
    }

    private fun queryIpWhoIs(): GeoLocation? {
        val body = httpGet(GEO_FALLBACK_URL)
        val json = JSONObject(body)
        if (!json.optBoolean("success", true)) return null
        val lat = json.optDouble("latitude", Double.NaN)
        val lon = json.optDouble("longitude", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return null
        val city = json.optString("city", "").trim()
        return GeoLocation(lat, lon, city)
    }

    private fun queryWeather(lat: Double, lon: Double): Pair<Double, Int> {
        val endpoint = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code",
            lat,
            lon
        )
        val body = httpGet(endpoint)
        val current = JSONObject(body).getJSONObject("current")
        return current.getDouble("temperature_2m") to current.getInt("weather_code")
    }

    private fun httpGet(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "GlassDock/${BuildConfig.VERSION_NAME}")
        }
        return try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    internal fun formatWeather(tempC: Double, code: Int, fahrenheit: Boolean): String {
        val value = if (fahrenheit) (tempC * 9.0 / 5.0 + 32.0).roundToInt() else tempC.roundToInt()
        val unit = if (fahrenheit) "°F" else "°C"
        val cond = mapWeatherCode(code)
        return if (cond.isNotEmpty()) "  ·  ${value}$unit $cond" else "  ·  ${value}$unit"
    }

    private fun mapWeatherCode(code: Int): String = when (code) {
        0 -> "Clear"
        1, 2, 3 -> "Cloudy"
        45, 48 -> "Fog"
        51, 53, 55, 61, 63, 65, 80, 81, 82 -> "Rain"
        71, 73, 75, 77 -> "Snow"
        95, 96, 99 -> "Storm"
        else -> ""
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
