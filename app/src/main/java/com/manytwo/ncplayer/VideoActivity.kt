package com.manytwo.ncplayer

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture

/**
 * Full-screen video. The player itself lives in [PlaybackService], so the sound carries on with the screen
 * off or another app in front; this screen only shows the picture. Leaving it while the video plays
 * (Home, or switching app) shrinks it to a small floating window (picture-in-picture). Back, or closing
 * the small window, stops the video; its place is saved.
 */
@OptIn(UnstableApi::class)
class VideoActivity : AppCompatActivity() {
    private lateinit var view: PlayerView
    private lateinit var title: TextView
    /** Title and the Bookmark / Speed / Sleep buttons: shown and hidden with the player's controls. */
    private lateinit var topBar: LinearLayout
    private lateinit var speedBtn: MaterialButton
    private lateinit var sleepBtn: MaterialButton
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    /** Keeps the sleep timer's time left on its button up to date. */
    private val ticker = object : Runnable {
        override fun run() { updateButtons(); handler.postDelayed(this, 1_000) }
    }
    /** The service's video player while it is shown here. */
    private var player: ExoPlayer? = null
    /** Keeps the service running (bound) while this screen exists, also when the video is paused. */
    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // Keep the screen on while the video plays (only).
            if (isPlaying) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            updatePip()
        }
        override fun onVideoSizeChanged(videoSize: VideoSize) = updatePip()
        override fun onPlayerError(error: PlaybackException) {
            title.text = "Can't play this video (${error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')}).\n" +
                title.text.lines().last()
            topBar.visibility = View.VISIBLE
            view.showController()
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED && !isInPictureInPictureMode) view.showController()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLog.init(this)
        History.init(this)
        Downloads.init(this)
        Bookmarks.init(this)

        view = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            setShowNextButton(false)
            setShowPreviousButton(false)
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            controllerShowTimeoutMs = 3_000
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 17f
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
        }
        fun button(text: String, onClick: () -> Unit) =
            MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                this.text = text
                setTextColor(Color.WHITE)
                strokeColor = android.content.res.ColorStateList.valueOf(0x99FFFFFF.toInt())
                isAllCaps = false
                setOnClickListener { onClick() }
            }
        speedBtn = button("Speed 1.0×") { chooseSpeed() }
        sleepBtn = button(SleepTimer.label()) { chooseSleep() }
        // Close: filled, so it stands out from the other buttons.
        val closeBtn = MaterialButton(this).apply {
            text = "Close"
            isAllCaps = false
            setOnClickListener { close() }
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = pad / 2 } }
            addView(closeBtn, lp())
            addView(button("🔖 Bookmark") { addBookmark() }, lp())
            addView(speedBtn, lp())
            addView(sleepBtn, lp())
        }
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
            setBackgroundColor(0x66000000)
            addView(title)
            addView(android.widget.HorizontalScrollView(this@VideoActivity).apply { isHorizontalScrollBarEnabled = false; addView(buttons) })
        }
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(topBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        }
        setContentView(frame)
        // The top bar shows and hides with the controls (never in the small window); it keeps clear of a camera cut-out.
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            topBar.visibility = if (isInPictureInPictureMode) View.GONE else v
            if (v == View.VISIBLE) updateButtons()
        })
        ViewCompat.setOnApplyWindowInsetsListener(topBar) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars())
            v.updatePadding(left = pad + i.left, top = pad + i.top, right = pad + i.right)
            insets
        }
        // Full screen: the status and navigation bars come back with a swipe from the edge.
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        // Back closes the video too, and always returns to the list (some phones would otherwise go to the home screen).
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = close()
        })

        // Connecting starts the service (if the app's main screen hasn't already); then play.
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
        controllerFuture = f
        f.addListener({ if (!isDestroyed) play(intent) }, ContextCompat.getMainExecutor(this))
    }

    /** Another video chosen while this screen (or its small window) is open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (controllerFuture?.isDone == true) play(intent)
    }

    private fun play(intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: run { finish(); return }
        val svc = PlaybackService.instance ?: run {
            AppLog.log("video: player service not running")
            android.widget.Toast.makeText(this, "Player not ready, try again.", android.widget.Toast.LENGTH_SHORT).show()
            finish(); return
        }
        val name = intent.getStringExtra(EXTRA_TITLE) ?: prettyName(id.substringAfterLast('/'))
        title.text = name
        val prefs = Prefs(this)
        val uri = intent.getStringExtra(EXTRA_URI)?.let { android.net.Uri.parse(it) }
            ?: Downloads.localFile(id)?.let { android.net.Uri.fromFile(it) }
            ?: android.net.Uri.parse(Dav(prefs.server, prefs.user, prefs.pass).url(id))
        val folder = id.removePrefix(LOCAL).substringBeforeLast('/', "").substringAfterLast('/')
        player?.removeListener(listener)
        // Already loaded (the screen was rebuilt, or the same video chosen again): carry on, don't restart it.
        // From the log or a bookmark: start at that point, also if this video is open already.
        val at = intent.getLongExtra(EXTRA_START, -1).takeIf { it >= 0 }
        intent.removeExtra(EXTRA_START)
        val open = svc.videoPlayer?.takeIf { svc.currentVideo == id }
        if (open != null && at != null) { open.seekTo(at); open.play() }
        val p = open ?: svc.startVideo(id, uri, name, prettyFolder(folder.ifEmpty { "Nextcloud" }), at ?: History.resumePos(id))
        player = p
        p.addListener(listener)
        view.player = p
        // Something else closed the video (an audio track was played): this screen goes too.
        svc.onVideoClosed = { if (!isFinishing) finish() }
        updatePip()
    }

    override fun onStart() {
        super.onStart()
        PlaybackService.instance?.showVideo(true)
        handler.post(ticker)
    }

    override fun onStop() {
        // Screen off, or behind another app without the small window: carry on with the sound only.
        if (!isInPictureInPictureMode) PlaybackService.instance?.showVideo(false)
        handler.removeCallbacks(ticker)
        super.onStop()
    }

    /** Before Android 12 the small window has to be asked for when the user leaves (Home, Recents). */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && player?.isPlaying == true) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        // The small window has Android's own play/pause; the app's controls and title would only cover the picture.
        view.useController = !inPip
        if (inPip) { view.hideController(); topBar.visibility = View.GONE }
        AppLog.log(if (inPip) "video: small window" else "video: full screen")
    }

    /** Small-window shape follows the video; on Android 12+ it opens by itself when leaving a playing video. */
    private fun pipParams(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
        player?.videoSize?.takeIf { it.width > 0 && it.height > 0 }?.let { s ->
            // Android allows 1:2.39 to 2.39:1.
            val w = (s.width * s.pixelWidthHeightRatio).toInt()
            val r = (w.toFloat() / s.height).coerceIn(1 / 2.38f, 2.38f)
            b.setAspectRatio(if (r == w.toFloat() / s.height) Rational(w, s.height) else Rational((r * 1000).toInt(), 1000))
        }
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(player?.isPlaying == true).setSeamlessResizeEnabled(true)
        return b.build()
    }

    // --- bookmark, speed, sleep timer (as in the main screen's player bar) ---

    private fun updateButtons() {
        speedBtn.text = "Speed " + speedLabel(player?.playbackParameters?.speed ?: 1f)
        sleepBtn.text = SleepTimer.label()
    }

    /** Bookmark the video at the current position; the text box suggests the title and the date. */
    private fun addBookmark() {
        val p = player ?: return
        val id = PlaybackService.instance?.currentVideo?.takeIf { it.isNotEmpty() } ?: return
        val pos = p.currentPosition
        val name = title.text.lines().last()
        val now = java.text.SimpleDateFormat("d MMM yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        val suggestion = "$name – $now "
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.EditText(this).apply {
            setText(suggestion); setSelection(suggestion.length); minLines = 2
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Bookmark at ${formatTime(pos)}")
            .setView(FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(box) })
            .setPositiveButton("Save") { _, _ ->
                Bookmarks.add(Bookmark(id, pos, box.text.toString().trim().ifEmpty { suggestion.trim() }, System.currentTimeMillis()))
                toast("Bookmark saved")
            }
            .setNegativeButton("Cancel", null)
            .create()
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        box.requestFocus()
    }

    /** Speed for this video only: videos start at 1.0×, and the audio speed is left as it is. */
    private fun chooseSpeed() {
        val p = player ?: return
        val speeds = floatArrayOf(0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f)
        val labels = speeds.map { speedLabel(it) + if (it == 1f) " (normal)" else "" }
        AlertDialog.Builder(this)
            .setTitle("Playback speed (this video)")
            .setSingleChoiceItems(labels.toTypedArray(), speeds.indexOfFirst { it == p.playbackParameters.speed }) { d, i ->
                p.setPlaybackSpeed(speeds[i]); updateButtons(); d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseSleep() {
        val mins = intArrayOf(5, 10, 15, 30, 45, 60, 90)
        val labels = mins.map { "$it minutes" } + "End of this video" + "Off"
        AlertDialog.Builder(this)
            .setTitle("Sleep timer")
            .setItems(labels.toTypedArray()) { _, i ->
                when {
                    i < mins.size -> SleepTimer.startMinutes(mins[i])
                    i == mins.size -> SleepTimer.startEndOfTrack()
                    else -> SleepTimer.cancel()
                }
                updateButtons()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun speedLabel(v: Float) = "%.2f".format(java.util.Locale.US, v).trimEnd('0').let { if (it.endsWith(".")) it + "0" else it } + "×"

    private fun toast(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()

    /** Stops the video (its place is saved, in onDestroy) and goes back to the list of tracks. */
    private fun close() {
        AppLog.log("video: closed")
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun updatePip() { runCatching { setPictureInPictureParams(pipParams()) } }

    override fun onDestroy() {
        player?.removeListener(listener)
        view.player = null
        player = null
        PlaybackService.instance?.let { svc ->
            svc.onVideoClosed = null
            // Back, or the small window closed: the video is finished with. (Not when Android just recreates the screen.)
            if (isFinishing) svc.stopVideo()
        }
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ID = "id"
        /** A content address from another app, when the video isn't a file this app can read itself. */
        private const val EXTRA_URI = "uri"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_START = "start"

        /** [start]: position to play from (a bookmark or the log); null = where it was left. */
        fun start(context: Context, id: String, title: String, start: Long? = null, uri: android.net.Uri? = null) =
            context.startActivity(Intent(context, VideoActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_TITLE, title)
                .apply {
                    if (start != null) putExtra(EXTRA_START, start)
                    if (uri != null) { putExtra(EXTRA_URI, uri.toString()); data = uri; addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                })

    }
}
