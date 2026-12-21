package dev.powerschedule

import org.json.JSONObject
import java.util.Base64

/** Ternopil in the API's city catalog. Addresses are looked up in this city only. */
const val CITY_ID = 1032

/** Ids of the two address slots. */
const val MAIN_LOCATION_ID = "main"
const val EXTRA_LOCATION_ID = "extra"

/**
 * An address the schedule is requested for. The API picks the subqueue by the address alone
 * (the X-Debug-Key header), so [group] is only the key to look up in the response.
 * Addresses are entered by the user and kept on the device only.
 */
data class Location(
    val id: String,
    val streetName: String,
    val cityId: Int,
    val streetId: Int,
    val building: String,
    val group: String,
) {
    private val path: String get() = "$cityId/$streetId/$building"

    /** Base64 of "cityId/streetId/building", as the site sends it. */
    val debugKey: String
        get() = Base64.getEncoder().encodeToString(path.toByteArray(Charsets.UTF_8))

    /** The same address without slashes; the site sends it as the "time" parameter. */
    val timeParam: String get() = path.replace("/", "")

    val isMain: Boolean get() = id == MAIN_LOCATION_ID

    /** Short name for tabs: the street without its "вул." prefix, plus the building. */
    val label: String get() = "${displayStreet(streetName)} $building"

    val title: String get() = "$label (group $group)"

    fun toJson(): String = JSONObject()
        .put("id", id)
        .put("streetName", streetName)
        .put("cityId", cityId)
        .put("streetId", streetId)
        .put("building", building)
        .put("group", group)
        .toString()

    companion object {
        /** Parses a saved address; anything unreadable yields null. */
        fun fromJson(text: String?): Location? {
            if (text.isNullOrBlank()) return null
            return try {
                val obj = JSONObject(text)
                Location(
                    id = obj.getString("id"),
                    streetName = obj.getString("streetName"),
                    cityId = obj.getInt("cityId"),
                    streetId = obj.getInt("streetId"),
                    building = obj.getString("building"),
                    group = obj.getString("group"),
                )
            } catch (e: Exception) {
                null
            }
        }
    }
}

private val STREET_PREFIX = Regex("""^(вул\.|просп\.|пров\.|бульв\.|пл\.|вулиця)\s*""", RegexOption.IGNORE_CASE)

/** "вул. Руська" -> "Руська". */
fun displayStreet(name: String): String = name.trim().replace(STREET_PREFIX, "").trim()

private fun normalize(text: String): String =
    displayStreet(text).lowercase().replace('’', '\'').replace('ʼ', '\'').replace(Regex("""\s+"""), " ")

class AddressException(message: String) : Exception(message)

/** Finds an address in the API catalog and its subqueue. Runs network calls: call off the main thread. */
object AddressResolver {
    private val NOT_INCLUDED = setOf("", "не входить")

    fun resolve(id: String, streetQuery: String, buildingQuery: String): Location {
        val query = normalize(streetQuery)
        val building = buildingQuery.trim()
        if (query.isEmpty()) throw AddressException("Enter a street")
        if (building.isEmpty()) throw AddressException("Enter a building number")

        val street = findStreet(query)
        val names = ToeApi.fetchBuildingNames(CITY_ID, street.first)
        var group: String? = null
        var exactName: String? = null
        for (i in 0 until names.length()) {
            val item = names.optJSONObject(i) ?: continue
            val name = item.optString("buildingName")
            if (name.equals(building, ignoreCase = true)) {
                exactName = name
                group = item.optString("chergGpv").trim()
                break
            }
        }
        if (exactName == null || group == null) {
            throw AddressException("Building \"$building\" not found on ${displayStreet(street.second)}")
        }
        if (group.lowercase() in NOT_INCLUDED) {
            throw AddressException("Outage schedules do not apply to this address")
        }
        return Location(id, street.second, CITY_ID, street.first, exactName, group)
    }

    /** Returns (streetId, streetName). An exact name wins; otherwise the match must be unique. */
    private fun findStreet(query: String): Pair<Int, String> {
        val streets = ToeApi.fetchStreets(CITY_ID)
        val matches = ArrayList<Pair<Int, String>>()
        for (i in 0 until streets.length()) {
            val item = streets.optJSONObject(i) ?: continue
            val name = item.optString("name")
            val streetId = item.optInt("id", -1)
            if (streetId < 0 || name.isEmpty()) continue
            val normalized = normalize(name)
            if (normalized == query) return streetId to name
            if (normalized.contains(query)) matches.add(streetId to name)
        }
        return when (matches.size) {
            0 -> throw AddressException("Street \"$query\" not found")
            1 -> matches[0]
            else -> throw AddressException(
                "Several streets match: " + matches.take(5).joinToString(", ") { displayStreet(it.second) },
            )
        }
    }
}
