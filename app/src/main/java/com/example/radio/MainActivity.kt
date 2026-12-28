package com.example.radio

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.example.radio.ui.theme.RadioTheme
import java.util.Locale

private const val FiveLiveUrl =
    "http://as-hls-ww-live.akamaized.net/pool_89021708/live/ww/bbc_radio_five_live/" +
        "bbc_radio_five_live.isml/bbc_radio_five_live-audio%3d96000.norewind.m3u8"
private const val GloucestershireUrl =
    "http://as-hls-ww-live.akamaized.net/pool_74607547/live/ww/bbc_radio_gloucestershire/" +
        "bbc_radio_gloucestershire.isml/bbc_radio_gloucestershire-audio%3d96000.norewind.m3u8"

private val Stations = linkedMapOf(
    "5" to FiveLiveUrl,
    "G" to GloucestershireUrl
)
private val StationSpokenNames = mapOf(
    "5" to "5 Live",
    "G" to "Gloucestershire"
)
private val MutedYellow = Color(0xFFFFD600)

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
            isMuted -> 0f
            isDucking -> DUCKED_RADIO_VOLUME
            else -> 1f
        }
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
                        stations = Stations,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

@Composable
fun RadioScreen(
    stations: Map<String, String>,
    modifier: Modifier = Modifier,
    initialStationIndex: Int = 0,
    initialMuted: Boolean = false
) {
    var currentStationIndex by rememberSaveable { mutableIntStateOf(initialStationIndex) }
    var isMuted by rememberSaveable { mutableStateOf(initialMuted) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isPreview = LocalInspectionMode.current
    val player = remember(context, isPreview) {
        if (isPreview) null else ExoPlayer.Builder(context).build()
    }
    val latestMuted by rememberUpdatedState(isMuted)
    val announcementController = remember(context, player) {
        player?.let { RadioAnnouncementController(context, it) }
    }
    val stationNames = remember(stations) { stations.keys.toList() }
    val currentStation = stationNames.getOrNull(currentStationIndex).orEmpty()
    val currentUrl = stations[currentStation].orEmpty()

    LaunchedEffect(player, currentUrl) {
        player?.let {
            it.setMediaItem(MediaItem.fromUri(currentUrl))
            it.prepare()
            it.playWhenReady = lifecycleOwner.lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)
        }
    }

    LaunchedEffect(announcementController, latestMuted) {
        announcementController?.setMuted(latestMuted)
    }

    if (player != null && announcementController != null) {
        DisposableEffect(player, announcementController, lifecycleOwner) {
            val observer = object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    player.play()
                }

                override fun onStop(owner: LifecycleOwner) {
                    player.pause()
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)

            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                announcementController.release()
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
                if (stationNames.isNotEmpty()) {
                    val nextStationIndex = (currentStationIndex + 1) % stationNames.size
                    val nextStation = stationNames[nextStationIndex]
                    currentStationIndex = nextStationIndex
                    val spokenName = StationSpokenNames[nextStation] ?: nextStation
                    val mutedSuffix = if (isMuted) ". Your radio audio is muted." else ""
                    announcementController?.announce(
                        "Switching to $spokenName$mutedSuffix"
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .semantics {
                    contentDescription = "Station: $currentStation. Double tap to switch station."
                },
            shape = RoundedCornerShape(24.dp),
            color = Color.Black,
            border = BorderStroke(4.dp, Color.White)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = currentStation,
                    color = Color.White,
                    fontSize = 150.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 48.sp,
                    textAlign = TextAlign.Center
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
            stations = Stations,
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
            stations = Stations,
            modifier = Modifier.background(Color.Black),
            initialStationIndex = 1,
            initialMuted = true
        )
    }
}
