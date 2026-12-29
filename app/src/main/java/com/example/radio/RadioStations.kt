package com.example.radio

import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal const val STATION_CONFIG_URL =
    "https://raw.githubusercontent.com/lwhaine/JohnsRadio/master/stations.json"
private const val FIVE_LIVE_URL =
    "http://as-hls-ww-live.akamaized.net/pool_89021708/live/ww/bbc_radio_five_live/" +
        "bbc_radio_five_live.isml/bbc_radio_five_live-audio%3d96000.norewind.m3u8"
private const val GLOUCESTERSHIRE_URL =
    "http://as-hls-ww-live.akamaized.net/pool_74607547/live/ww/bbc_radio_gloucestershire/" +
        "bbc_radio_gloucestershire.isml/bbc_radio_gloucestershire-audio%3d96000.norewind.m3u8"

/** A live radio station available to the app. */
data class Station(
    val id: String,
    val label: String,
    val ttsName: String,
    val aliases: List<String> = emptyList(),
    val hlsUrl: String,
)

internal val FALLBACK_STATIONS = listOf(
    Station("5", "5", "5 Live", listOf("Radio 5", "Radio 5 Live", "BBC 5 Live"), FIVE_LIVE_URL),
    Station(
        "G",
        "Glos",
        "Gloucestershire",
        listOf("Radio Gloucestershire", "BBC Radio Gloucestershire", "Gloucester"),
        GLOUCESTERSHIRE_URL
    )
)

internal object StationConfigRepository {
    fun fetch(): List<Station>? {
        val connection = URL(STATION_CONFIG_URL).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.requestMethod = "GET"

            if (connection.responseCode !in 200..299) {
                throw IOException("Station config returned HTTP ${connection.responseCode}")
            }

            val json = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parse(json)
        } catch (exception: IOException) {
            Log.w("StationConfig", "Unable to fetch hosted station config", exception)
            null
        } catch (exception: JSONException) {
            Log.w("StationConfig", "Hosted station config is invalid", exception)
            null
        } finally {
            connection.disconnect()
        }
    }

    fun resolve(stations: List<Station>, query: String?): Station? {
        if (stations.isEmpty()) return null
        if (query.isNullOrBlank()) return stations.first()

        val normalizedQuery = normalize(query)
        val exactMatches = stations.filter { station ->
            station.searchTerms().any { normalize(it) == normalizedQuery }
        }
        if (exactMatches.size == 1) return exactMatches.single()

        val partialMatches = stations.filter { station ->
            station.searchTerms().any {
                val term = normalize(it)
                term.contains(normalizedQuery) || normalizedQuery.contains(term)
            }
        }
        return partialMatches.singleOrNull()
    }

    private fun parse(json: String): List<Station> {
        val stationsJson = JSONObject(json).getJSONArray("stations")
        if (stationsJson.length() == 0) {
            throw JSONException("The station list is empty")
        }

        return buildList(stationsJson.length()) {
            for (index in 0 until stationsJson.length()) {
                val stationJson = stationsJson.getJSONObject(index)
                val aliases = stationJson.optJSONArray("aliases").toStringList()
                val station = Station(
                    id = stationJson.getString("id").trim(),
                    label = stationJson.getString("label").trim(),
                    ttsName = stationJson.getString("ttsName").trim(),
                    aliases = aliases,
                    hlsUrl = stationJson.getString("hlsUrl").trim()
                )
                if (station.id.isEmpty() || station.label.isEmpty() ||
                    station.ttsName.isEmpty() || station.hlsUrl.isEmpty() ||
                    (!station.hlsUrl.startsWith("http://") &&
                        !station.hlsUrl.startsWith("https://"))
                ) {
                    throw JSONException("Station ${index + 1} has invalid values")
                }
                add(station)
            }
        }
    }

    private fun Station.searchTerms(): List<String> = listOf(id, label, ttsName) + aliases

    private fun normalize(value: String): String = value
        .lowercase(Locale.UK)
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList(length()) {
            for (index in 0 until length()) {
                val value = optString(index).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }
}
