package com.example.audio

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges MediaSession notification / lock-screen / headset transport actions
 * and ExoPlayer audio session ID updates directly to [AudioPlaybackController]
 * so queue, repeat, shuffle, 3s restart, and equalizer stay consistent.
 */
@Singleton
class MusicServiceTransportBridge @Inject constructor() {
    @Volatile
    var onSkipNext: (() -> Unit)? = null

    @Volatile
    var onSkipPrevious: (() -> Unit)? = null

    @Volatile
    var canSkipQueue: (() -> Boolean)? = null

    @Volatile
    var currentAudioSessionId: Int = 0

    @Volatile
    var onAudioSessionIdChanged: ((Int) -> Unit)? = null

    @Volatile
    var onWakeModeChanged: ((isNetworkStream: Boolean) -> Unit)? = null

    @Volatile
    var audioCacheLimitBytes: Long = 128L * 1024L * 1024L

    @Volatile
    var onMediaMetadataChanged: ((
        mediaId: String?,
        title: String?,
        artist: String?,
        album: String?,
        albumArtist: String?
    ) -> Unit)? = null

    @Volatile
    var onAudioFormatChanged: ((
        mediaId: String?,
        bitrateBps: Int,
        averageBitrateBps: Int,
        sampleRateHz: Int,
        channelCount: Int,
        bitDepth: Int
    ) -> Unit)? = null

    @Volatile
    var readCachedStreamPrefix: ((cacheKey: String, maxBytes: Int) -> ByteArray?)? = null
}
