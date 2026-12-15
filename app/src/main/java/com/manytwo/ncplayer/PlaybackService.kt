package com.manytwo.ncplayer

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import okhttp3.Credentials
import okhttp3.OkHttpClient

/** Plays in the background with lock-screen / notification controls. Streams straight from Nextcloud. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    /** The audio player: the queue, the widget, headset and car resume. */
    private var audioPlayer: ExoPlayer? = null
    /** Streams with the app password; downloaded and local files play directly. Shared by both players. */
    private lateinit var sources: DefaultMediaSourceFactory
    private val handler = Handler(Looper.getMainLooper())
    private val saver = object : Runnable {
        override fun run() {
            audioPlayer?.let {
                if (it.isPlaying) {
                    savePosition(it, force = false)
                    it.currentMediaItem?.mediaId?.let { id -> PlayLog.progress(id, it.currentPosition, it.duration) }
                }
            }
            videoPlayer?.let { if (it.isPlaying) { saveVideo(it, force = false); PlayLog.progress(videoId, it.currentPosition, it.duration) } }
            handler.postDelayed(this, 5_000)
        }
    }

    // --- video ---
    // A video gets its own player, but it lives here in the service (not in the video screen), so its sound
    // carries on with the screen off or another app in front. While a video is loaded the media session
    // (notification, lock screen, headset buttons, the app's player bar) controls it; closing it hands
    // the session back to the audio player.

    /** The video player while a video is loaded, else null. */
    var videoPlayer: ExoPlayer? = null
        private set
    private var videoId = ""
    /** The video loaded now ("" if none). */
    val currentVideo get() = videoId
    /** When watching time was last added to the stats (0 = not playing). */
    private var videoMark = 0L
    /** Called (once) when the video is closed from outside the video screen, e.g. an audio track was played. */
    var onVideoClosed: (() -> Unit)? = null

    /** Loads and plays a video at [start]; pauses the audio. Returns the player for the video screen to show. */
    fun startVideo(id: String, uri: android.net.Uri, title: String, artist: String, start: Long): ExoPlayer {
        audioPlayer?.pause()
        val v = videoPlayer ?: buildVideoPlayer().also { videoPlayer = it }
        if (videoId.isNotEmpty() && videoId != id) closeVideoMark(v, "another video started")
        videoId = id
        AppLog.log("video: $id")
        Stats.newSession()
        v.setMediaItem(MediaItem.Builder().setUri(uri).setMediaId(id)
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(title).setArtist(artist).build())
            .build(), start)
        v.prepare()
        v.play()
        session?.let { if (it.player !== v) it.player = v }
        return v
    }

    /** Video screen visible (or in its small window) or not: with nothing to show, the picture isn't decoded. */
    fun showVideo(visible: Boolean) {
        val v = videoPlayer ?: return
        val off = C.TRACK_TYPE_VIDEO in v.trackSelectionParameters.disabledTrackTypes
        if (off == !visible) return
        AppLog.log(if (visible) "video: picture on" else "video: picture off (sound only)")
        v.trackSelectionParameters = v.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !visible).build()
    }

    /** Closes the video: saves where it got to and gives the session back to the audio player. */
    fun stopVideo() {
        val v = videoPlayer ?: return
        closeVideoMark(v, "player closed")
        AppLog.log("video closed: $videoId")
        videoPlayer = null
        videoId = ""
        audioPlayer?.let { a -> session?.let { if (it.player !== a) it.player = a } }
        v.release()
        onVideoClosed?.let { onVideoClosed = null; it() }
    }

    private fun closeVideoMark(v: Player, how: String) {
        if (v.isPlaying) { saveVideo(v); PlayLog.finish(videoId, v.currentPosition, v.duration, how) }
        else if (v.playbackState != Player.STATE_ENDED) History.update(videoId, v.currentPosition, v.duration)
        videoMark = 0
    }

    private fun saveVideo(p: Player, force: Boolean = true) {
        if (videoId.isEmpty() || p.playbackState == Player.STATE_ENDED) return
        History.update(videoId, p.currentPosition, p.duration, force)
        val now = android.os.SystemClock.elapsedRealtime()
        if (videoMark > 0) Stats.listened(videoId, now - videoMark)
        videoMark = if (p.isPlaying) now else 0
    }

    private fun buildVideoPlayer(): ExoPlayer {
        val v = ExoPlayer.Builder(this)
            .setMediaSourceFactory(sources)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            // Keeps the phone (and Wi-Fi) awake while streaming with the screen off.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        v.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                AppLog.log(if (isPlaying) "video playing → ${outputDevices()}" else "video stopped/paused")
                if (videoId.isEmpty()) return
                if (isPlaying) {
                    videoMark = android.os.SystemClock.elapsedRealtime()
                    PlayLog.begin(videoId, v.currentPosition, v.duration)
                } else {
                    saveVideo(v)
                    PlayLog.finish(videoId, v.currentPosition, v.duration,
                        if (v.playbackState == Player.STATE_ENDED) "finished" else "paused")
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state != Player.STATE_ENDED || videoId.isEmpty()) return
                History.markDone(videoId)
                // "End of this track" sleep timer: the video has ended, so the timer is done (it must not
                // carry on and stop the next audio track too).
                if (SleepTimer.endOfTrack) { AppLog.log("sleep timer: video ended"); SleepTimer.cancel() }
            }
            override fun onPlayerError(error: PlaybackException) =
                AppLog.log("VIDEO ERROR ${error.errorCodeName}: ${error.message} ${error.cause}")
        })
        return v
    }

    private val sleepTick = object : Runnable {
        override fun run() {
            val p = session?.player as? ExoPlayer ?: return
            val left = SleepTimer.remainingMs()
            if (SleepTimer.endAt == 0L) { p.volume = 1f; return }
            if (left <= 0) {
                AppLog.log("sleep timer: paused")
                p.pause(); p.volume = 1f; SleepTimer.cancel(); return
            }
            // Fade out over the last 20 seconds.
            p.volume = if (left < 20_000) left / 20_000f else 1f
            handler.postDelayed(this, 1_000)
        }
    }

    private fun applySleep(p: ExoPlayer) {
        p.pauseAtEndOfMediaItems = SleepTimer.endOfTrack
        handler.removeCallbacks(sleepTick)
        if (SleepTimer.endAt > 0) handler.post(sleepTick) else p.volume = 1f
    }

    /** When listening time was last added to the stats (0 = not playing). */
    private var listenMark = 0L

    private fun savePosition(p: Player, force: Boolean = true) {
        val id = p.currentMediaItem?.mediaId ?: return
        History.update(id, p.currentPosition, p.duration, force)
        val now = android.os.SystemClock.elapsedRealtime()
        if (listenMark > 0) Stats.listened(id, now - listenMark)
        listenMark = if (p.isPlaying) now else 0
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        AppLog.log("service start")
        History.init(this)
        Stats.init(this)
        PlayLog.init(this)
        Downloads.init(this)
        val prefs = Prefs(this)
        // Read the login on every request so a changed app password takes effect without restarting.
        val http = OkHttpClient.Builder()
            .addInterceptor {
                it.proceed(it.request().newBuilder()
                    .header("Authorization", Credentials.basic(prefs.user, prefs.pass)).build())
            }
            .build()
        sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(http)))
        val player = ExoPlayer.Builder(this, NormalisingRenderersFactory(this))
            .setMediaSourceFactory(sources)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                AppLog.log("play: ${item?.mediaId}")
                Stats.newSession()
                // Remember the track here, not only in MainActivity: tracks that start in the background
                // (auto-advance with the screen off) must become the "last track" for headset/widget resume.
                item?.mediaId?.let { id -> Prefs(this@PlaybackService).let { if (it.lastTrack != id) it.lastTrack = id } }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                AppLog.log(if (isPlaying) "playing → ${outputDevices()}" else "stopped/paused")
                if (isPlaying) listenMark = android.os.SystemClock.elapsedRealtime() else savePosition(player)
                val id = player.currentMediaItem?.mediaId ?: return
                if (isPlaying) PlayLog.begin(id, player.currentPosition, player.duration)
                else PlayLog.finish(id, player.currentPosition, player.duration,
                    if (player.playbackState == Player.STATE_ENDED) "finished, nothing queued after it" else "paused")
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) AppLog.log("end of queue: no track after ${player.currentMediaItem?.mediaId}")
            }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) saveQueue(player)
            }
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                val oldId = old.mediaItem?.mediaId ?: return
                val newId = new.mediaItem?.mediaId ?: return
                if (oldId == newId) return
                if (listenMark > 0) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    Stats.listened(oldId, now - listenMark)
                    listenMark = now
                }
                // Leaving a track: remember where (or that it finished); arriving at one: resume it.
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) History.markDone(oldId)
                else History.update(oldId, old.positionMs, C.TIME_UNSET)
                // The log: the old track's stretch ends here; the new one's begins (at its resume point, if any).
                val oldDur = History.get(oldId)?.dur ?: 0
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) PlayLog.finish(oldId, oldDur, oldDur, "finished, next track started")
                else PlayLog.finish(oldId, old.positionMs, oldDur, "skipped to another track")
                if (player.playWhenReady) PlayLog.begin(newId,
                    if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) 0 else History.resumePos(newId), C.TIME_UNSET)
                // A track that starts on its own after the previous one ended plays from 0:00 (user, 11 Nov);
                // saved positions are only used when a track is chosen or skipped to.
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) return
                val resume = History.resumePos(newId)
                if (resume > 0) player.seekTo(resume)
            }
            override fun onPlayerError(error: PlaybackException) =
                AppLog.log("ERROR ${error.errorCodeName}: ${error.message} ${error.cause}")
        })
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioInputFormatChanged(t: AnalyticsListener.EventTime, f: Format, e: DecoderReuseEvaluation?) =
                AppLog.log("file format: ${f.sampleMimeType} ${f.sampleRate} Hz, ${f.channelCount} ch, ${f.bitrate / 1000} kbps")
            override fun onAudioTrackInitialized(t: AnalyticsListener.EventTime, c: AudioSink.AudioTrackConfig) =
                AppLog.log("output: ${c.sampleRate} Hz, channelMask ${c.channelConfig}, encoding ${c.encoding}, offload ${c.offload}")
            override fun onAudioSinkError(t: AnalyticsListener.EventTime, e: Exception) =
                AppLog.log("audio sink error: $e")
            override fun onAudioUnderrun(t: AnalyticsListener.EventTime, size: Int, ms: Long, elapsed: Long) =
                AppLog.log("underrun ${elapsed} ms since last feed")
        })
        player.setPlaybackSpeed(prefs.speed)
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // "End of track" sleep timer fired, or the user paused: either way the timer is done.
                if (!playWhenReady && SleepTimer.active &&
                    (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM || SleepTimer.endOfTrack)) {
                    AppLog.log("sleep timer: stopped at end of track")
                    SleepTimer.cancel()
                }
            }
        })
        SleepTimer.onChange = { handler.post { applySleep(player) } }
        applySleep(player)
        player.addListener(object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                val item = p.currentMediaItem ?: return
                PlayerWidget.update(this@PlaybackService, item.mediaMetadata.title ?: "", item.mediaMetadata.artist ?: "", p.playWhenReady)
            }
        })
        session = MediaSession.Builder(this, player).setCallback(object : MediaSession.Callback {
            // Play pressed (widget, headset, lock screen) with nothing loaded: carry on with the last track.
            override fun onPlaybackResumption(s: MediaSession, c: MediaSession.ControllerInfo) =
                try { com.google.common.util.concurrent.Futures.immediateFuture(lastTrackItem()) }
                catch (e: Exception) { com.google.common.util.concurrent.Futures.immediateFailedFuture(e) }
        }).build()
        audioPlayer = player
        instance = this
        handler.post(saver)
    }

    /** Remembers the queue, so Play from the car, a headset or the widget can carry on through it. */
    private fun saveQueue(p: Player) {
        val a = org.json.JSONArray()
        for (i in 0 until p.mediaItemCount) p.getMediaItemAt(i).let { m ->
            a.put(org.json.JSONObject().put("id", m.mediaId).put("uri", m.localConfiguration?.uri?.toString() ?: "")
                .put("title", m.mediaMetadata.title?.toString() ?: "").put("artist", m.mediaMetadata.artist?.toString() ?: ""))
        }
        Prefs(this).lastQueue = a.toString()
    }

    /**
     * Play pressed with nothing loaded: the last queue again (a downloaded copy where there is one),
     * at the last track and where it was left. Before 1.30 only the last track was loaded, so
     * playback stopped at its end instead of going on to the next one (16 Nov).
     */
    private fun lastTrackItem(): MediaSession.MediaItemsWithStartPosition {
        val prefs = Prefs(this)
        val id = prefs.lastTrack
        if (id.isEmpty()) throw IllegalStateException("nothing played yet")
        fun item(mid: String, uri: String, title: String, artist: String) = MediaItem.Builder()
            .setUri(Downloads.localFile(mid)?.let { android.net.Uri.fromFile(it) }
                ?: if (uri.isNotEmpty()) android.net.Uri.parse(uri) else android.net.Uri.parse(Dav(prefs.server, prefs.user, prefs.pass).url(mid)))
            .setMediaId(mid)
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder()
                .setTitle(title.ifEmpty { prettyName(mid.substringAfterLast('/')) })
                .setArtist(artist.ifEmpty { prettyFolder(mid.substringBeforeLast('/', "").substringAfterLast('/')) })
                .build())
            .build()
        val queue = runCatching {
            val a = org.json.JSONArray(prefs.lastQueue)
            (0 until a.length()).map { a.getJSONObject(it) }
                .map { item(it.getString("id"), it.optString("uri"), it.optString("title"), it.optString("artist")) }
        }.getOrDefault(emptyList())
        val at = queue.indexOfFirst { it.mediaId == id }
        if (at < 0) {
            AppLog.log("resume last track: $id (no saved queue)")
            return MediaSession.MediaItemsWithStartPosition(listOf(item(id, "", "", "")), 0, History.resumePos(id))
        }
        AppLog.log("resume last track: $id (track ${at + 1} of ${queue.size} in the queue)")
        return MediaSession.MediaItemsWithStartPosition(queue, at, History.resumePos(id))
    }

    private fun outputDevices(): String {
        val am = getSystemService(AudioManager::class.java)
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES }
            .joinToString { "${it.productName} (type ${it.type})" }
            .ifEmpty { "speaker" } + ", volume ${am.getStreamVolume(AudioManager.STREAM_MUSIC)}"
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        instance = null
        stopVideo()
        handler.removeCallbacks(saver)
        handler.removeCallbacks(sleepTick)
        SleepTimer.onChange = null
        session?.player?.let { p ->
            savePosition(p)
            p.currentMediaItem?.mediaId?.let { PlayLog.finish(it, p.currentPosition, p.duration, "player closed") }
        }
        Stats.save()
        session?.run { player.release(); release() }
        session = null
        audioPlayer = null
        super.onDestroy()
    }

    companion object {
        /** The running service (same process), for the video screen and for closing a video. */
        var instance: PlaybackService? = null
            private set
    }
}

/**
 * Sends every file to Android in the same format (stereo, 44.1 kHz), so switching between e.g. a mono
 * 22 kHz audiobook and a stereo 44.1 kHz album never makes the Bluetooth path renegotiate.
 */
@OptIn(UnstableApi::class)
private class NormalisingRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
        val mix = ChannelMixingAudioProcessor().apply {
            putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(1, 2))
            putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(2, 2))
        }
        val resample = SonicAudioProcessor().apply { setOutputSampleRateHz(44_100) }
        return DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(mix, resample))
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .build()
    }
}
