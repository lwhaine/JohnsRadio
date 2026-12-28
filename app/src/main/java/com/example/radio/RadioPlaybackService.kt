package com.example.radio

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RadioPlaybackService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private lateinit var mediaSession: MediaSession
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stationJob: Job? = null
    private var isMuted = false
    private var isDucked = false

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this).build()
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START_STATION -> startStation(intent.getStringExtra(EXTRA_STATION_ID))
            ACTION_SET_MUTED -> {
                isMuted = intent.getBooleanExtra(EXTRA_MUTED, false)
                applyVolume()
            }
            ACTION_SET_DUCKED -> {
                isDucked = intent.getBooleanExtra(EXTRA_DUCKED, false)
                applyVolume()
            }
            ACTION_STOP -> stopPlayback()
        }
        return result
    }

    override fun onDestroy() {
        stationJob?.cancel()
        serviceScope.cancel()
        mediaSession.release()
        player.release()
        super.onDestroy()
    }

    private fun startStation(stationId: String?) {
        stationJob?.cancel()
        stationJob = serviceScope.launch {
            val stations = withContext(Dispatchers.IO) {
                StationConfigRepository.fetch() ?: FALLBACK_STATIONS
            }
            val station = stations.firstOrNull { it.id == stationId }
                ?: StationConfigRepository.resolve(stations, stationId)
                ?: stations.firstOrNull()
            if (station == null) {
                Log.w(TAG, "No stations are available")
                return@launch
            }

            player.setMediaItem(MediaItem.fromUri(station.hlsUrl))
            player.prepare()
            applyVolume()
            player.play()
        }
    }

    private fun stopPlayback() {
        stationJob?.cancel()
        player.stop()
        stopSelf()
    }

    private fun applyVolume() {
        player.volume = when {
            isMuted -> 0f
            isDucked -> DUCKED_VOLUME
            else -> 1f
        }
    }

    companion object {
        private const val TAG = "RadioPlaybackService"
        private const val ACTION_START_STATION = "com.example.radio.action.START_STATION"
        private const val ACTION_SET_MUTED = "com.example.radio.action.SET_MUTED"
        private const val ACTION_SET_DUCKED = "com.example.radio.action.SET_DUCKED"
        private const val ACTION_STOP = "com.example.radio.action.STOP"
        private const val EXTRA_STATION_ID = "station_id"
        private const val EXTRA_MUTED = "muted"
        private const val EXTRA_DUCKED = "ducked"
        private const val DUCKED_VOLUME = 0.2f

        fun startStation(context: Context, stationId: String?) {
            sendCommand(
                context,
                Intent(context, RadioPlaybackService::class.java)
                    .setAction(ACTION_START_STATION)
                    .putExtra(EXTRA_STATION_ID, stationId)
            )
        }

        fun setMuted(context: Context, muted: Boolean) {
            sendCommand(
                context,
                Intent(context, RadioPlaybackService::class.java)
                    .setAction(ACTION_SET_MUTED)
                    .putExtra(EXTRA_MUTED, muted)
            )
        }

        fun setDucked(context: Context, ducked: Boolean) {
            sendCommand(
                context,
                Intent(context, RadioPlaybackService::class.java)
                    .setAction(ACTION_SET_DUCKED)
                    .putExtra(EXTRA_DUCKED, ducked)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RadioPlaybackService::class.java))
        }

        private fun sendCommand(context: Context, intent: Intent) {
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
