package com.example.radio

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@AppFunctionSerializable(isDescribedByKDoc = true)
data class RadioStationOption(
    /** Stable station identifier used to select this station. */
    val id: String,
    /** Short station label shown in the Radio app. */
    val label: String,
    /** Station name suitable for spoken announcements. */
    val ttsName: String,
    /** Alternative names that can identify the station. */
    val aliases: List<String>,
)

@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "RadioAppFunctionService",
    appFunctionXmlFileName = "radio_app_function_service",
)
abstract class BaseRadioAppFunctionService : AppFunctionService() {
    /**
     * Lists the currently available live radio stations and their aliases.
     *
     * @return The current hosted station list, or the built-in fallback list if the hosted list
     * cannot be loaded.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun listStations(): List<RadioStationOption> = withContext(Dispatchers.IO) {
        currentStations().map { it.toOption() }
    }

    /**
     * Starts Radio and plays a station selected by name, ID, label, or alias. If no station is
     * supplied, starts the first station in the current station list.
     *
     * @param stationQuery A station ID, label, spoken name, or alias such as "5", "5 Live", or
     * "Radio 5". Leave null to start the first station.
     * @return A confirmation containing the selected station name.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun startRadio(stationQuery: String?): String = withContext(Dispatchers.IO) {
        val station = resolveStation(stationQuery)
        RadioPlaybackService.startStation(this@BaseRadioAppFunctionService, station.id)
        "Playing ${station.ttsName}"
    }

    /**
     * Switches the currently playing radio to a station selected by name, ID, label, or alias.
     *
     * @param stationQuery A station ID, label, spoken name, or alias such as "5", "5 Live", or
     * "Radio 5".
     * @return A confirmation containing the selected station name.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun switchStation(stationQuery: String): String = withContext(Dispatchers.IO) {
        val station = resolveStation(stationQuery)
        RadioPlaybackService.startStation(this@BaseRadioAppFunctionService, station.id)
        "Switched to ${station.ttsName}"
    }

    /**
     * Mutes only the Radio stream while leaving Android system volume unchanged.
     *
     * @return A confirmation that the Radio stream is muted.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun muteRadio(): String {
        RadioPlaybackService.setMuted(this, true)
        return "Radio muted"
    }

    /**
     * Unmutes only the Radio stream while leaving Android system volume unchanged.
     *
     * @return A confirmation that the Radio stream is audible.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun unmuteRadio(): String {
        RadioPlaybackService.setMuted(this, false)
        return "Radio unmuted"
    }

    private suspend fun currentStations(): List<Station> = withContext(Dispatchers.IO) {
        StationConfigRepository.fetch() ?: FALLBACK_STATIONS
    }

    private suspend fun resolveStation(query: String?): Station {
        val stations = currentStations()
        return StationConfigRepository.resolve(stations, query)
            ?: throw if (query.isNullOrBlank()) {
                AppFunctionElementNotFoundException("No radio stations are available.")
            } else {
                AppFunctionInvalidArgumentException("No radio station matches '$query'.")
            }
    }

    private fun Station.toOption() = RadioStationOption(
        id = id,
        label = label,
        ttsName = ttsName,
        aliases = aliases,
    )
}
