package dev.powerschedule

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Client for the API behind https://poweron.toe.com.ua. */
object ToeApi {
    private const val BASE_URL = "https://api-poweron.toe.com.ua/api"
    private const val API_URL = "$BASE_URL/a_gpv_g"
    private const val SITE_ORIGIN = "https://poweron.toe.com.ua"
    private const val USER_AGENT = "toe-power-schedule-app/1.0 (personal use)"
    private const val TIMEOUT_MS = 10_000

    private val STAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'+00:00'")

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    /**
     * Builds a request covering today and tomorrow (graph dates are UTC midnights).
     * "time" must match the X-Debug-Key of the same address: the CDN caches by URL only.
     */
    fun buildUrl(location: Location, today: LocalDate): String {
        val midnight = today.atStartOfDay()
        val after = midnight.minusHours(12).format(STAMP_FORMAT)
        val before = midnight.plusDays(2).format(STAMP_FORMAT)
        return "$API_URL?after=${enc(after)}&before=${enc(before)}" +
            "&group%5B%5D=${enc(location.group)}&time=${enc(location.timeParam)}"
    }

    /** Fetches the raw schedule payload. Throws [ApiException] or an IOException on failure. */
    fun fetch(location: Location, today: LocalDate): JSONObject {
        val body = get(buildUrl(location, today), location.debugKey)
        try {
            return JSONObject(body)
        } catch (e: JSONException) {
            throw ApiException("Response is not a valid JSON object")
        }
    }

    /** All streets of a city: a JSON array of {id, name}. */
    fun fetchStreets(cityId: Int): JSONArray {
        val body = get("$BASE_URL/pw_streets?pagination=false&city.id=$cityId", debugKey = null)
        try {
            // A plain array or a Hydra collection, depending on the Accept header.
            return if (body.trimStart().startsWith("[")) {
                JSONArray(body)
            } else {
                JSONObject(body).optJSONArray("hydra:member") ?: throw ApiException("Unexpected street list format")
            }
        } catch (e: JSONException) {
            throw ApiException("Unexpected street list format")
        }
    }

    /** Buildings of a street with their subqueue: a JSON array of {buildingName, chergGpv}. */
    fun fetchBuildingNames(cityId: Int, streetId: Int): JSONArray {
        val body = get("$BASE_URL/pw-accounts/building-names?cityId=$cityId&streetId=$streetId", debugKey = null)
        try {
            return JSONObject(body).optJSONArray("buildingNames")
                ?: throw ApiException("Unexpected building list format")
        } catch (e: JSONException) {
            throw ApiException("Unexpected building list format")
        }
    }

    private fun get(url: String, debugKey: String?): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json, text/plain, */*")
            connection.setRequestProperty("Origin", SITE_ORIGIN)
            connection.setRequestProperty("Referer", "$SITE_ORIGIN/")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            if (debugKey != null) connection.setRequestProperty("X-Debug-Key", debugKey)

            val code = connection.responseCode
            if (code !in 200..299) throw ApiException("HTTP $code")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
