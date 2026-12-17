package com.manytwo.ncplayer

import android.content.Intent
import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

class MainActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private var dav: Dav? = null
    private var path = ""
    private var all: List<Entry> = emptyList()
    private var loadJob: Job? = null
    private val scrollPos = mutableMapOf<String, Int>()
    /** Track to scroll to once its folder has loaded (the last one played, at startup). */
    private var scrollToTrack: String? = null
    /** Also select (highlight) [scrollToTrack] once its folder has loaded - set when it comes from the History view. */
    private var selectScrolledTrack = false
    private lateinit var histToggle: com.google.android.material.button.MaterialButtonToggleGroup
    /** True in the History and Favourites lists (rows from many folders); [favMode] tells them apart. */
    private var historyMode = false
    /** Matches found below the current folder (rows from other folders), shown after this folder's own. */
    private var deep: List<Entry> = emptyList()
    private var searchJob: Job? = null
    private var favMode = false
    /** True in the Bookmarks list (with [historyMode]). */
    private var bmMode = false
    /** True in the Log list (with [historyMode]). */
    private var logMode = false
    /** A History or Log row for a finished track: play the next track in its folder instead. */
    private var pendingNext = false
    /** Position to start the track opened from a bookmark (once its folder has loaded). */
    private var pendingStart: Long? = null
    private lateinit var speedBtn: MaterialButton
    private lateinit var sleepBtn: MaterialButton
    /** Track to play once the folder being opened has loaded (from the History view). */
    private var pendingPlay: String? = null

    private lateinit var adapter: EntryAdapter
    private lateinit var list: RecyclerView
    private lateinit var parentView: TextView
    private lateinit var folderView: TextView
    private lateinit var prefixView: TextView
    private lateinit var barSub: TextView
    private lateinit var status: TextView
    private lateinit var filter: EditText
    private lateinit var bar: LinearLayout
    private lateinit var barTitle: TextView
    private lateinit var seek: SeekBar
    private lateinit var time: TextView
    private lateinit var play: MaterialButton

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var dragging = false
    private var lastBarState = ""
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() { updateBar(); handler.postDelayed(this, 500) }
    }
    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = updateBar()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        History.init(this)
        Downloads.init(this)
        Durations.init(this)
        Stats.init(this)
        Favourites.init(this)
        Bookmarks.init(this)

        val root = findViewById<LinearLayout>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.updatePadding(left = i.left, top = i.top, right = i.right, bottom = i.bottom)
            insets
        }
        findViewById<View>(R.id.more).setOnClickListener { v ->
            androidx.appcompat.widget.PopupMenu(this, v).apply {
                menuInflater.inflate(R.menu.main, menu)
                // Thin lines between the groups (Go to… / view / settings).
                androidx.core.view.MenuCompat.setGroupDividerEnabled(menu, true)
                val sortIds = mapOf("name" to R.id.m_sort_name, "newest" to R.id.m_sort_newest, "oldest" to R.id.m_sort_oldest,
                    "largest" to R.id.m_sort_largest, "smallest" to R.id.m_sort_smallest)
                val showIds = mapOf("media" to R.id.m_show_media, "audio" to R.id.m_show_audio,
                    "video" to R.id.m_show_video, "all" to R.id.m_show_all)
                menu.findItem(sortIds[prefs.sortBy] ?: R.id.m_sort_name).let { it.isChecked = true
                    menu.findItem(R.id.m_sort).title = "Sort: " + it.title.toString().lowercase().replace("(a–z)", "A–Z") }
                menu.findItem(showIds[prefs.show] ?: R.id.m_show_media).let { it.isChecked = true
                    menu.findItem(R.id.m_show).title = "Show: " + it.title.toString().lowercase() }
                setOnMenuItemClickListener { onOptionsItemSelected(it) }
                show()
            }
        }

        list = findViewById(R.id.list)
        parentView = findViewById(R.id.parent)
        folderView = findViewById(R.id.folder)
        prefixView = findViewById(R.id.prefix)
        barSub = findViewById(R.id.barSub)
        status = findViewById(R.id.status)
        filter = findViewById(R.id.filter)
        bar = findViewById(R.id.bar)
        barTitle = findViewById(R.id.barTitle)
        seek = findViewById(R.id.seek)
        time = findViewById(R.id.time)
        play = findViewById(R.id.play)

        adapter = EntryAdapter(::onRowTap, ::showDetails) { e ->
            val folder = e.folder ?: path
            if (folder.isEmpty()) e.name else "$folder/${e.name}"
        }
        val dlStatus = findViewById<TextView>(R.id.dlStatus)
        val dlRow = findViewById<View>(R.id.dlRow)
        val dlSpinner = findViewById<View>(R.id.dlSpinner)
        lifecycleScope.launch { Durations.changed.collect { adapter.notifyDataSetChanged() } }
        lifecycleScope.launch {
            var was = ""
            Downloads.status.collect {
                dlStatus.text = it
                dlRow.isVisible = it.isNotEmpty()
                // Spin only while files are actually arriving, not for "waiting for Wi-Fi" or errors.
                dlSpinner.isVisible = it.startsWith("Saving")
                // Refresh "on phone" labels as files arrive.
                if (it != was) { was = it; adapter.notifyDataSetChanged() }
            }
        }
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        filter.doAfterTextChanged { applyFilter(); searchSubfolders() }
        findViewById<MaterialButton>(R.id.clear).setOnClickListener { filter.setText("") }
        findViewById<MaterialButton>(R.id.up).setOnClickListener { goUp() }
        onBackPressedDispatcher.addCallback(this) {
            if (historyMode || path.isNotEmpty()) goUp() else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
        }

        play.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.playWhenReady) { c.pause(); return@setOnClickListener }
            c.play()
            // A video plays in its own screen: bring that to the front, not just its sound.
            showVideoScreen()
        }
        play.setOnLongClickListener { addBookmark(); true }
        findViewById<MaterialButton>(R.id.prev).setOnClickListener { controller?.seekToPreviousMediaItem() }
        findViewById<MaterialButton>(R.id.next).setOnClickListener { controller?.seekToNextMediaItem() }
        findViewById<MaterialButton>(R.id.back15).setOnClickListener { controller?.run { seekTo(maxOf(0, currentPosition - 15_000)) } }
        findViewById<MaterialButton>(R.id.fwd15).setOnClickListener { controller?.run { seekTo(currentPosition + 15_000) } }
        barTitle.setOnClickListener { if (!showVideoScreen()) jumpToPlaying() }
        speedBtn = findViewById(R.id.speed)
        sleepBtn = findViewById(R.id.sleep)
        speedBtn.setOnClickListener { chooseSpeed() }
        sleepBtn.setOnClickListener { chooseSleep() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) time.text = "${formatTime(p * 1000L)} / ${formatTime(controller?.duration ?: -1)}"
            }
            override fun onStartTrackingTouch(s: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(s: SeekBar) { dragging = false; controller?.seekTo(s.progress * 1000L) }
        })
        // A short tap on the bar is ignored, so a stray touch never moves the play point. Holding it
        // (long-press time) grabs it: the play point jumps under the finger and follows it until lifted.
        seek.setOnTouchListener(object : View.OnTouchListener {
            var armed = false
            var arm: Runnable? = null
            var x = 0f
            var y = 0f
            override fun onTouch(v: View, ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        armed = false; x = ev.x; y = ev.y
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        val downTime = ev.downTime
                        arm = Runnable {
                            armed = true
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            val down = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_DOWN, x, y, 0)
                            v.onTouchEvent(down)
                            down.recycle()
                        }.also { v.postDelayed(it, ViewConfiguration.getLongPressTimeout().toLong()) }
                    }
                    MotionEvent.ACTION_MOVE -> { x = ev.x; y = ev.y; if (armed) v.onTouchEvent(ev) }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        arm?.let { v.removeCallbacks(it) }
                        if (armed) v.onTouchEvent(ev)
                        else if (ev.actionMasked == MotionEvent.ACTION_UP) toastStatus("Hold the bar to move the play point")
                        armed = false
                    }
                }
                return true
            }
        })

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        path = prefs.lastPath
        scrollToTrack = prefs.lastTrack
        histToggle = findViewById(R.id.histToggle)
        histToggle.check(if (prefs.historyFolders) R.id.histFolders else R.id.histTracks)
        histToggle.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            prefs.historyFolders = id == R.id.histFolders
            if (historyMode && !favMode && !bmMode && !logMode) showHistory()
        }
        if (prefs.configured) connect() else showAccount()
        if (savedInstanceState == null) takeOpenRequest(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeOpenRequest(intent)
    }

    /** If a video is loaded, brings its screen to the front (it carries on where it is). True if there was one. */
    private fun showVideoScreen(): Boolean {
        val id = PlaybackService.instance?.currentVideo?.takeIf { it.isNotEmpty() } ?: return false
        val title = controller?.currentMediaItem?.mediaMetadata?.title?.toString() ?: prettyName(id.substringAfterLast('/'))
        VideoActivity.start(this, id, title)
        return true
    }

    /** A file another app asked us to play ("Open with" / default player), waiting for the player connection. */
    private var openRequest: Intent? = null

    private fun takeOpenRequest(i: Intent?) {
        if (i?.action != Intent.ACTION_VIEW || i.data == null) return
        openRequest = Intent(i)
        // Handled once: a rebuilt screen (rotation) must not start it again.
        i.action = Intent.ACTION_MAIN
        tryOpenRequest()
    }

    /** The real file behind [uri] if this app can read it, its name and its type. */
    @Suppress("DEPRECATION")
    private fun openedFile(uri: android.net.Uri, type: String?): Triple<String?, String, String> {
        var path: String? = if (uri.scheme == "file") uri.path else null
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "Opened file"
        var mime = type
        if (uri.scheme == "content") runCatching {
            contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DATA,
                android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(android.provider.MediaStore.MediaColumns.DATA).takeIf { it >= 0 }?.let { path = c.getString(it) }
                    c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it)?.let { n -> name = n } }
                }
            }
            if (mime.isNullOrEmpty()) mime = contentResolver.getType(uri)
        }.onFailure { AppLog.log("open: can't look up $uri: $it") }
        val file = path?.let { java.io.File(it) }?.takeIf { it.isFile && it.canRead() }
        if (file != null) name = file.name
        val m = mime?.takeIf { it.isNotEmpty() && it != "*/*" }
            ?: if (isVideoId(name)) "video/mp4" else "audio/mpeg"
        return Triple(file?.path, name, m)
    }

    private fun tryOpenRequest() {
        val i = openRequest ?: return
        val c = controller ?: return   // played as soon as the player is connected (onStart)
        openRequest = null
        val uri = i.data ?: return
        lifecycleScope.launch {
            val (file, name, mime) = withContext(Dispatchers.IO) { openedFile(uri, i.type) }
            val id = if (file != null) LOCAL + file else uri.toString()
            val title = prettyName(name)
            val folder = file?.let { prettyFolder(it.substringBeforeLast('/').substringAfterLast('/')) } ?: "Opened file"
            AppLog.log("open from another app: $id ($mime)")
            if (mime.startsWith("video/")) {
                VideoActivity.start(this@MainActivity, id, title, uri = if (file == null) uri else null)
            } else {
                // The file alone: it replaces whatever was playing, and resumes where it was left.
                PlaybackService.instance?.stopVideo()
                val item = MediaItem.Builder()
                    .setUri(if (file != null) android.net.Uri.fromFile(java.io.File(file)) else uri)
                    .setMediaId(id)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(folder).build())
                    .build()
                c.setMediaItems(listOf(item), 0, History.resumePos(id))
                c.setPlaybackSpeed(prefs.speed)
                c.prepare()
                c.play()
            }
            // Show where it is, with the file selected.
            if (file != null && prefs.configured) {
                historyMode = false; favMode = false; bmMode = false; logMode = false; helperReturn = null
                scrollToTrack = id; selectScrolledTrack = true
                openFolder(LOCAL + file.substringBeforeLast('/'))
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val f = MediaController.Builder(this, token).buildAsync()
        controllerFuture = f
        f.addListener({
            controller = runCatching { f.get() }.getOrNull()?.also { it.addListener(playerListener) }
            updateBar()
            tryOpenRequest()
        }, ContextCompat.getMainExecutor(this))
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onStop()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.m_history -> { favMode = false; bmMode = false; logMode = false; showHistory() }
            R.id.m_stats -> showStats()
            R.id.m_bookmarks -> showBookmarks()
            R.id.m_log -> showLog()
            R.id.m_refresh -> if (logMode) showLog() else if (bmMode) showBookmarks() else if (favMode) showFavourites() else if (historyMode) showHistory() else load()
            R.id.m_favs -> showFavourites()
            R.id.m_home -> { historyMode = false; helperReturn = null; openFolder("") }
            R.id.m_local -> { historyMode = false; helperReturn = null; openFolder(LOCAL) }
            R.id.m_recent -> { historyMode = false; helperReturn = null; openFolder(LOCAL_RECENT) }
            R.id.m_sort, R.id.m_show -> {}
            R.id.m_sort_name -> setSort("name")
            R.id.m_sort_newest -> setSort("newest")
            R.id.m_sort_oldest -> setSort("oldest")
            R.id.m_sort_largest -> setSort("largest")
            R.id.m_sort_smallest -> setSort("smallest")
            R.id.m_show_media -> setShow("media")
            R.id.m_show_audio -> setShow("audio")
            R.id.m_show_video -> setShow("video")
            R.id.m_show_all -> setShow("all")
            R.id.m_account -> showAccount()
            R.id.m_storage -> showStorage()
            R.id.m_help -> startActivity(android.content.Intent(this, HelpActivity::class.java))
            R.id.m_about -> showAbout()
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun setSort(v: String) { prefs.sortBy = v; applyFilter() }
    private fun setShow(v: String) { prefs.show = v; applyFilter() }

    /** Whether the Show setting lets this row through. Folders always show. */
    private fun shown(e: Entry) = e.isDir || when (prefs.show) {
        "all" -> true
        "audio" -> e.isAudio
        "video" -> e.isVideo
        else -> e.isMedia
    }

    // --- browsing ---

    private fun connect() {
        dav = Dav(prefs.server, prefs.user, prefs.pass)
        load()
    }

    private fun openFolder(newPath: String) {
        (list.layoutManager as LinearLayoutManager).let { scrollPos[path] = it.findFirstVisibleItemPosition() }
        path = newPath
        filter.setText("")
        load()
    }

    /** (folder, helper list) when a folder was opened from Recently added / Folders with media. */
    private var helperReturn: Pair<String, String>? = null

    private fun goUp() {
        if (historyMode) { historyMode = false; favMode = false; bmMode = false; logMode = false; filter.setText(""); load(); return }
        if (path.isEmpty() || path == LOCAL) return
        // Back from a folder opened from a helper list goes back to that list.
        helperReturn?.let { (folder, helper) -> if (folder == path) { helperReturn = null; openFolder(helper); return } }
        if (isHelper(path)) { openFolder(LOCAL); return }
        if (isLocal(path)) {
            val roots = LocalStorage.roots(this).map { LOCAL + it.second }
            openFolder(if (path in roots) LOCAL else path.substringBeforeLast('/'))
            return
        }
        openFolder(path.substringBeforeLast('/', ""))
    }

    private fun hasAudioPermission() = ContextCompat.checkSelfPermission(this,
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    ) == PackageManager.PERMISSION_GRANTED

    /** Android 13+ shows video files on the phone only with this permission (audio has its own). */
    private fun hasVideoPermission() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED

    /** Asked for videos once per app start, so saying no doesn't bring the question back on every folder. */
    private var askedVideo = false

    private fun mediaPermissions() =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2 && isLocal(path)) load()
    }

    /** Header text for a local path: (parent line, folder name). */
    private fun localTitles(p: String): Pair<String, String> {
        if (p == LOCAL) return "" to "Local storage"
        if (p == LOCAL_RECENT) return "Local storage" to "Recently added"
        if (p == LOCAL_FOLDERS) return "Local storage" to "Folders with media"
        val abs = p.removePrefix(LOCAL)
        val root = LocalStorage.roots(this).filter { abs == it.second || abs.startsWith(it.second + "/") }
            .maxByOrNull { it.second.length } ?: return "Local storage" to abs
        if (abs == root.second) return "Local storage" to root.first
        val inside = abs.removePrefix(root.second + "/")
        val parent = listOf("Local storage", root.first) + inside.split('/').dropLast(1)
        return parent.joinToString(" › ") to prettyFolder(inside.substringAfterLast('/'))
    }

    private fun loadLocal(p: String) {
        val (parent, name) = localTitles(p)
        folderView.text = name
        parentView.text = parent
        parentView.isVisible = parent.isNotEmpty()
        loadJob?.cancel()
        if (!hasAudioPermission()) {
            all = emptyList(); setPrefix(""); applyFilter()
            status.text = "Nextcloud Player needs permission to read music and video files on the phone."
            status.isVisible = true
            askedVideo = true
            requestPermissions(mediaPermissions(), 2)
            return
        }
        // Music was allowed before videos were supported (1.31): ask for videos too, once.
        if (!hasVideoPermission() && !askedVideo) {
            askedVideo = true
            requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_VIDEO), 2)
        }
        if (isHelper(p)) { loadHelper(p); return }
        status.isVisible = false
        // The two helper lists first: media files are often scattered over many folders on a phone.
        all = if (p == LOCAL) listOf(
            Entry("Recently added", true, 0, 0, "", target = LOCAL_RECENT,
                note = "🕘  the newest audio and video files, wherever they are"),
            Entry("Folders with media", true, 0, 0, "", target = LOCAL_FOLDERS,
                note = "🎞  every folder with audio or video, newest arrivals first"),
        ) + LocalStorage.roots(this).map { (n, abs) -> Entry(n, true, 0, 0, "", target = LOCAL + abs, note = "storage") }
        else LocalStorage.list(p) ?: run {
            status.text = "Can't read this folder."; status.isVisible = true; emptyList()
        }
        setPrefix(commonPrefix(all.filter { it.isAudio }.map { prettyName(it.name) }))
        prefs.lastPath = p
        applyFilter()
        val last = scrollToTrack ?: ""
        scrollToTrack = null
        val select = selectScrolledTrack
        selectScrolledTrack = false
        val lastIdx = if (last.substringBeforeLast('/', "") == p)
            adapter.items.indexOfFirst { it.name == last.substringAfterLast('/') } else -1
        var pending = pendingPlay?.let { n -> adapter.items.indexOfFirst { it.name == n } } ?: -1
        pendingPlay = null
        if (pendingNext && pending >= 0) {
            val next = (pending + 1 until adapter.items.size).firstOrNull { adapter.items[it].let { n -> n.isMedia && n.isVideo == adapter.items[pending].isVideo } }
            if (next != null) { pending = next; toastStatus("That track was finished: playing the next one") }
        }
        pendingNext = false
        val lm = list.layoutManager as LinearLayoutManager
        when {
            pending >= 0 -> { lm.scrollToPositionWithOffset(pending, list.height / 3); onEntryClick(adapter.items[pending]) }
            lastIdx >= 0 -> { lm.scrollToPositionWithOffset(lastIdx, list.height / 3); if (select) adapter.selected = last }
            else -> list.scrollToPosition(scrollPos[p] ?: 0)
        }
    }

    /** Recently added / Folders with media: built from Android's media index, kept in their own order. */
    private fun loadHelper(p: String) {
        setPrefix("")
        prefs.lastPath = p
        status.text = "Looking for audio and video on the phone…"
        status.isVisible = true
        val df = DateFormat.getDateInstance(DateFormat.MEDIUM)
        loadJob = lifecycleScope.launch {
            val files = withContext(Dispatchers.IO) { LocalStorage.mediaFiles(this@MainActivity) }
            all = withContext(Dispatchers.Default) {
                if (p == LOCAL_FOLDERS) LocalStorage.mediaFolders(files).map { f ->
                    val counts = listOfNotNull(
                        if (f.audio > 0) "${f.audio} audio" else null,
                        if (f.video > 0) "${f.video} " + if (f.video == 1) "video" else "videos" else null,
                    ).joinToString(", ")
                    val where = localTitles(LOCAL + f.path.substringBeforeLast('/')).let { (par, n) ->
                        (par.removePrefix("Local storage").removePrefix(" › ").split(" › ") + n).filter { it.isNotEmpty() }.joinToString(" › ")
                            // Apps' media folders: "Android › media › com.whatsapp › WhatsApp" → "WhatsApp".
                            .replace(Regex("Android › media › [^›]+ › "), "")
                    }
                    Entry(f.path.substringAfterLast('/'), true, 0, f.newest, "", target = LOCAL + f.path,
                        note = "$counts  ·  ${formatSize(f.size)}  ·  newest ${df.format(Date(f.newest))}\nin $where")
                }
                else LocalStorage.recent(files).map { m ->
                    Entry(m.name, false, m.size, m.added, m.mime, folder = LOCAL + m.folder)
                }
            }
            status.isVisible = false
            applyFilter()
            list.scrollToPosition(scrollPos[p] ?: 0)
            if (all.isEmpty()) { status.text = "No audio or video files found on the phone."; status.isVisible = true }
        }
    }

    private fun showHistory() {
        if (!historyMode) (list.layoutManager as LinearLayoutManager).let { scrollPos[path] = it.findFirstVisibleItemPosition() }
        historyMode = true
        favMode = false; bmMode = false; logMode = false
        loadJob?.cancel()
        filter.setText("")
        folderView.text = "History"
        parentView.isVisible = false
        setPrefix("")
        status.isVisible = false
        histToggle.isVisible = true
        val recent = History.recent()
        all = if (prefs.historyFolders) {
            // One row per folder, most recently played first.
            val df = DateFormat.getDateInstance(DateFormat.MEDIUM)
            recent.groupBy { it.first.substringBeforeLast('/', "") }.map { (folder, marks) ->
                val done = marks.count { it.second.done }
                val listened = marks.sumOf { Stats.tracks[it.first]?.ms ?: 0 }
                val note = listOfNotNull(
                    "${marks.size} played" + if (done > 0) " ($done finished)" else "",
                    if (listened > 0) formatListen(listened) else null,
                    "last " + df.format(Date(marks[0].second.at)),
                ).joinToString("  ·  ")
                Entry(folder.substringAfterLast('/').ifEmpty { "Nextcloud" }, true, 0, marks[0].second.at, "",
                    folder = folder, note = note)
            }
        } else recent.map { (id, m) ->
            Entry(id.substringAfterLast('/'), false, 0, m.at, "", folder = id.substringBeforeLast('/', ""))
        }
        applyFilter()
        list.scrollToPosition(0)
    }

    private fun showStats() {
        val df = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val tracks = Stats.tracks.entries.toList()
        val total = tracks.sumOf { it.value.ms }
        val plays = tracks.sumOf { it.value.plays }
        val folders = tracks.groupBy { it.key.substringBeforeLast('/', "") }
            .mapValues { (_, l) -> Pair(l.sumOf { it.value.ms }, l.sumOf { it.value.plays }) }
        val finished = History.recent().count { it.second.done }
        val bestDay = Stats.days.maxByOrNull { it.value }
        fun trackName(id: String) = prettyName(id.substringAfterLast('/'))
        fun folderName(f: String) = prettyFolder(f.substringAfterLast('/').ifEmpty { "Nextcloud" })
        val text = buildString {
            append("Listening since ${df.format(Date(Stats.since))}\n\n")
            append("Total listened:  ${formatListen(total)}\n")
            append("Today:  ${formatListen(Stats.lastDays(0))}\n")
            append("Last 7 days:  ${formatListen(Stats.lastDays(6))}\n")
            append("Last 30 days:  ${formatListen(Stats.lastDays(29))}\n")
            if (bestDay != null) append("Best day:  ${bestDay.key} (${formatListen(bestDay.value)})\n")
            append("\nPlays:  $plays  (a play = 30 s or more)\n")
            append("Different tracks:  ${tracks.size} in ${folders.size} folders\n")
            append("Tracks finished:  $finished\n")
            if (folders.isNotEmpty()) {
                append("\nTOP FOLDERS (time listened)\n")
                folders.entries.sortedByDescending { it.value.first }.take(10).forEachIndexed { i, (f, v) ->
                    append("${i + 1}. ${folderName(f)}\n     ${formatListen(v.first)}, ${v.second} plays\n")
                }
                append("\nTOP TRACKS (time listened)\n")
                tracks.sortedByDescending { it.value.ms }.take(10).forEachIndexed { i, (id, t) ->
                    append("${i + 1}. ${trackName(id)}\n     ${formatListen(t.ms)}, ${t.plays} plays\n")
                }
                val most = tracks.filter { it.value.plays > 1 }.sortedByDescending { it.value.plays }.take(10)
                if (most.isNotEmpty()) {
                    append("\nMOST REPLAYED\n")
                    most.forEachIndexed { i, (id, t) -> append("${i + 1}. ${trackName(id)} — ${t.plays} plays\n") }
                }
            } else append("\nNothing counted yet. Statistics start with this version.")
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val tv = TextView(this).apply { this.text = text; textSize = 15f; setPadding(pad, pad / 2, pad, 0); setTextIsSelectable(true) }
        AlertDialog.Builder(this)
            .setTitle("Statistics")
            .setView(android.widget.ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Close", null)
            .setNeutralButton("Clear stats") { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage("Clear all statistics (listening time, play counts, top lists)?\n\nHistory, resume points and favourites are kept.")
                    .setPositiveButton("Clear") { _, _ -> Stats.clear(); toastStatus("Statistics cleared") }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .show()
    }

    private fun showBookmarks() {
        if (!historyMode) (list.layoutManager as LinearLayoutManager).let { scrollPos[path] = it.findFirstVisibleItemPosition() }
        historyMode = true
        favMode = false
        bmMode = true
        logMode = false
        loadJob?.cancel()
        filter.setText("")
        folderView.text = "🔖 Bookmarks"
        parentView.isVisible = false
        histToggle.isVisible = false
        setPrefix("")
        status.isVisible = false
        all = Bookmarks.all().map { b ->
            Entry(b.id.substringAfterLast('/'), false, 0, b.at, "", folder = b.id.substringBeforeLast('/', ""),
                note = "🔖 ${formatTime(b.pos)}  ·  ${b.text}", bookmark = b)
        }
        applyFilter()
        list.scrollToPosition(0)
        if (all.isEmpty()) { status.text = "No bookmarks yet. Long-press ▶ / ⏸ in the player bar to add one."; status.isVisible = true }
    }

    /**
     * The listening log: the last 50 stretches of listening, newest first, with when, how far into
     * the track (and %), and how each ended. Tapping one plays that track from where it got to
     * (or the next track, if it was finished).
     */
    private fun showLog() {
        if (!historyMode) (list.layoutManager as LinearLayoutManager).let { scrollPos[path] = it.findFirstVisibleItemPosition() }
        historyMode = true
        favMode = false; bmMode = false; logMode = true
        loadJob?.cancel()
        filter.setText("")
        folderView.text = "Log"
        parentView.isVisible = false
        histToggle.isVisible = false
        setPrefix("")
        status.isVisible = false
        val day = java.text.SimpleDateFormat("EEE d MMM HH:mm", java.util.Locale.getDefault())
        val hm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        all = PlayLog.recent(50).map { p ->
            val pct = if (p.percent >= 0) "  (${p.percent} %)" else ""
            val len = if (p.dur > 0) " of ${formatTime(p.dur)}" else ""
            val note = "${day.format(Date(p.start))}–${hm.format(Date(p.end))}  ·  ${formatTime(p.from)} → ${formatTime(p.to)}$len$pct" +
                "\n${prettyFolder(p.id.substringBeforeLast('/', "").substringAfterLast('/'))}  ·  ${p.how}"
            Entry(p.id.substringAfterLast('/'), false, 0, p.start, "", folder = p.id.substringBeforeLast('/', ""), note = note,
                // Where to start when tapped; a finished one goes on to the next track instead.
                bookmark = if (p.finished) null else Bookmark(p.id, p.to, "", p.start))
        }
        applyFilter()
        list.scrollToPosition(0)
        if (all.isEmpty()) { status.text = "Nothing in the log yet: it starts with this version."; status.isVisible = true }
    }

    /** Long-press on play / pause: bookmark the current track at the current position. */
    private fun addBookmark() {
        val c = controller ?: return
        val item = c.currentMediaItem ?: run { toastStatus("Nothing loaded to bookmark"); return }
        val pos = c.currentPosition
        val title = item.mediaMetadata.title?.toString() ?: prettyName(item.mediaId.substringAfterLast('/'))
        val now = java.text.SimpleDateFormat("d MMM yyyy HH:mm", java.util.Locale.getDefault()).format(Date())
        bookmarkDialog("Bookmark at ${formatTime(pos)}", "$title – $now ") { t ->
            Bookmarks.add(Bookmark(item.mediaId, pos, t, System.currentTimeMillis()))
            toastStatus("Bookmark saved")
            if (bmMode) showBookmarks()
        }
    }

    /** Text box with Save / Cancel; [onSave] gets the trimmed text (the suggestion if left empty). */
    private fun bookmarkDialog(title: String, text: String, onSave: (String) -> Unit) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.EditText(this).apply {
            setText(text); setSelection(text.length); minLines = 2
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val frame = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(box) }
        val dlg = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(frame)
            .setPositiveButton("Save") { _, _ -> onSave(box.text.toString().trim().ifEmpty { text.trim() }) }
            .setNegativeButton("Cancel", null)
            .create()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        box.requestFocus()
    }

    private fun showFavourites() {
        if (!historyMode) (list.layoutManager as LinearLayoutManager).let { scrollPos[path] = it.findFirstVisibleItemPosition() }
        historyMode = true
        favMode = true
        bmMode = false
        logMode = false
        loadJob?.cancel()
        filter.setText("")
        folderView.text = "♥ Favourites"
        parentView.isVisible = false
        histToggle.isVisible = false
        setPrefix("")
        status.isVisible = false
        val roots = LocalStorage.roots(this).associate { LOCAL + it.second to it.first }
        all = Favourites.all().map { id ->
            val audio = Entry(id.substringAfterLast('/'), false, 0, 0, "").isMedia
            val parent = id.substringBeforeLast('/', "")
            if (audio) Entry(id.substringAfterLast('/'), false, 0, 0, "", folder = parent)
            else Entry(roots[id] ?: id.substringAfterLast('/').ifEmpty { "Nextcloud" }, true, 0, 0, "", folder = id,
                note = "folder" + if (isLocal(id)) " on the phone" else "")
        }
        applyFilter()
        list.scrollToPosition(0)
        if (all.isEmpty()) { status.text = "No favourites yet. Long-press a track or folder → Add to favourites."; status.isVisible = true }
    }

    private fun load() {
        searchJob?.cancel()
        deep = emptyList()
        historyMode = false
        favMode = false; bmMode = false; logMode = false
        histToggle.isVisible = false
        val p = path
        if (isLocal(p)) { loadLocal(p); return }
        val d = dav ?: return
        folderView.text = if (p.isEmpty()) "Nextcloud" else prettyFolder(p.substringAfterLast('/'))
        parentView.text = if (p.isEmpty()) "" else ("Nextcloud/" + p.substringBeforeLast('/', "")).trimEnd('/').replace("/", " › ")
        parentView.isVisible = p.isNotEmpty()
        status.text = "Loading…"
        status.isVisible = true
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                all = withContext(Dispatchers.IO) { d.list(p) }
                setPrefix(commonPrefix(all.filter { it.isAudio }.map { prettyName(it.name) }))
                prefs.lastPath = p
                status.isVisible = false
                applyFilter()
                val last = scrollToTrack ?: ""
                val lastIdx = if (last.substringBeforeLast('/', "") == p)
                    adapter.items.indexOfFirst { it.name == last.substringAfterLast('/') } else -1
                scrollToTrack = null
                val select = selectScrolledTrack
                selectScrolledTrack = false
                var pending = pendingPlay?.let { n -> adapter.items.indexOfFirst { it.name == n } } ?: -1
                pendingPlay = null
                if (pendingNext && pending >= 0) {
                    val next = (pending + 1 until adapter.items.size).firstOrNull { adapter.items[it].let { n -> n.isMedia && n.isVideo == adapter.items[pending].isVideo } }
                    if (next != null) { pending = next; toastStatus("That track was finished: playing the next one") }
                }
                pendingNext = false
                if (pending >= 0) {
                    (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(pending, list.height / 3)
                    onEntryClick(adapter.items[pending])
                } else if (lastIdx >= 0) {
                    // Put the last played track about a third of the way down the list.
                    (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(lastIdx, list.height / 3)
                    // Coming from History: highlight the track that was played, as a single tap would.
                    if (select) adapter.selected = last
                } else list.scrollToPosition(scrollPos[p] ?: 0)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val local = if (e is DavException) emptyList() else withContext(Dispatchers.IO) { localEntries(p) }
                if (local.isNotEmpty()) {
                    all = local
                    setPrefix(commonPrefix(all.filter { it.isAudio }.map { prettyName(it.name) }))
                    status.isVisible = false
                    applyFilter()
                    status.text = "Offline: showing what is saved on the phone."
                    status.isVisible = true
                    return@launch
                }
                all = emptyList()
                setPrefix("")
                applyFilter()
                status.text = "Couldn't open folder.\n${e.message ?: e.javaClass.simpleName}"
                status.isVisible = true
            }
        }
    }

    /** Folder contents from the downloaded copies, for when Nextcloud can't be reached. */
    private fun localEntries(p: String): List<Entry> {
        val seen = HashMap<String, Entry>()
        for (dir in Downloads.localFolder(p)) dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".part")) return@forEach
            seen[f.name] = Entry(f.name, f.isDirectory, if (f.isFile) f.length() else 0, f.lastModified(), "")
        }
        return seen.values.toList()
    }

    private fun setPrefix(p: String) {
        adapter.prefix = p
        updateInfo()
    }

    private fun showCount(text: String) { prefixView.text = text; prefixView.isVisible = true }

    /** Line under the folder name: track count, shared start of the names, sub-folder search hits. */
    private fun updateInfo() {
        if (historyMode) { prefixView.isVisible = false; return }
        val tracks = all.count { it.isAudio }
        val videos = all.count { it.isVideo }
        val deepShown = adapter.items.count { it.folder != null }
        val parts = listOfNotNull(
            if (tracks > 0) "Folder has $tracks audio " + (if (tracks == 1) "track" else "tracks") +
                (if (adapter.prefix.isNotEmpty()) ", all start with: “${prefixLabel(adapter.prefix)}”" else "") else null,
            if (videos > 0) (if (tracks > 0) "and " else "Folder has ") + "$videos " + (if (videos == 1) "video" else "videos") else null,
            if (deepShown > 0) "$deepShown found in sub-folders" else null,
        )
        prefixView.text = parts.joinToString("\n")
        prefixView.isVisible = parts.isNotEmpty()
    }

    /** After a short pause in typing, search all sub-folders too (3+ letters). */
    private fun searchSubfolders() {
        searchJob?.cancel()
        val f = filter.text.toString().trim()
        val p = path
        if (historyMode || f.length < 3 || p == LOCAL || isHelper(p)) {
            if (deep.isNotEmpty()) { deep = emptyList(); applyFilter() }
            return
        }
        searchJob = lifecycleScope.launch {
            kotlinx.coroutines.delay(600)
            status.text = "Searching sub-folders…"
            status.isVisible = true
            val found = try {
                withContext(Dispatchers.IO) {
                    if (isLocal(p)) LocalStorage.search(p, f)
                    else dav?.search(p, f.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }) ?: emptyList()
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLog.log("search failed: $e")
                emptyList()
            }
            deep = found
                .filter { (id, _) -> id.substringBeforeLast('/', "") != p.removeSuffix("/") }
                .filter { (_, e) -> shown(e) }
                .filter { (_, e) -> matches(e.name, f) }
                .sortedWith(compareBy<Pair<String, Entry>>({ !it.second.isDir }, { it.first.lowercase() }))
                .map { (id, e) ->
                    val parent = id.substringBeforeLast('/', "")
                    if (e.isDir) e.copy(folder = id, note = "folder in " + prettyFolder(parent.substringAfterLast('/').ifEmpty { "Nextcloud" }))
                    else e.copy(folder = parent)
                }
            status.isVisible = false
            applyFilter()
        }
    }

    private fun visibleEntries(): List<Entry> {
        val f = filter.text.toString()
        // Names starting with "_" first (a common way to pin folders to the top), then A-Z ignoring case.
        val byName = compareBy<Entry> { !it.name.startsWith("_") }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { if (it.isDir) prettyFolder(it.name) else prettyName(it.name) }
        val here = all
            .filter { shown(it) }
            .filter { matches(it.name, f) }
            .let { l -> if (historyMode || path == LOCAL || isHelper(path)) return l else l }
        // Folders first, then the chosen order; ties (and folders of unknown size) by name.
        val order = when (prefs.sortBy) {
            "newest" -> compareByDescending<Entry> { it.modified }
            "oldest" -> compareBy<Entry> { it.modified }
            "largest" -> compareByDescending<Entry> { it.size }
            "smallest" -> compareBy<Entry> { it.size }
            else -> null
        }
        val cmp = compareBy<Entry> { !it.isDir }.then(order?.then(byName) ?: byName)
        val sorted = here.sortedWith(cmp)
        // Search results from sub-folders stay grouped by folder when sorting by name.
        return if (historyMode || filter.text.isBlank()) sorted else sorted + (if (order == null) deep else deep.sortedWith(cmp))
    }

    private fun applyFilter() {
        adapter.items = visibleEntries()
        updateBar()
        if (status.text.startsWith("Couldn't") && status.isVisible) return
        if (all.isNotEmpty() && adapter.items.isEmpty()) {
            status.text = "Nothing matches “${filter.text}”."
            status.isVisible = true
        } else if (loadJob?.isActive != true) {
            status.isVisible = false
        }
        if (path == LOCAL_RECENT && !historyMode) { showCount("${adapter.items.size} newest audio and video files, newest first"); return }
        if (path == LOCAL_FOLDERS && !historyMode) { showCount("${adapter.items.size} folders with audio or video"); return }
        if (logMode) { showCount("last ${adapter.items.size} played"); return }
        if (bmMode) { showCount("${adapter.items.size} bookmarks"); return }
        if (favMode) { showCount("${adapter.items.size} favourites"); return }
        if (historyMode) {
            showCount("${adapter.items.size} " + if (prefs.historyFolders) "folders played" else "tracks played")
            if (all.isEmpty()) { status.text = "Nothing played yet."; status.isVisible = true }
            return
        }
        updateInfo()
    }

    private fun onEntryClick(e: Entry) {
        if (e.folder != null && e.isDir) {
            // History folder row: open the folder at the track last played there.
            historyMode = false
            favMode = false; bmMode = false; logMode = false
            filter.setText("")
            path = e.folder
            scrollToTrack = History.recent().firstOrNull { it.first.substringBeforeLast('/', "") == e.folder }?.first
            selectScrolledTrack = true
            load()
            return
        }
        if (e.folder != null) {
            // History row: open its folder, then play it from where it was left.
            // A track that was played to the end: carry on with the next one (History and Log rows).
            val sepF = if (e.folder.isEmpty()) "" else "/"
            pendingNext = historyMode && e.bookmark == null && !favMode &&
                (logMode || History.get(e.folder + sepF + e.name)?.done == true)
            if (isHelper(path)) helperReturn = e.folder to path
            historyMode = false
            favMode = false; bmMode = false; logMode = false
            pendingPlay = e.name
            pendingStart = e.bookmark?.pos
            filter.setText("")
            path = e.folder
            load()
            return
        }
        val sep = if (path.isEmpty() || path == LOCAL) "" else "/"
        if (e.isDir) {
            val to = e.target ?: (path + sep + e.name)
            if (isHelper(path)) helperReturn = to to path
            openFolder(to)
            return
        }
        if (e.isVideo) {
            if (dav == null && !isLocal(path)) return
            // Full screen, in its own player; from a bookmark or the log it starts there, else where it was left.
            val at = pendingStart
            pendingStart = null
            VideoActivity.start(this, path + sep + e.name, prettyName(e.name), at)
            return
        }
        if (!e.isAudio) { showDetails(e); return }
        val d = dav
        if (d == null && !isLocal(path)) return
        val c = controller ?: run { toastStatus("Player not ready yet, try again."); return }
        // Queue = the audio files currently shown, in the order shown, starting from the tapped one.
        val queue = adapter.items.filter { it.isAudio }
        val folderName = if (path.isEmpty()) "Nextcloud" else path.substringAfterLast('/')
        val items = queue.map {
            MediaItem.Builder()
                .setUri(Downloads.localFile(path + sep + it.name)?.let { f -> android.net.Uri.fromFile(f) }
                    ?: android.net.Uri.parse(d!!.url(path + sep + it.name)))
                .setMediaId(path + sep + it.name)
                .setMediaMetadata(MediaMetadata.Builder()
                    .setTitle(shortName(prettyName(it.name), adapter.prefix))
                    .setArtist(if (adapter.prefix.isEmpty()) folderName else prefixLabel(adapter.prefix))
                    .build())
                .build()
        }
        // From a bookmark: start there (the player service asks History too, when the track changes).
        pendingStart?.let { History.startNextAt(path + sep + e.name, it) }
        pendingStart = null
        // A video open (full screen, small window or sound only) is closed first, so the audio player is in control.
        PlaybackService.instance?.stopVideo()
        c.setMediaItems(items, queue.indexOf(e), History.resumePos(path + sep + e.name))
        c.setPlaybackSpeed(prefs.speed)
        c.prepare()
        c.play()
        Downloads.requestFolder(path)
    }

    /**
     * A short tap opens folders but only selects tracks, so a stray touch never starts playback.
     * Tracks play from the long-press menu.
     */
    private fun onRowTap(e: Entry) {
        if (e.isDir) { onEntryClick(e); return }
        if (!e.isMedia) { showDetails(e); return }
        val id = fullId(e)
        adapter.selected = if (adapter.selected == id) null else id
        if (adapter.selected != null && prefs.tapHints < 3) {
            prefs.tapHints = prefs.tapHints + 1
            toastStatus("Long-press a track or video to play it")
        }
    }

    /** Full path of a row: what history, downloads and favourites are keyed on. */
    private fun fullId(e: Entry): String = when {
        e.target != null -> e.target
        e.folder != null -> if (e.isDir) e.folder else "${e.folder}/${e.name}"
        path.isEmpty() || path == LOCAL -> e.name
        else -> "$path/${e.name}"
    }

    /** Long-press menu for a row. */
    private fun showDetails(e: Entry) {
        val id = fullId(e)
        val acts = ArrayList<Pair<String, () -> Unit>>()
        if (e.isDir) acts += "📂  Open" to { onEntryClick(e) }
        else if (e.isMedia) acts += "▶  Play" to { onEntryClick(e) }
        // A file listed away from its folder (Recently added, History, search hits): go to the folder, without playing.
        if (!e.isDir && e.folder != null) acts += "📂  Open its folder" to {
            if (isHelper(path)) helperReturn = e.folder to path
            historyMode = false; favMode = false; bmMode = false; logMode = false
            filter.setText("")
            path = e.folder
            scrollToTrack = id
            selectScrolledTrack = true
            load()
        }
        if ((e.isDir || e.isMedia) && !isHelper(id)) {
            val fav = Favourites.has(id)
            acts += (if (fav) "💔  Remove from favourites" else "♥  Add to favourites") to {
                val added = Favourites.toggle(id)
                toastStatus(if (added) "Added to favourites" else "Removed from favourites")
                if (favMode) showFavourites() else adapter.notifyDataSetChanged()
            }
        }
        e.bookmark?.let { b ->
            acts += "✏  Edit bookmark text" to { bookmarkDialog("Edit bookmark", b.text) { t -> Bookmarks.edit(b.at, t); showBookmarks() } }
            acts += "🗑  Delete bookmark" to {
                AlertDialog.Builder(this).setMessage("Delete this bookmark?\n\n${b.text}")
                    .setPositiveButton("Delete") { _, _ -> Bookmarks.remove(b.at); showBookmarks() }
                    .setNegativeButton("Cancel", null).show()
            }
        }
        if (e.isDir && !historyMode && !isLocal(id))
            acts += "⬇  Save to phone" to { Downloads.requestFolder(id, force = true) }
        acts += "ℹ  Details" to {
            val msg = buildString {
                append(e.name)
                append("\n\nFolder: /").append(if (e.isDir) id.substringBeforeLast('/', "") else id.substringBeforeLast('/', ""))
                if (!e.isDir && e.size > 0) append("\nSize: ").append(formatSize(e.size))
                if (e.modified > 0) append("\nModified: ").append(DateFormat.getDateTimeInstance().format(Date(e.modified)))
            }
            AlertDialog.Builder(this).setTitle(if (e.isDir) prettyFolder(e.name) else prettyName(e.name))
                .setMessage(msg).setPositiveButton("OK", null).show()
        }
        AlertDialog.Builder(this)
            .setTitle(if (e.isDir) prettyFolder(e.name) else prettyName(e.name))
            .setItems(acts.map { it.first }.toTypedArray()) { _, i -> acts[i].second() }
            .setNegativeButton("Close", null)
            .show()
    }

    /** 1.0×, 1.25×, 0.9×, 2.0× */
    private fun speedLabel(v: Float) = "%.2f".format(java.util.Locale.US, v).trimEnd('0').let { if (it.endsWith(".")) it + "0" else it } + "×"

    private fun chooseSpeed() {
        val speeds = floatArrayOf(0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f)
        val labels = speeds.map { speedLabel(it) + if (it == 1f) " (normal)" else "" }
        AlertDialog.Builder(this)
            .setTitle("Playback speed")
            .setSingleChoiceItems(labels.toTypedArray(), speeds.indexOfFirst { it == prefs.speed }) { d, i ->
                prefs.speed = speeds[i]
                controller?.setPlaybackSpeed(speeds[i])
                updateBar()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseSleep() {
        val mins = intArrayOf(5, 10, 15, 30, 45, 60, 90)
        val labels = mins.map { "$it minutes" } + "End of this track" + "Off"
        AlertDialog.Builder(this)
            .setTitle("Sleep timer")
            .setItems(labels.toTypedArray()) { _, i ->
                when {
                    i < mins.size -> SleepTimer.startMinutes(mins[i])
                    i == mins.size -> SleepTimer.startEndOfTrack()
                    else -> SleepTimer.cancel()
                }
                updateBar()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toastStatus(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()

    // --- player bar ---

    private fun updateBar() {
        val c = controller
        val item = c?.currentMediaItem
        bar.isVisible = item != null
        findViewById<View>(R.id.divBar).isVisible = item != null
        adapter.playingInBar = item != null
        if (c == null || item == null) {
            // Nothing loaded in the player: highlight the last track played instead.
            val last = prefs.lastTrack
            adapter.playing = if (last.substringBeforeLast('/', "") == path) last.substringAfterLast('/') else null
            return
        }
        // While a video is open the bar shows and controls it, but the widget/car resume keeps the last audio track.
        if (item.mediaId != prefs.lastTrack && !isVideoId(item.mediaId)) prefs.lastTrack = item.mediaId
        barTitle.text = item.mediaMetadata.title ?: item.mediaId
        barSub.text = item.mediaMetadata.artist
        speedBtn.text = "Speed " + speedLabel(c.playbackParameters.speed)
        sleepBtn.text = SleepTimer.label()
        play.setIconResource(if (c.playWhenReady) R.drawable.ic_pause else R.drawable.ic_play)
        val dur = c.duration
        val pos = c.currentPosition
        if (!dragging) {
            seek.max = if (dur > 0) (dur / 1000).toInt() else 0
            seek.progress = (pos / 1000).toInt()
            time.text = "${formatTime(pos)} / ${formatTime(if (dur > 0) dur else -1)}" +
                if (c.mediaItemCount > 1) "    (${c.currentMediaItemIndex + 1} of ${c.mediaItemCount})" else ""
        }
        val id = item.mediaId
        val state = id + c.playWhenReady
        if (state != lastBarState) { lastBarState = state; adapter.notifyDataSetChanged() }
        adapter.playing = if (id.substringBeforeLast('/', "") == path) id.substringAfterLast('/') else null
        if (id != lastPlayingId) {
            // A new track started (e.g. the next one in the folder): bring it to the middle of the list
            // and drop the pink tap highlight, which no longer marks anything useful.
            val first = lastPlayingId == null
            lastPlayingId = id
            if (!first) {
                adapter.selected = null
                centerPlaying(id)
            }
        }
    }

    private var lastPlayingId: String? = null

    /** Scrolls the track list so the playing track sits in the middle (if it is in the folder on screen). */
    private fun centerPlaying(id: String) {
        if (historyMode || id.substringBeforeLast('/', "") != path) return
        val idx = adapter.items.indexOfFirst { !it.isDir && it.folder == null && it.name == id.substringAfterLast('/') }
        if (idx < 0) return
        list.post {
            val row = list.getChildAt(0)?.height ?: 0
            (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(idx, (list.height - row) / 2)
        }
    }

    /** Tap the title in the player bar to go to the folder of the playing file. */
    private fun jumpToPlaying() {
        val id = controller?.currentMediaItem?.mediaId ?: return
        val folder = id.substringBeforeLast('/', "")
        if (folder != path) openFolder(folder)
        else adapter.items.indexOfFirst { it.name == id.substringAfterLast('/') }.takeIf { it >= 0 }?.let { list.scrollToPosition(it) }
    }

    // --- offline storage ---

    private fun showStorage() {
        lifecycleScope.launch {
            val folders = withContext(Dispatchers.IO) { Downloads.folders() }
            val vol = Downloads.currentVolume()
            val used = folders.sumOf { it.second }
            val pad = (16 * resources.displayMetrics.density).toInt()
            val box = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
            box.addView(TextView(this@MainActivity).apply {
                text = "Saving to: ${Downloads.volumeName(vol)} (${formatSize(vol.usableSpace)} free)\n" +
                    "Saved: ${folders.size} folders, ${formatSize(used)}"
                textSize = 15f
            })
            fun check(label: String, value: Boolean, set: (Boolean) -> Unit) = box.addView(
                android.widget.CheckBox(this@MainActivity).apply {
                    text = label; isChecked = value; setOnCheckedChangeListener { _, b -> set(b) }
                })
            check("When I play a track, save its whole folder to the phone", prefs.autoDownload) { prefs.autoDownload = it }
            check("Only download on Wi-Fi", prefs.wifiOnly) { prefs.wifiOnly = it }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Offline storage")
                .setView(box)
                .setPositiveButton("Saved folders…") { _, _ -> showSavedFolders() }
                .setNeutralButton("Change location…") { _, _ -> chooseVolume() }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun chooseVolume() {
        val vols = Downloads.volumes()
        val names = vols.map { "${Downloads.volumeName(it)} — ${formatSize(it.usableSpace)} free" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Save new downloads to")
            .setSingleChoiceItems(names, vols.indexOf(Downloads.currentVolume())) { d, i ->
                prefs.storageIndex = i
                d.dismiss()
                toastStatus("New downloads go to ${Downloads.volumeName(vols[i])}. Files already saved stay where they are.")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Last time any track in the folder was played (0 = never). */
    private fun lastPlayed(folder: String) =
        History.recent().firstOrNull { it.first.substringBeforeLast('/', "") == folder }?.second?.at ?: 0L

    private fun showSavedFolders() {
        lifecycleScope.launch {
            // Least recently played first: those are the ones to delete.
            val folders = withContext(Dispatchers.IO) { Downloads.folders() }
                .map { Triple(it.first, it.second, lastPlayed(it.first)) }
                .sortedBy { it.third }
            if (folders.isEmpty()) { toastStatus("Nothing saved on the phone yet."); return@launch }
            val df = DateFormat.getDateInstance(DateFormat.MEDIUM)
            val labels = folders.map { (p, size, at) ->
                prettyFolder(p.substringAfterLast('/').ifEmpty { "Nextcloud" }) + "\n" + formatSize(size) + "  ·  " +
                    (if (at > 0) "played " + df.format(Date(at)) else "not played")
            }.toTypedArray()
            val monthAgo = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
            val old = folders.filter { it.third < monthAgo }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Saved folders (tap to delete)")
                .setItems(labels) { _, i ->
                    val (p, size, _) = folders[i]
                    confirmDelete("Delete the saved copy of “${prettyFolder(p.substringAfterLast('/'))}” (${formatSize(size)})?\nIt stays on Nextcloud.", listOf(p))
                }
                .apply {
                    if (old.isNotEmpty()) setNeutralButton("Delete not played for 30 days") { _, _ ->
                        confirmDelete("Delete ${old.size} saved folders not played for 30 days (${formatSize(old.sumOf { it.second })})?\nThey stay on Nextcloud.",
                            old.map { it.first })
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun confirmDelete(msg: String, paths: List<String>) {
        AlertDialog.Builder(this)
            .setMessage(msg)
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { paths.forEach { Downloads.deleteFolder(it) } }
                    adapter.notifyDataSetChanged()
                    toastStatus("Deleted.")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --- help / about / updates ---

    private fun openUrl(url: String) {
        runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
            .onFailure { toastStatus("No browser found") }
    }

    private fun showAbout() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val tv = TextView(this).apply {
            text = "Nextcloud Player\n\n" +
                "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})\n" +
                "Built ${BuildConfig.BUILD_TIME}\n\n" +
                "Source code, downloads and help:\n${Updater.REPO_URL}"
            textSize = 15f
            setPadding(pad, pad / 2, pad, 0)
            android.text.util.Linkify.addLinks(this, android.text.util.Linkify.WEB_URLS)
        }
        AlertDialog.Builder(this)
            .setTitle("About")
            .setView(tv)
            .setPositiveButton("Check for new version") { _, _ -> checkForUpdate() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun checkForUpdate() {
        toastStatus("Checking GitHub…")
        lifecycleScope.launch {
            val r = try { withContext(Dispatchers.IO) { Updater.latest() } } catch (e: Exception) {
                AlertDialog.Builder(this@MainActivity).setTitle("Check for new version")
                    .setMessage("Couldn't reach GitHub.\n${e.message}").setPositiveButton("OK", null).show()
                return@launch
            }
            val current = BuildConfig.VERSION_NAME
            if (!Updater.newer(r.version, current)) {
                AlertDialog.Builder(this@MainActivity).setTitle("Up to date")
                    .setMessage("You have the latest version ($current).").setPositiveButton("OK", null).show()
                return@launch
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Version ${r.version} is available")
                .setMessage("You have $current. Published ${r.published}.\n\n${r.notes}".trim())
                .setPositiveButton("Install update") { _, _ ->
                    if (r.apkUrl == null) openUrl("${Updater.REPO_URL}/releases/latest") else installUpdate(r.apkUrl)
                }
                .setNeutralButton("Open download page") { _, _ -> openUrl("${Updater.REPO_URL}/releases/latest") }
                .setNegativeButton("Later", null)
                .show()
        }
    }

    private fun installUpdate(url: String) {
        if (!packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setMessage("Android needs your permission for Nextcloud Player to install updates.\n\n" +
                    "Turn on “Allow from this source” on the next screen, come back, and tap Install update again.")
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        status.text = "Downloading update…"
        status.isVisible = true
        lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    Updater.download(this@MainActivity, url) { pct ->
                        runOnUiThread { status.text = "Downloading update… $pct%" }
                    }
                }
                status.isVisible = false
                Updater.install(this@MainActivity, apk)
            } catch (e: Exception) {
                status.text = "Update download failed: ${e.message}"
            }
        }
    }

    // --- account ---

    private fun showAccount() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        fun field(hint: String, value: String, type: Int) = EditText(this).apply {
            this.hint = hint; setText(value); inputType = type; isSingleLine = true; box.addView(this)
        }
        box.addView(TextView(this).apply {
            text = "Use a Nextcloud app password, not your main password:\nNextcloud web → Settings → Security → Create new app password."
        })
        val server = field("Server, e.g. https://cloud.example.com", prefs.server, InputType.TYPE_TEXT_VARIATION_URI)
        val user = field("User name", prefs.user, InputType.TYPE_CLASS_TEXT)
        val pass = field(if (prefs.configured) "App password (leave blank to keep)" else "App password", "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        AlertDialog.Builder(this)
            .setTitle("Nextcloud account")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                prefs.server = server.text.toString().trim().trimEnd('/')
                prefs.user = user.text.toString().trim()
                if (pass.text.isNotEmpty()) prefs.pass = pass.text.toString()
                if (prefs.configured) connect() else showAccount()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
