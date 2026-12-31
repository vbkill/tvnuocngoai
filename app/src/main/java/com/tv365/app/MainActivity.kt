package com.tv365.app

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private val M3U_SOURCES = listOf(
            "https://raw.githubusercontent.com/vietng228/m3u/main/m3u.m3u",
            "https://raw.githubusercontent.com/khanh71/All-In-One-IPTV/main/http-iptv.m3u"
        )
        private val INTL_SOURCES = listOf(
            "https://iptv-org.github.io/iptv/categories/movies.m3u" to "Quốc tế - Phim",
            "https://iptv-org.github.io/iptv/categories/documentary.m3u" to "Quốc tế - Tài liệu",
            "https://iptv-org.github.io/iptv/categories/news.m3u" to "Quốc tế - Tin tức",
            "https://iptv-org.github.io/iptv/categories/kids.m3u" to "Quốc tế - Thiếu nhi",
            "https://iptv-org.github.io/iptv/categories/entertainment.m3u" to "Quốc tế - Giải trí"
        )
        private const val MAX_INTL_PER_CATEGORY = 60
        private const val PREFS_NAME = "tv365_prefs"
        private const val KEY_FAVS = "fav_names"
        private const val KEY_LAST_NAME = "last_name"
        private const val KEY_SUBTITLES_ENABLED = "subtitles_enabled"
        private const val FAV_GROUP = "★ Yêu thích"
        private const val ALL_GROUP = "Tất cả kênh"
    }

    private enum class PanelState { NONE, GROUPS, CHANNELS, EPG }

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var panelGroups: LinearLayout
    private lateinit var panelChannels: LinearLayout
    private lateinit var panelEpg: LinearLayout
    private lateinit var osdBar: LinearLayout
    private lateinit var osdLogo: ImageView
    private lateinit var osdTitle: TextView
    private lateinit var osdNow: TextView
    private lateinit var tvChannelHeader: TextView
    private lateinit var tvEpgHeader: TextView
    private lateinit var btnToggleFavorite: Button
    private lateinit var btnToggleSubtitle: Button
    private lateinit var progressBar: ProgressBar

    private lateinit var rvGroups: RecyclerView
    private lateinit var rvChannels: RecyclerView
    private lateinit var rvEpg: RecyclerView

    private lateinit var groupAdapter: GroupAdapter
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var epgAdapter: EpgAdapter

    private val client = OkHttpClient()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable { osdBar.visibility = View.GONE }

    private var allChannels = listOf<Channel>()
    private var visibleChannels = listOf<Channel>()
    private var epgMap = mapOf<String, List<EpgProgram>>()
    private var currentGroup = ALL_GROUP
    private var currentIndex = 0
    private var currentSourceAttempt = 0
    private var panelState = PanelState.NONE
    private val favorites = mutableSetOf<String>()
    private var pendingVoiceQuery: String? = null
    private var isLaunchingInternalIntent = false
    private var subtitlesEnabled = true

    private val voiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrEmpty()) {
                openChannelByVoice(spoken)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        loadPrefs()
        bindViews()
        setupPlayer()
        setupLists()
        extractVoiceIntent(intent)
        loadPlaylist()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractVoiceIntent(intent)
        pendingVoiceQuery?.let { q ->
            if (allChannels.isNotEmpty()) {
                openChannelByVoice(q)
                pendingVoiceQuery = null
            }
        }
    }

    private fun extractVoiceIntent(intent: Intent?) {
        if (intent == null) return
        val query = when (intent.action) {
            Intent.ACTION_SEARCH,
            "com.google.android.gms.actions.SEARCH_ACTION",
            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH ->
                intent.getStringExtra(SearchManager.QUERY)
                    ?: intent.getStringExtra(MediaStore.EXTRA_MEDIA_TITLE)
                    ?: intent.getStringExtra(RecognizerIntent.EXTRA_PROMPT)
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.data?.lastPathSegment
                ?: intent.data?.getQueryParameter("channel")
                ?: intent.data?.getQueryParameter("q")
            else -> null
        }?.trim()

        if (!query.isNullOrEmpty()) {
            if (allChannels.isNotEmpty()) {
                openChannelByVoice(query)
            } else {
                pendingVoiceQuery = query
            }
        }
    }

    private fun favKey(ch: Channel) = ch.name.lowercase(Locale.ROOT).trim()

    private fun loadPrefs() {
        val sp = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        favorites.clear()
        favorites.addAll(sp.getStringSet(KEY_FAVS, emptySet()) ?: emptySet())
        subtitlesEnabled = sp.getBoolean(KEY_SUBTITLES_ENABLED, true)
    }

    private fun saveFavs() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_FAVS, favorites.toSet()).apply()
    }

    private fun toggleFavorite(ch: Channel) {
        val k = favKey(ch)
        if (favorites.contains(k)) {
            favorites.remove(k)
            Toast.makeText(this, "Đã bỏ yêu thích: ${ch.name}", Toast.LENGTH_SHORT).show()
        } else {
            favorites.add(k)
            Toast.makeText(this, "Đã thêm yêu thích: ${ch.name}", Toast.LENGTH_SHORT).show()
        }
        saveFavs()
        filterChannelsByGroup(currentGroup)
        channelAdapter.notifyDataSetChanged()
        allChannels.getOrNull(currentIndex)?.let { current ->
            if (favKey(current) == k) {
                updateFavoriteButton(current)
                updateOsdText(current)
            }
        }
    }

    private fun updateFavoriteButton(ch: Channel) {
        if (favorites.contains(favKey(ch))) {
            btnToggleFavorite.text = "★ Bỏ khỏi Yêu thích"
            btnToggleFavorite.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#B45309"))
        } else {
            btnToggleFavorite.text = "☆ Thêm vào Yêu thích"
            btnToggleFavorite.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
        }
    }

    private fun applySubtitlePreference() {
        val exo = player ?: return
        val params = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesEnabled)
            .setPreferredTextLanguages("vi", "en")
            .build()
        exo.trackSelectionParameters = params
    }

    private fun updateSubtitleButton() {
        if (subtitlesEnabled) {
            btnToggleSubtitle.text = "💬 Phụ đề: BẬT (ưu tiên Việt)"
            btnToggleSubtitle.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#0F766E"))
        } else {
            btnToggleSubtitle.text = "💬 Phụ đề: TẮT"
            btnToggleSubtitle.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#334155"))
        }
    }

    private fun toggleSubtitle() {
        subtitlesEnabled = !subtitlesEnabled
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SUBTITLES_ENABLED, subtitlesEnabled).apply()
        applySubtitlePreference()
        updateSubtitleButton()
        val msg = if (subtitlesEnabled) "Đã bật phụ đề (ưu tiên tiếng Việt nếu kênh hỗ trợ)" else "Đã tắt phụ đề"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun bindViews() {
        playerView = findViewById(R.id.playerView)
        panelGroups = findViewById(R.id.panelGroups)
        panelChannels = findViewById(R.id.panelChannels)
        panelEpg = findViewById(R.id.panelEpg)
        osdBar = findViewById(R.id.osdBar)
        osdLogo = findViewById(R.id.osdLogo)
        osdTitle = findViewById(R.id.osdTitle)
        osdNow = findViewById(R.id.osdNow)
        tvChannelHeader = findViewById(R.id.tvChannelHeader)
        tvEpgHeader = findViewById(R.id.tvEpgHeader)
        btnToggleFavorite = findViewById(R.id.btnToggleFavorite)
        btnToggleSubtitle = findViewById(R.id.btnToggleSubtitle)
        progressBar = findViewById(R.id.progressBar)
        rvGroups = findViewById(R.id.rvGroups)
        rvChannels = findViewById(R.id.rvChannels)
        rvEpg = findViewById(R.id.rvEpg)

        btnToggleFavorite.setOnClickListener {
            allChannels.getOrNull(currentIndex)?.let { toggleFavorite(it) }
        }
        btnToggleSubtitle.setOnClickListener { toggleSubtitle() }
        updateSubtitleButton()
        findViewById<Button>(R.id.btnVoice).setOnClickListener { startVoiceSearch() }
        findViewById<Button>(R.id.btnSetDefault).setOnClickListener { openDefaultHomeSettings() }
    }

    private fun setupPlayer() {
        player = ExoPlayer.Builder(this).build().also { exo ->
            playerView.player = exo
            applySubtitlePreference()
            exo.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    val ch = allChannels.getOrNull(currentIndex) ?: return
                    val candidates = listOf(ch.url) + ch.backupUrls
                    val nextAttempt = currentSourceAttempt + 1
                    if (nextAttempt < candidates.size) {
                        currentSourceAttempt = nextAttempt
                        val nextUrl = candidates[nextAttempt]
                        Toast.makeText(
                            this@MainActivity,
                            "Nguồn lỗi, đang thử dự phòng ($nextAttempt) cho ${ch.name}...",
                            Toast.LENGTH_SHORT
                        ).show()
                        exo.setMediaItem(MediaItem.fromUri(nextUrl))
                        exo.prepare()
                        exo.playWhenReady = true
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            "Không phát được ${ch.name} (có thể bị khóa DRM/ClearKey)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            })
        }
    }

    private fun setupLists() {
        groupAdapter = GroupAdapter { groupName ->
            currentGroup = groupName
            filterChannelsByGroup(groupName)
            setPanelState(PanelState.CHANNELS)
        }
        rvGroups.layoutManager = LinearLayoutManager(this)
        rvGroups.adapter = groupAdapter

        channelAdapter = ChannelAdapter(
            getNowProg = { ch -> getCurrentProgram(ch)?.title ?: ch.group },
            isFav = { ch -> favorites.contains(favKey(ch)) },
            onClick = { ch ->
                val idx = allChannels.indexOfFirst { favKey(it) == favKey(ch) }
                if (idx >= 0) currentIndex = idx
                playChannel(ch)
                setPanelState(PanelState.NONE)
            },
            onLongClick = { ch -> toggleFavorite(ch) }
        )
        rvChannels.layoutManager = LinearLayoutManager(this)
        rvChannels.adapter = channelAdapter

        epgAdapter = EpgAdapter()
        rvEpg.layoutManager = LinearLayoutManager(this)
        rvEpg.adapter = epgAdapter
    }

    private fun loadPlaylist() {
        progressBar.visibility = View.VISIBLE
        CoroutineScope(Dispatchers.IO).launch {
            try {
                var merged = listOf<Channel>()
                var epgUrl = "https://epg.io.vn/epg.xml"

                for ((index, url) in M3U_SOURCES.withIndex()) {
                    try {
                        val req = Request.Builder().url(url).build()
                        val text = client.newCall(req).execute().use { it.body?.string() ?: "" }
                        val (channels, parsedEpg) = Parsers.parseM3U(text)
                        if (parsedEpg.isNotEmpty()) epgUrl = parsedEpg
                        merged = if (index == 0) channels else Parsers.mergePlaylists(merged, channels)
                    } catch (_: Exception) {
                    }
                }

                for ((url, groupName) in INTL_SOURCES) {
                    try {
                        val req = Request.Builder().url(url).build()
                        val text = client.newCall(req).execute().use { it.body?.string() ?: "" }
                        val (channels, _) = Parsers.parseM3U(
                            text = text,
                            groupOverride = groupName,
                            maxChannels = MAX_INTL_PER_CATEGORY
                        )
                        merged = Parsers.mergePlaylists(merged, channels)
                    } catch (_: Exception) {
                    }
                }

                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    allChannels = merged
                    visibleChannels = merged
                    val groups = mutableListOf(FAV_GROUP, ALL_GROUP)
                    val otherGroups = merged.map { it.group }.distinct().sortedBy {
                        when {
                            it == "HTV" -> "0_HTV"
                            it.startsWith("Quốc tế") -> "2_$it"
                            else -> "1_$it"
                        }
                    }
                    groups.addAll(otherGroups)
                    groupAdapter.submit(groups)
                    channelAdapter.submit(visibleChannels)

                    val pendingQ = pendingVoiceQuery
                    if (!pendingQ.isNullOrEmpty()) {
                        pendingVoiceQuery = null
                        openChannelByVoice(pendingQ)
                    } else if (merged.isNotEmpty()) {
                        val lastName = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .getString(KEY_LAST_NAME, null)
                        val startIdx = merged.indexOfFirst { favKey(it) == lastName }.takeIf { it >= 0 } ?: 0
                        currentIndex = startIdx
                        playChannel(merged[currentIndex])
                    }
                }

                val epgReq = Request.Builder().url(epgUrl).build()
                val epgXml = client.newCall(epgReq).execute().use { it.body?.string() ?: "" }
                if (epgXml.isNotEmpty()) {
                    val parsed = Parsers.parseEPG(epgXml)
                    withContext(Dispatchers.Main) {
                        epgMap = parsed
                        channelAdapter.notifyDataSetChanged()
                        if (allChannels.isNotEmpty()) {
                            updateOsdText(allChannels[currentIndex])
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    Toast.makeText(this@MainActivity, "Lỗi tải danh sách kênh: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun filterChannelsByGroup(group: String) {
        visibleChannels = when (group) {
            FAV_GROUP -> allChannels.filter { favorites.contains(favKey(it)) }
            ALL_GROUP -> allChannels
            else -> allChannels.filter { it.group == group }
        }
        tvChannelHeader.text = "$group (${visibleChannels.size})"
        channelAdapter.submit(visibleChannels)
    }

    private fun getCurrentProgram(ch: Channel): EpgProgram? {
        val key = ch.tvgId.lowercase()
        val list = epgMap[key] ?: return null
        val now = System.currentTimeMillis()
        return list.firstOrNull { it.startMs <= now && it.stopMs > now }
    }

    private fun playChannel(ch: Channel) {
        currentSourceAttempt = 0
        player?.setMediaItem(MediaItem.fromUri(ch.url))
        player?.prepare()
        player?.playWhenReady = true
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_LAST_NAME, favKey(ch)).apply()
        showOsd(ch)
    }

    private fun updateOsdText(ch: Channel) {
        val star = if (favorites.contains(favKey(ch))) " ★" else ""
        osdTitle.text = "${currentIndex + 1}. ${ch.name}$star"
        val nowProg = getCurrentProgram(ch)
        osdNow.text = nowProg?.let { "Đang phát: ${it.title}" } ?: ch.group
        if (ch.logo.isNotEmpty()) osdLogo.load(ch.logo) else osdLogo.setImageResource(R.mipmap.ic_launcher)
    }

    private fun showOsd(ch: Channel) {
        updateOsdText(ch)
        osdBar.visibility = View.VISIBLE
        uiHandler.removeCallbacks(hideOsdRunnable)
        uiHandler.postDelayed(hideOsdRunnable, 4500)
    }

    private fun showEpgForCurrent() {
        if (allChannels.isEmpty()) return
        val ch = allChannels[currentIndex]
        updateFavoriteButton(ch)
        updateSubtitleButton()
        tvEpgHeader.text = "Lịch phát sóng: ${ch.name}"
        val key = ch.tvgId.lowercase()
        val now = System.currentTimeMillis()
        val upcoming = (epgMap[key] ?: emptyList()).filter { it.stopMs > now }.take(20)
        epgAdapter.submit(upcoming)
        setPanelState(PanelState.EPG)
    }

    private fun setPanelState(state: PanelState) {
        panelState = state
        panelGroups.visibility = if (state == PanelState.GROUPS) View.VISIBLE else View.GONE
        panelChannels.visibility = if (state == PanelState.CHANNELS) View.VISIBLE else View.GONE
        panelEpg.visibility = if (state == PanelState.EPG) View.VISIBLE else View.GONE
        when (state) {
            PanelState.GROUPS -> rvGroups.requestFocus()
            PanelState.CHANNELS -> rvChannels.requestFocus()
            PanelState.EPG -> btnToggleFavorite.requestFocus()
            PanelState.NONE -> Unit
        }
    }

    private fun startVoiceSearch() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Nói tên kênh bạn muốn mở (ví dụ: HTV7, VTV1...)")
            }
            isLaunchingInternalIntent = true
            voiceLauncher.launch(intent)
        } catch (_: Exception) {
            isLaunchingInternalIntent = false
            Toast.makeText(this, "Thiết bị không hỗ trợ tìm kiếm giọng nói", Toast.LENGTH_SHORT).show()
        }
    }

    private fun normalizeVoiceText(raw: String): String {
        var s = raw.lowercase(Locale.ROOT)
        val phrases = listOf(
            "chuyển sang kênh", "mở kênh", "xem kênh", "chuyển kênh", "bật kênh", "tìm kênh",
            "trên tv365", "bằng tv365", "tv365", "trên tv 365", "tv 365",
            "trên tv box iptv", "bằng tv box iptv", "tv box iptv", "kênh"
        )
        for (p in phrases) s = s.replace(p, " ")
        val digits = mapOf(
            "không" to "0", "một" to "1", "mốt" to "1", "hai" to "2", "ba" to "3",
            "bốn" to "4", "tư" to "4", "năm" to "5", "sáu" to "6", "bảy" to "7",
            "tám" to "8", "chín" to "9"
        )
        for ((w, d) in digits) s = s.replace(Regex("\\b$w\\b"), d)
        return s.replace(Regex("[^\\p{L}\\p{Nd} ]+"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun openChannelByVoice(query: String) {
        val q = normalizeVoiceText(query)
        val qCompact = q.replace(" ", "")
        if (qCompact.isEmpty()) {
            Toast.makeText(this, "Không nghe rõ tên kênh", Toast.LENGTH_SHORT).show()
            return
        }
        val idx = allChannels.indexOfFirst { normalizeVoiceText(it.name) == q }
            .takeIf { it >= 0 }
            ?: allChannels.indexOfFirst { normalizeVoiceText(it.name).replace(" ", "") == qCompact }
                .takeIf { it >= 0 }
            ?: allChannels.indexOfFirst { normalizeVoiceText(it.name).contains(q) }
                .takeIf { it >= 0 }
            ?: allChannels.indexOfFirst { normalizeVoiceText(it.name).replace(" ", "").contains(qCompact) }
        if (idx >= 0) {
            currentIndex = idx
            playChannel(allChannels[idx])
            setPanelState(PanelState.NONE)
            Toast.makeText(this, "Đang mở: ${allChannels[idx].name}", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Không tìm thấy kênh: $q", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openDefaultHomeSettings() {
        try {
            isLaunchingInternalIntent = true
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: Exception) {
            isLaunchingInternalIntent = false
            Toast.makeText(this, "Vào Cài đặt → Ứng dụng mặc định → Màn hình chính để chọn TV365", Toast.LENGTH_LONG).show()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_MEDIA_RECORD -> {
                startVoiceSearch()
                return true
            }
            KeyEvent.KEYCODE_BOOKMARK, KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_MENU -> {
                allChannels.getOrNull(currentIndex)?.let {
                    toggleFavorite(it)
                    showOsd(it)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                when (panelState) {
                    PanelState.NONE -> {
                        setPanelState(PanelState.GROUPS)
                        return true
                    }
                    PanelState.GROUPS -> {
                        filterChannelsByGroup(currentGroup)
                        setPanelState(PanelState.CHANNELS)
                        return true
                    }
                    PanelState.EPG -> {
                        setPanelState(PanelState.NONE)
                        return true
                    }
                    PanelState.CHANNELS -> {
                        setPanelState(PanelState.GROUPS)
                        return true
                    }
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                when (panelState) {
                    PanelState.NONE -> {
                        showEpgForCurrent()
                        return true
                    }
                    PanelState.GROUPS, PanelState.CHANNELS -> {
                        setPanelState(PanelState.NONE)
                        return true
                    }
                    PanelState.EPG -> return true
                }
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (panelState == PanelState.NONE && allChannels.isNotEmpty()) {
                    currentIndex = (currentIndex - 1 + allChannels.size) % allChannels.size
                    playChannel(allChannels[currentIndex])
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (panelState == PanelState.NONE && allChannels.isNotEmpty()) {
                    currentIndex = (currentIndex + 1) % allChannels.size
                    playChannel(allChannels[currentIndex])
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (panelState == PanelState.NONE) {
                    startVoiceSearch()
                    return true
                }
            }
            KeyEvent.KEYCODE_BACK -> {
                if (panelState != PanelState.NONE) {
                    setPanelState(PanelState.NONE)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun releasePlayerCompletely() {
        uiHandler.removeCallbacks(hideOsdRunnable)
        player?.stop()
        player?.release()
        player = null
    }

    override fun onResume() {
        super.onResume()
        isLaunchingInternalIntent = false
        player?.playWhenReady = true
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isLaunchingInternalIntent) {
            releasePlayerCompletely()
            finishAndRemoveTask()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) {
            player?.pause()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayerCompletely()
    }
}
