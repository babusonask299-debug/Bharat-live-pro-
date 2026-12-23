package com.example.rtc

import android.content.Context
import android.util.Log
import android.view.SurfaceView
import com.example.BuildConfig
import io.agora.rtc2.ChannelMediaOptions
import io.agora.rtc2.Constants
import io.agora.rtc2.IRtcEngineEventHandler
import io.agora.rtc2.RtcEngine
import io.agora.rtc2.RtcEngineConfig
import io.agora.rtc2.video.VideoCanvas
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AgoraStatus(
    val isConfigured: Boolean = true,
    val isJoined: Boolean = false,
    val speakingUids: Set<Int> = emptySet(),
    val errorMessage: String? = null,
)

class AgoraEngineManager(context: Context) {
    private val appContext = context.applicationContext
    private var engine: RtcEngine? = null
    private var isVideoRoom: Boolean = false
    private var localUid: Int = 0

    private val _status = MutableStateFlow(
        AgoraStatus(isConfigured = isAppIdConfigured())
    )
    val status: StateFlow<AgoraStatus> = _status.asStateFlow()

    private val eventHandler = object : IRtcEngineEventHandler() {
        override fun onJoinChannelSuccess(channel: String?, uid: Int, elapsed: Int) {
            Log.d(TAG, "Joined channel=$channel uid=$uid")
            _status.value = _status.value.copy(isJoined = true, errorMessage = null)
        }

        override fun onError(err: Int) {
            Log.w(TAG, "Agora RTC error code: $err")
            _status.value = _status.value.copy(
                errorMessage = "Media connection warning (code $err)"
            )
        }

        override fun onAudioVolumeIndication(
            speakers: Array<out AudioVolumeInfo>?,
            totalVolume: Int,
        ) {
            val active = speakers
                ?.filter { it.volume > SPEAKING_THRESHOLD }
                ?.map { if (it.uid == 0) localUid else it.uid }
                ?.toSet()
                ?: emptySet()
            _status.value = _status.value.copy(speakingUids = active)
        }
    }

    fun initializeAndJoin(
        channelId: String,
        agoraUid: Int,
        video: Boolean,
    ) {
        val appId = BuildConfig.AGORA_APP_ID.trim()
        if (!isAppIdConfigured()) {
            Log.w(TAG, "AGORA_APP_ID not configured in AI Studio Secrets.")
            _status.value = AgoraStatus(isConfigured = false, isJoined = false)
            return
        }
        isVideoRoom = video
        localUid = agoraUid
        try {
            if (engine == null) {
                val config = RtcEngineConfig().apply {
                    mContext = appContext
                    mAppId = appId
                    mChannelProfile = Constants.CHANNEL_PROFILE_LIVE_BROADCASTING
                    mEventHandler = eventHandler
                }
                engine = RtcEngine.create(config)?.apply {
                    enableAudio()
                    enableAudioVolumeIndication(250, 3, true)
                    if (video) {
                        enableVideo()
                    }
                }
            }
            val options = ChannelMediaOptions().apply {
                clientRoleType = Constants.CLIENT_ROLE_AUDIENCE
                autoSubscribeAudio = true
                autoSubscribeVideo = video
                publishMicrophoneTrack = false
                publishCameraTrack = false
            }
            engine?.joinChannel("", channelId, agoraUid, options)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Agora RTC Engine", e)
            _status.value = _status.value.copy(
                isJoined = false,
                errorMessage = e.localizedMessage ?: "Failed to start live audio/video",
            )
        }
    }

    fun setBroadcasterMode(enabled: Boolean) {
        val rtc = engine ?: return
        try {
            if (!enabled) {
                rtc.muteLocalAudioStream(false)
            }
            val options = ChannelMediaOptions().apply {
                clientRoleType = if (enabled) {
                    Constants.CLIENT_ROLE_BROADCASTER
                } else {
                    Constants.CLIENT_ROLE_AUDIENCE
                }
                publishMicrophoneTrack = enabled
                publishCameraTrack = enabled && isVideoRoom
                autoSubscribeAudio = true
                autoSubscribeVideo = isVideoRoom
            }
            rtc.updateChannelMediaOptions(options)
            if (isVideoRoom) {
                if (enabled) {
                    rtc.startPreview()
                } else {
                    rtc.stopPreview()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed updating channel role", e)
        }
    }

    fun setMuted(muted: Boolean) {
        try {
            engine?.muteLocalAudioStream(muted)
        } catch (e: Exception) {
            Log.w(TAG, "Failed toggling mic mute", e)
        }
    }

    fun switchCamera() {
        if (!isVideoRoom) return
        try {
            engine?.switchCamera()
        } catch (e: Exception) {
            Log.w(TAG, "Failed switching camera", e)
        }
    }

    fun setupLocalVideo(surfaceView: SurfaceView) {
        try {
            engine?.setupLocalVideo(
                VideoCanvas(surfaceView, VideoCanvas.RENDER_MODE_HIDDEN, 0)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed binding local video view", e)
        }
    }

    fun setupRemoteVideo(surfaceView: SurfaceView, remoteUid: Int) {
        try {
            engine?.setupRemoteVideo(
                VideoCanvas(surfaceView, VideoCanvas.RENDER_MODE_HIDDEN, remoteUid)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed binding remote video view for uid=$remoteUid", e)
        }
    }

    fun release() {
        try {
            engine?.stopPreview()
            engine?.leaveChannel()
        } catch (e: Exception) {
            Log.w(TAG, "Error leaving channel", e)
        } finally {
            engine = null
            try {
                RtcEngine.destroy()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val TAG = "AgoraEngineManager"
        private const val SPEAKING_THRESHOLD = 15

        fun isAppIdConfigured(): Boolean {
            val appId = BuildConfig.AGORA_APP_ID.trim()
            return appId.isNotEmpty() && appId != "YOUR_AGORA_APP_ID"
        }
    }
}
