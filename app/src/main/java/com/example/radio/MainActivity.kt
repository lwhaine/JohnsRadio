package com.example.radio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.example.radio.ui.theme.RadioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

private const val StationConfigUrl =
    "https://raw.githubusercontent.com/lwhaine/JohnsRadio/master/stations.json"
private const val FiveLiveUrl =
    "http://as-hls-ww-live.akamaized.net/pool_89021708/live/ww/bbc_radio_five_live/" +
        "bbc_radio_five_live.isml/bbc_radio_five_live-audio%3d96000.norewind.m3u8"
private const val GloucestershireUrl =
    "http://as-hls-ww-live.akamaized.net/pool_74607547/live/ww/bbc_radio_gloucestershire/" +
        "bbc_radio_gloucestershire.isml/bbc_radio_gloucestershire-audio%3d96000.norewind.m3u8"
private const val FiveLiveExtraUrl =
    "http://as-hls-uk-live.akamaized.net/pool_47700285/live/uk/bbc_radio_five_live_sports_extra/bbc_radio_five_live_sports_extra.isml/bbc_radio_five_live_sports_extra-audio%3d96000.norewind.m3u8"
data class Station(
    val id: String,
    val label: String,
    val ttsName: String,
    val hlsUrl: String
)

private val FallbackStations = listOf(
    Station("5", "5 Live", "5 Live", FiveLiveUrl),
    Station("G", "G", "Gloucestershire", GloucestershireUrl),
    Station("5 sport", "5 sport", "5 Live Sports Extra", FiveLiveExtraUrl),
)

private val MutedYellow = Color(0xFFFFD600)

private object StationConfigRepository {
    fun fetch(): List<Station>? {
        val connection = URL(StationConfigUrl).openConnection() as HttpURLConnection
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

    private fun parse(json: String): List<Station> {
        val stationsJson = JSONObject(json).getJSONArray("stations")
        if (stationsJson.length() == 0) {
            throw JSONException("The station list is empty")
        }

        return buildList(stationsJson.length()) {
            for (index in 0 until stationsJson.length()) {
                val stationJson = stationsJson.getJSONObject(index)
                val station = Station(
                    id = stationJson.getString("id").trim(),
                    label = stationJson.getString("label").trim(),
                    ttsName = stationJson.getString("ttsName").trim(),
                    hlsUrl = stationJson.getString("hlsUrl").trim()
                )
                if (station.id.isEmpty() || station.label.isEmpty() ||
                    station.ttsName.isEmpty() || station.hlsUrl.isEmpty() ||
                    !station.hlsUrl.startsWith("http://") &&
                    !station.hlsUrl.startsWith("https://")
                ) {
                    throw JSONException("Station ${index + 1} has invalid values")
                }
                add(station)
            }
        }
    }
}

private class RadioAnnouncementController(
    context: Context,
    private val player: ExoPlayer
) {
    private companion object {
        const val DUCKED_RADIO_VOLUME = 0.2f
    }

    private var isTtsReady = false
    private var isMuted = false
    private var isDucking = false
    private var isAudioFocusDucked = false
    private var pendingAnnouncement: String? = null
    private var utteranceId = 0
    private val textToSpeech: TextToSpeech

    init {
        textToSpeech = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                isTtsReady = true
                textToSpeech.language = Locale.UK
                textToSpeech.setSpeechRate(1f)
                pendingAnnouncement?.let { announcement ->
                    pendingAnnouncement = null
                    speakNow(announcement)
                }
            }
        }
        textToSpeech.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        textToSpeech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                isDucking = true
                applyRadioVolume()
            }

            override fun onDone(utteranceId: String?) {
                isDucking = false
                applyRadioVolume()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                isDucking = false
                applyRadioVolume()
            }
        })
    }

    fun setMuted(muted: Boolean) {
        isMuted = muted
        applyRadioVolume()
    }

    fun setAudioFocusDucked(ducked: Boolean) {
        isAudioFocusDucked = ducked
        applyRadioVolume()
    }

    fun isAnnouncing(): Boolean = isDucking

    fun announce(message: String) {
        pendingAnnouncement = message
        if (isTtsReady) {
            pendingAnnouncement = null
            speakNow(message)
        }
    }

    fun release() {
        textToSpeech.stop()
        textToSpeech.shutdown()
    }

    private fun speakNow(message: String) {
        isDucking = true
        applyRadioVolume()
        val result = textToSpeech.speak(
            message,
            TextToSpeech.QUEUE_FLUSH,
            Bundle(),
            "radio-announcement-${utteranceId++}"
        )
        if (result == TextToSpeech.ERROR) {
            isDucking = false
            applyRadioVolume()
        }
    }

    private fun applyRadioVolume() {
        player.volume = when {
            isMuted || isAudioFocusDucked -> 0f
            isDucking -> DUCKED_RADIO_VOLUME
            else -> 1f
        }
    }
}

private class RadioAudioFocusController(
    context: Context,
    private val player: ExoPlayer,
    private val isInternalAnnouncementActive: () -> Boolean,
    private val onDuckedChanged: (Boolean) -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var wasPlayingBeforeLoss = false
    private var hasFocus = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                onDuckedChanged(false)
                if (wasPlayingBeforeLoss) {
                    player.play()
                }
                wasPlayingBeforeLoss = false
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                onDuckedChanged(true)
            }

            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (isInternalAnnouncementActive()) {
                    onDuckedChanged(true)
                } else {
                    wasPlayingBeforeLoss = player.isPlaying || player.playWhenReady
                    player.pause()
                    onDuckedChanged(true)
                }
            }
        }
    }

    fun start() {
        if (hasFocus) return

        hasFocus = audioManager.requestAudioFocus(
            focusListener,
            AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN
        ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        if (hasFocus) {
            onDuckedChanged(false)
            player.play()
        }
    }

    fun stop() {
        if (!hasFocus) return

        audioManager.abandonAudioFocus(focusListener)
        hasFocus = false
        wasPlayingBeforeLoss = false
        player.pause()
        onDuckedChanged(false)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK)
        )
        setContent {
            RadioTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color.Black
                ) { innerPadding ->
                    RadioScreen(
                        stations = FallbackStations,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

@Composable
fun RadioScreen(
    stations: List<Station>,
    modifier: Modifier = Modifier,
    initialStationIndex: Int = 0,
    initialMuted: Boolean = false
) {
    var currentStationIndex by rememberSaveable { mutableIntStateOf(initialStationIndex) }
    var isMuted by rememberSaveable { mutableStateOf(initialMuted) }
    var availableStations by remember(stations) { mutableStateOf(stations) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isPreview = LocalInspectionMode.current
    val player = remember(context, isPreview) {
        if (isPreview) {
            null
        } else {
            ExoPlayer.Builder(context).build().apply {
                setHandleAudioBecomingNoisy(true)
            }
        }
    }
    val latestMuted by rememberUpdatedState(isMuted)
    val announcementController = remember(context, player) {
        player?.let { RadioAnnouncementController(context, it) }
    }
    val audioFocusController = remember(context, player, announcementController) {
        player?.let {
            RadioAudioFocusController(
                context = context,
                player = it,
                isInternalAnnouncementActive = {
                    announcementController?.isAnnouncing() == true
                },
                onDuckedChanged = { ducked ->
                    announcementController?.setAudioFocusDucked(ducked)
                }
            )
        }
    }

    if (!isPreview) {
        LaunchedEffect(lifecycleOwner, stations) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val remoteStations = withContext(Dispatchers.IO) {
                    StationConfigRepository.fetch()
                }
                if (remoteStations != null) {
                    availableStations = remoteStations
                    currentStationIndex = currentStationIndex.coerceIn(0, remoteStations.lastIndex)
                }
            }
        }
    }

    val currentStation = availableStations.getOrNull(currentStationIndex)
        ?: availableStations.firstOrNull()
    val currentUrl = currentStation?.hlsUrl.orEmpty()

    LaunchedEffect(player, currentUrl) {
        if (player != null && currentUrl.isNotEmpty()) {
            player.setMediaItem(MediaItem.fromUri(currentUrl))
            player.prepare()
            player.playWhenReady = lifecycleOwner.lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)
        }
    }

    LaunchedEffect(announcementController, latestMuted) {
        announcementController?.setMuted(latestMuted)
    }

    if (player != null && announcementController != null && audioFocusController != null) {
        DisposableEffect(player, announcementController, audioFocusController, lifecycleOwner) {
            val observer = object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    audioFocusController.start()
                }

                override fun onStop(owner: LifecycleOwner) {
                    audioFocusController.stop()
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)

            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                announcementController.release()
                audioFocusController.stop()
                player.release()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Surface(
            onClick = {
                if (availableStations.isNotEmpty()) {
                    val nextStationIndex = (currentStationIndex + 1) % availableStations.size
                    val nextStation = availableStations[nextStationIndex]
                    currentStationIndex = nextStationIndex
                    val mutedSuffix = if (isMuted) ". Your radio audio is muted." else ""
                    announcementController?.announce(
                        "Switching to ${nextStation.ttsName}$mutedSuffix"
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .semantics {
                    contentDescription =
                        "Station: ${currentStation?.label.orEmpty()}. Double tap to switch station."
                },
            shape = RoundedCornerShape(24.dp),
            color = Color.Black,
            border = BorderStroke(4.dp, Color.White)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = currentStation?.label.orEmpty(),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    color = Color.White,
                    style = TextStyle(lineHeight = 1.1.em),
                    autoSize = TextAutoSize.StepBased(
                        maxFontSize = 512.sp,
                        stepSize = 2.sp
                    ),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    softWrap = true,
                    maxLines = Int.MAX_VALUE
                )
            }
        }

        val muteBorderAndIconColor = if (isMuted) MutedYellow else Color.White
        val muteIconRes = if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up
        val muteStateLabel = if (isMuted) "Muted" else "Unmuted"

        Surface(
            onClick = {
                val nextMuted = !isMuted
                isMuted = nextMuted
                announcementController?.setMuted(nextMuted)
                announcementController?.announce(if (nextMuted) "Muted" else "Unmuted")
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .semantics {
                    contentDescription = "Mute button"
                    stateDescription = muteStateLabel
                },
            shape = RoundedCornerShape(24.dp),
            color = Color.Black,
            border = BorderStroke(4.dp, muteBorderAndIconColor)
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = muteIconRes),
                    contentDescription = null,
                    tint = muteBorderAndIconColor,
                    modifier = Modifier.size(160.dp)
                )
            }
        }
    }
}

@Preview(name = "5 Live - Unmuted", showSystemUi = true)
@Composable
fun RadioScreenPreview() {
    RadioTheme {
        RadioScreen(
            stations = FallbackStations,
            modifier = Modifier.background(Color.Black),
            initialStationIndex = 0,
            initialMuted = false
        )
    }
}

@Preview(name = "Gloucestershire - Muted", showSystemUi = true)
@Composable
fun RadioScreenMutedPreview() {
    RadioTheme {
        RadioScreen(
            stations = FallbackStations,
            modifier = Modifier.background(Color.Black),
            initialStationIndex = 2,
            initialMuted = true
        )
    }
}

@Preview(name = "5 Live Extra - Muted", showSystemUi = true)
@Composable
fun FiveLivePreview() {
    RadioTheme {
        RadioScreen(
            stations = FallbackStations,
            modifier = Modifier.background(Color.Black),
            initialStationIndex = 2,
            initialMuted = true
        )
    }
}
