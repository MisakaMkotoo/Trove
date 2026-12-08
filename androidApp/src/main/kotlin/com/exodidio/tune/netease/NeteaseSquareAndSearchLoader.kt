package com.exodidio.tune.netease

import android.content.Context
import android.util.Log
import com.exodidio.tune.sync.LibrarySyncProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

internal object NeteaseSquareAndSearchLoader {
    private val _discoverSquare = MutableStateFlow(DiscoverSquareState())
    val discoverSquare: StateFlow<DiscoverSquareState> = _discoverSquare.asStateFlow()
    private var squarePlaylistsJob: Job? = null
    private var squareHqJob: Job? = null
    private var squareRankingsJob: Job? = null
    private var squareAlbumsJob: Job? = null
    private var squareArtistsJob: Job? = null
    private var squareCatsLoaded = false

    private val _searchHot = MutableStateFlow<List<NeteaseSearchHotItem>>(emptyList())
    val searchHot: StateFlow<List<NeteaseSearchHotItem>> = _searchHot.asStateFlow()
    private val _searchHotLoading = MutableStateFlow(false)
    val searchHotLoading: StateFlow<Boolean> = _searchHotLoading.asStateFlow()
    private var searchHotJob: Job? = null
    @Volatile private var searchHotLoadedAt = 0L

    private val _searchGuess = MutableStateFlow<List<String>>(emptyList())
    val searchGuess: StateFlow<List<String>> = _searchGuess.asStateFlow()
    private val _searchGuessLoading = MutableStateFlow(false)
    val searchGuessLoading: StateFlow<Boolean> = _searchGuessLoading.asStateFlow()
    private var searchGuessJob: Job? = null
    @Volatile private var searchGuessLoadedAt = 0L

    private val _searchSuggestions = MutableStateFlow<List<String>>(emptyList())
    val searchSuggestions: StateFlow<List<String>> = _searchSuggestions.asStateFlow()

    private const val SEARCH_HISTORY_PREFS = "netease_search_prefs"
    private const val KEY_SEARCH_HISTORY = "search_history"
    private val _searchHistory = MutableStateFlow<List<String>>(emptyList())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    fun resetOnLogout() {
        squarePlaylistsJob?.cancel()
        squareHqJob?.cancel()
        squareRankingsJob?.cancel()
        squareAlbumsJob?.cancel()
        squareArtistsJob?.cancel()
        searchHotJob?.cancel()
        searchGuessJob?.cancel()
        searchHotLoadedAt = 0L
        searchGuessLoadedAt = 0L
        squareCatsLoaded = false
        _discoverSquare.value = DiscoverSquareState()
        _searchGuess.value = emptyList()
        _searchSuggestions.value = emptyList()
    }

    suspend fun searchOnline(query: String): Result<OnlineSearchResult> = withContext(Dispatchers.IO) {
        runCatching {
            val app = NeteaseRepository.appContext ?: error("网易云未初始化")
            val cookie = NeteaseRepository.cookie(app)
            coroutineScope {
                val songsJob = async { NeteaseClient.searchSongs(query, limit = 30, cookie = cookie) }
                val playlistsJob = async { NeteaseClient.searchPlaylists(query, limit = 24, cookie = cookie) }
                val artistsJob = async { NeteaseClient.searchArtists(query, limit = 24, cookie = cookie) }
                val albumsJob = async { NeteaseClient.searchAlbums(query, limit = 24, cookie = cookie) }
                val songs = songsJob.await().getOrThrow().map { song ->
                    NeteaseRepository.materializeStreamingTrack(
                        NeteaseEntryRecord(
                            songId = song.songId,
                            title = song.title,
                            artists = song.artists,
                            album = song.album,
                            durationMs = song.durationMs,
                            coverUrl = song.coverUrl,
                            albumId = song.albumId,
                            artistIds = song.artistIds,
                        ),
                    )
                }
                fun artwork(url: String): String? =
                    NeteaseImageStore.cached(app, url)?.absolutePath
                val playlistsResult = playlistsJob.await()
                val artistsResult = artistsJob.await()
                val albumsResult = albumsJob.await()
                val playlists = playlistsResult.getOrDefault(emptyList()).map {
                    OnlinePlaylistInfo(it.id, it.name, it.creator, it.trackCount, it.coverUrl, artwork(it.coverUrl))
                }
                val artists = artistsResult.getOrDefault(emptyList()).map {
                    OnlineArtistInfo(it.id, it.name, it.coverUrl, artwork(it.coverUrl))
                }
                val albums = albumsResult.getOrDefault(emptyList()).map {
                    OnlineAlbumInfo(it.id, it.name, it.artist, it.coverUrl, artwork(it.coverUrl))
                }
                fun Result<*>.sectionError(): String? =
                    exceptionOrNull()?.message?.ifBlank { "请稍后重试" }
                Log.d(
                    "NeteaseRepo",
                    "search q=$query songs=${songs.size} playlists=${playlists.size} artists=${artists.size} albums=${albums.size} " +
                        "err=${listOf(playlistsResult, artistsResult, albumsResult).map { it.exceptionOrNull()?.message }}",
                )
                OnlineSearchResult(
                    songs = songs,
                    playlists = playlists,
                    artists = artists,
                    albums = albums,
                    playlistError = playlistsResult.sectionError(),
                    artistError = artistsResult.sectionError(),
                    albumError = albumsResult.sectionError(),
                )
            }
        }.onFailure { Log.w("NeteaseRepo", "search failed q=$query err=${it.message}") }
    }

    fun ensureOnlineArtwork(url: String, onReady: (String) -> Unit) {
        if (url.isBlank()) return
        val app = NeteaseRepository.appContext ?: return
        NeteaseRepository.ioScope.launch {
            val file = NeteaseImageStore.ensure(app, url, NeteaseRepository.cookie(app)).await() ?: return@launch
            onReady(file.absolutePath)
        }
    }

    // ---- 发现广场 ----

    fun openDiscoverSquare(
        tab: DiscoverSquareTab = DiscoverSquareTab.Playlists,
        category: String? = null,
    ) {
        val nextCat = category?.takeIf(String::isNotBlank) ?: _discoverSquare.value.selectedCategory
        _discoverSquare.update { it.copy(activeTab = tab, selectedCategory = nextCat) }
        ensureSquareTabLoaded(tab, categoryChanged = category != null)
    }

    fun selectSquareTab(tab: DiscoverSquareTab) {
        _discoverSquare.update { it.copy(activeTab = tab) }
        ensureSquareTabLoaded(tab, categoryChanged = false)
    }

    fun selectSquareCategory(category: String) {
        val clean = category.trim().ifBlank { "全部" }
        _discoverSquare.update { it.copy(selectedCategory = clean) }
        when (_discoverSquare.value.activeTab) {
            DiscoverSquareTab.HighQuality -> loadSquareHighQualityPlaylists(clean, force = true)
            else -> loadSquareTopPlaylists(clean, force = true)
        }
    }

    fun selectNewAlbumsArea(area: String) {
        val clean = area.trim().ifBlank { "ALL" }
        _discoverSquare.update { it.copy(newAlbumsArea = clean) }
        loadSquareNewAlbums(clean, force = true)
    }

    private fun ensureSquareTabLoaded(tab: DiscoverSquareTab, categoryChanged: Boolean) {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        if (!squareCatsLoaded) {
            squareCatsLoaded = true
            NeteaseRepository.ioScope.launch {
                NeteaseClient.fetchPlaylistCategories(cookie).onSuccess { catlist ->
                    val ordered = catlist.categories.sortedByDescending { it.hot }
                    val items = listOf(NeteasePlaylistCategory(name = catlist.allCategory, hot = true)) +
                        ordered.filterNot { it.name == catlist.allCategory }.map {
                            NeteasePlaylistCategory(it.name, it.category, it.hot)
                        }
                    _discoverSquare.update { it.copy(categories = items) }
                }
            }
        }
        val state = _discoverSquare.value
        when (tab) {
            DiscoverSquareTab.Playlists -> if (categoryChanged || state.playlists.isEmpty()) {
                loadSquareTopPlaylists(state.selectedCategory, force = categoryChanged)
            }
            DiscoverSquareTab.HighQuality -> if (categoryChanged || state.highQuality.isEmpty()) {
                loadSquareHighQualityPlaylists(state.selectedCategory, force = categoryChanged)
            }
            DiscoverSquareTab.Rankings -> if (state.rankings.isEmpty()) loadSquareRankings()
            DiscoverSquareTab.NewAlbums -> if (state.newAlbums.isEmpty()) loadSquareNewAlbums(state.newAlbumsArea)
            DiscoverSquareTab.TopArtists -> if (state.topArtists.isEmpty()) loadSquareTopArtists()
        }
    }

    fun loadSquareTopPlaylists(category: String = _discoverSquare.value.selectedCategory, force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        if (!force && _discoverSquare.value.playlists.isNotEmpty() && squarePlaylistsJob?.isActive == true) return
        squarePlaylistsJob?.cancel()
        squarePlaylistsJob = NeteaseRepository.ioScope.launch {
            _discoverSquare.update { it.copy(playlistsLoading = true, playlistsError = null) }
            NeteaseClient.fetchTopPlaylists(cat = category, offset = 0, limit = 30, cookie = cookie).fold(
                onSuccess = { page ->
                    val cards = page.playlists.map { p ->
                        DiscoverPlaylist(
                            id = p.id,
                            name = p.name,
                            subtitle = p.description,
                            coverUrl = p.coverUrl,
                            coverPath = NeteaseImageStore.cached(app, p.coverUrl)?.absolutePath,
                            trackCount = p.remoteTrackCount,
                        )
                    }
                    _discoverSquare.update {
                        it.copy(
                            playlists = cards,
                            playlistsLoading = false,
                            playlistsLoadingMore = false,
                            playlistsHasMore = page.hasMore,
                            playlistsError = null,
                        )
                    }
                    fillSquareCovers(app, cookie, cards)
                },
                onFailure = { err ->
                    _discoverSquare.update {
                        it.copy(playlistsLoading = false, playlistsError = err.message ?: "加载歌单失败")
                    }
                },
            )
        }
    }

    fun loadMoreSquareTopPlaylists() {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        val cur = _discoverSquare.value
        if (cur.playlistsLoading || cur.playlistsLoadingMore || !cur.playlistsHasMore || squarePlaylistsJob?.isActive == true) return
        squarePlaylistsJob = NeteaseRepository.ioScope.launch {
            _discoverSquare.update { it.copy(playlistsLoadingMore = true) }
            NeteaseClient.fetchTopPlaylists(
                cat = cur.selectedCategory,
                offset = cur.playlists.size,
                limit = 30,
                cookie = cookie,
            ).fold(
                onSuccess = { page ->
                    val appended = page.playlists.map { p ->
                        DiscoverPlaylist(
                            id = p.id,
                            name = p.name,
                            subtitle = p.description,
                            coverUrl = p.coverUrl,
                            coverPath = NeteaseImageStore.cached(app, p.coverUrl)?.absolutePath,
                            trackCount = p.remoteTrackCount,
                        )
                    }
                    _discoverSquare.update { state ->
                        val existing = state.playlists.mapTo(HashSet()) { it.id }
                        val merged = state.playlists + appended.filterNot { it.id in existing }
                        state.copy(
                            playlists = merged,
                            playlistsLoadingMore = false,
                            playlistsHasMore = page.hasMore && appended.isNotEmpty(),
                        )
                    }
                    fillSquareCovers(app, cookie, appended)
                },
                onFailure = {
                    _discoverSquare.update { it.copy(playlistsLoadingMore = false) }
                },
            )
        }
    }

    fun loadSquareHighQualityPlaylists(category: String = _discoverSquare.value.selectedCategory, force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        if (!force && _discoverSquare.value.highQuality.isNotEmpty() && squareHqJob?.isActive == true) return
        squareHqJob?.cancel()
        squareHqJob = NeteaseRepository.ioScope.launch {
            _discoverSquare.update { it.copy(highQualityLoading = true, highQualityError = null) }
            NeteaseClient.fetchHighQualityPlaylists(cat = category, lastTime = 0L, limit = 30, cookie = cookie).fold(
                onSuccess = { page ->
                    val cards = page.playlists.map { p ->
                        DiscoverPlaylist(
                            id = p.id,
                            name = p.name,
                            subtitle = p.description,
                            coverUrl = p.coverUrl,
                            coverPath = NeteaseImageStore.cached(app, p.coverUrl)?.absolutePath,
                            trackCount = p.remoteTrackCount,
                        )
                    }
                    _discoverSquare.update {
                        it.copy(
                            highQuality = cards,
                            highQualityLastTime = page.lastTime,
                            highQualityLoading = false,
                            highQualityLoadingMore = false,
                            highQualityHasMore = page.hasMore,
                            highQualityError = null,
                        )
                    }
                    fillSquareCovers(app, cookie, cards)
                },
                onFailure = { err ->
                    _discoverSquare.update {
                        it.copy(highQualityLoading = false, highQualityError = err.message ?: "加载精品歌单失败")
                    }
                },
            )
        }
    }

    fun loadMoreSquareHighQualityPlaylists() {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        val cur = _discoverSquare.value
        if (cur.highQualityLoading || cur.highQualityLoadingMore || !cur.highQualityHasMore || squareHqJob?.isActive == true) return
        squareHqJob = NeteaseRepository.ioScope.launch {
            _discoverSquare.update { it.copy(highQualityLoadingMore = true) }
            NeteaseClient.fetchHighQualityPlaylists(
                cat = cur.selectedCategory,
                lastTime = cur.highQualityLastTime,
                limit = 30,
                cookie = cookie,
            ).fold(
                onSuccess = { page ->
                    val appended = page.playlists.map { p ->
                        DiscoverPlaylist(
                            id = p.id,
                            name = p.name,
                            subtitle = p.description,
                            coverUrl = p.coverUrl,
                            coverPath = NeteaseImageStore.cached(app, p.coverUrl)?.absolutePath,
                            trackCount = p.remoteTrackCount,
                        )
                    }
                    _discoverSquare.update { state ->
                        val existing = state.highQuality.mapTo(HashSet()) { it.id }
                        val merged = state.highQuality + appended.filterNot { it.id in existing }
                        state.copy(
                            highQuality = merged,
                            highQualityLastTime = page.lastTime.takeIf { it > 0L } ?: state.highQualityLastTime,
                            highQualityLoadingMore = false,
                            highQualityHasMore = page.hasMore && appended.isNotEmpty(),
                        )
                    }
                    fillSquareCovers(app, cookie, appended)
                },
                onFailure = {
                    _discoverSquare.update { it.copy(highQualityLoadingMore = false) }
                },
            )
        }
    }

    fun loadSquareRankings() {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        if (squareRankingsJob?.isActive == true) return
        squareRankingsJob = NeteaseRepository.ioScope.launch {
            _discoverSquare.update { it.copy(rankingsLoading = true, rankingsError = null) }
            NeteaseClient.fetchToplists(cookie).fold(
                onSuccess = { list ->
                    val cards = list.map { item ->
                        DiscoverPlaylist(
                            id = item.id,
                            name = item.name,
                            subtitle = item.updateFrequency,
                            coverUrl = item.coverUrl,
                            coverPath = NeteaseImageStore.cached(app, item.coverUrl)?.absolutePath,
                        )
                    }
                    _discoverSquare.update {
                        it.copy(rankings = cards, rankingsLoading = false, rankingsError = null)
                    }
                    fillSquareCovers(app, cookie, cards)
                },
                onFailure = { err ->
                    _discoverSquare.update {
                        it.copy(rankingsLoading = false, rankingsError = err.message ?: "加载排行榜失败")
                    }
                },
            )
        }
    }

    fun loadSquareNewAlbums(area: String = _discoverSquare.value.newAlbumsArea, force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        if (!force && _discoverSquare.value.newAlbums.isNotEmpty() && squareAlbumsJob?.isActive == true) return
        squareAlbumsJob?.cancel()
        squareAlbumsJob = NeteaseRepository.ioScope.launch {
            _discoverSquare.update { it.copy(newAlbumsLoading = true, newAlbumsError = null) }
            NeteaseClient.fetchNewAlbums(area = area, offset = 0, limit = 30, cookie = cookie).fold(
                onSuccess = { page ->
                    val items = page.albums.map {
                        NeteaseArtistAlbumItem(
                            id = it.id,
                            name = it.name,
                            artistName = it.artistName,
                            coverUrl = it.coverUrl,
                            trackCount = it.trackCount,
                            publishTimeMs = it.publishTimeMs,
                        )
                    }
                    _discoverSquare.update {
                        it.copy(
                            newAlbums = items,
                            newAlbumsLoading = false,
                            newAlbumsLoadingMore = false,
                            newAlbumsHasMore = page.hasMore,
                            newAlbumsError = null,
                        )
                    }
                },
                onFailure = { err ->
                    _discoverSquare.update {
                        it.copy(newAlbumsLoading = false, newAlbumsError = err.message ?: "加载新碟失败")
                    }
                },
            )
        }
    }

    fun loadMoreSquareNewAlbums() {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        val cur = _discoverSquare.value
        if (cur.newAlbumsLoading || cur.newAlbumsLoadingMore || !cur.newAlbumsHasMore || squareAlbumsJob?.isActive == true) return
        squareAlbumsJob = NeteaseRepository.ioScope.launch {
            _discoverSquare.update { it.copy(newAlbumsLoadingMore = true) }
            NeteaseClient.fetchNewAlbums(
                area = cur.newAlbumsArea,
                offset = cur.newAlbums.size,
                limit = 30,
                cookie = cookie,
            ).fold(
                onSuccess = { page ->
                    val appended = page.albums.map {
                        NeteaseArtistAlbumItem(
                            id = it.id,
                            name = it.name,
                            artistName = it.artistName,
                            coverUrl = it.coverUrl,
                            trackCount = it.trackCount,
                            publishTimeMs = it.publishTimeMs,
                        )
                    }
                    _discoverSquare.update { state ->
                        val existing = state.newAlbums.mapTo(HashSet()) { it.id }
                        val merged = state.newAlbums + appended.filterNot { it.id in existing }
                        state.copy(
                            newAlbums = merged,
                            newAlbumsLoadingMore = false,
                            newAlbumsHasMore = page.hasMore && appended.isNotEmpty(),
                        )
                    }
                },
                onFailure = {
                    _discoverSquare.update { it.copy(newAlbumsLoadingMore = false) }
                },
            )
        }
    }

    fun loadSquareTopArtists(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        if (!force && _discoverSquare.value.topArtists.isNotEmpty() && squareArtistsJob?.isActive == true) return
        squareArtistsJob?.cancel()
        squareArtistsJob = NeteaseRepository.ioScope.launch {
            _discoverSquare.update { it.copy(topArtistsLoading = true, topArtistsError = null) }
            NeteaseClient.fetchTopArtists(offset = 0, limit = 50, cookie = cookie).fold(
                onSuccess = { page ->
                    val items = page.artists.map {
                        NeteaseTopArtistItem(it.id, it.name, it.coverUrl, it.musicSize, it.albumSize)
                    }
                    _discoverSquare.update {
                        it.copy(
                            topArtists = items,
                            topArtistsLoading = false,
                            topArtistsLoadingMore = false,
                            topArtistsHasMore = page.hasMore,
                            topArtistsError = null,
                        )
                    }
                },
                onFailure = { err ->
                    _discoverSquare.update {
                        it.copy(topArtistsLoading = false, topArtistsError = err.message ?: "加载热门歌手失败")
                    }
                },
            )
        }
    }

    fun loadMoreSquareTopArtists() {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        val cur = _discoverSquare.value
        if (cur.topArtistsLoading || cur.topArtistsLoadingMore || !cur.topArtistsHasMore || squareArtistsJob?.isActive == true) return
        squareArtistsJob = NeteaseRepository.ioScope.launch {
            _discoverSquare.update { it.copy(topArtistsLoadingMore = true) }
            NeteaseClient.fetchTopArtists(offset = cur.topArtists.size, limit = 50, cookie = cookie).fold(
                onSuccess = { page ->
                    val appended = page.artists.map {
                        NeteaseTopArtistItem(it.id, it.name, it.coverUrl, it.musicSize, it.albumSize)
                    }
                    _discoverSquare.update { state ->
                        val existing = state.topArtists.mapTo(HashSet()) { it.id }
                        val merged = state.topArtists + appended.filterNot { it.id in existing }
                        state.copy(
                            topArtists = merged,
                            topArtistsLoadingMore = false,
                            topArtistsHasMore = page.hasMore && appended.isNotEmpty(),
                        )
                    }
                },
                onFailure = {
                    _discoverSquare.update { it.copy(topArtistsLoadingMore = false) }
                },
            )
        }
    }

    private suspend fun fillSquareCovers(app: Context, cookie: String?, playlists: List<DiscoverPlaylist>) {
        playlists.distinctBy { it.coverUrl }.take(24).forEach { playlist ->
            if (playlist.coverPath != null || playlist.coverUrl.isBlank()) return@forEach
            val file = NeteaseImageStore.ensure(app, playlist.coverUrl, cookie).await() ?: return@forEach
            val path = file.absolutePath
            _discoverSquare.update { state ->
                state.copy(
                    playlists = state.playlists.withCover(playlist.id, path),
                    highQuality = state.highQuality.withCover(playlist.id, path),
                    rankings = state.rankings.withCover(playlist.id, path),
                )
            }
        }
    }

    private fun List<DiscoverPlaylist>.withCover(id: String, path: String): List<DiscoverPlaylist> =
        map { if (it.id == id && it.coverPath == null) it.copy(coverPath = path) else it }

    // ---- 热搜榜 & 实时搜索建议 & 搜索历史 ----

    fun loadSearchHot(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        if (searchHotJob?.isActive == true) return
        if (!force && _searchHot.value.isNotEmpty() &&
            System.currentTimeMillis() - searchHotLoadedAt < NeteaseRepository.DISCOVER_TTL_MS
        ) {
            return
        }
        val cookie = NeteaseRepository.cookie(app)
        searchHotJob = NeteaseRepository.ioScope.launch {
            _searchHotLoading.value = true
            NeteaseClient.fetchSearchHotDetail(cookie).onSuccess { items ->
                _searchHot.value = items.map {
                    NeteaseSearchHotItem(it.keyword, it.score, it.content, it.iconType)
                }
                searchHotLoadedAt = System.currentTimeMillis()
            }
            _searchHotLoading.value = false
        }
    }

    fun loadSearchGuess(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        if (!force && searchGuessJob?.isActive == true) return
        if (!force && _searchGuess.value.isNotEmpty() &&
            System.currentTimeMillis() - searchGuessLoadedAt < NeteaseRepository.DISCOVER_TTL_MS
        ) {
            return
        }
        if (force) searchGuessJob?.cancel()
        val cookie = NeteaseRepository.cookie(app)
        searchGuessJob = NeteaseRepository.ioScope.launch {
            _searchGuessLoading.value = true
            try {
                val recommend = if (!cookie.isNullOrBlank()) {
                    NeteaseClient.fetchRecommendSongs(cookie, limit = 24, afresh = force).getOrNull().orEmpty()
                } else {
                    emptyList()
                }
                val newSongs = if (recommend.size < 6) {
                    NeteaseClient.fetchNewSongs(cookie, limit = 16).getOrNull().orEmpty()
                } else {
                    emptyList()
                }
                val hot = if (recommend.size + newSongs.size < 6) {
                    NeteaseClient.fetchSearchHotDetail(cookie).getOrNull().orEmpty()
                } else {
                    emptyList()
                }
                val keywords = buildSearchGuessKeywords(
                    recommendSongs = recommend,
                    newSongs = newSongs,
                    hotItems = hot,
                    shuffle = force,
                )
                if (keywords.isNotEmpty()) {
                    _searchGuess.value = keywords
                    searchGuessLoadedAt = System.currentTimeMillis()
                }
            } finally {
                _searchGuessLoading.value = false
            }
        }
    }

    fun buildSearchGuessKeywords(
        recommendSongs: List<NeteaseEntryPayload>,
        newSongs: List<NeteaseEntryPayload>,
        hotItems: List<NeteaseSearchHotItemPayload>,
        shuffle: Boolean = false,
        limit: Int = 12,
    ): List<String> {
        fun List<NeteaseEntryPayload>.toKeywords(): List<String> {
            val source = if (shuffle) shuffled() else this
            val titles = source.map { it.title.trim() }.filter { it.isNotBlank() && it.length <= 28 }
            val artists = source.flatMap { entry ->
                entry.artists.split(" / ").map { it.trim() }.take(1)
            }.filter { it.isNotBlank() && it.length <= 24 }
            val merged = mutableListOf<String>()
            val maxLen = maxOf(titles.size, artists.size)
            for (i in 0 until maxLen) {
                if (i < titles.size) merged += titles[i]
                if (i < artists.size && i % 2 == 0) merged += artists[i]
            }
            return merged
        }
        val combined = buildList {
            addAll(recommendSongs.toKeywords())
            addAll(newSongs.toKeywords())
            val hots = hotItems.map { it.keyword.trim() }.filter { it.isNotBlank() && it.length <= 28 }
            addAll(if (shuffle) hots.shuffled() else hots)
        }
        return combined
            .distinctBy { it.lowercase() }
            .take(limit)
    }

    suspend fun fetchSearchSuggestions(keyword: String): List<String> {
        val app = NeteaseRepository.appContext ?: return emptyList()
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            _searchSuggestions.value = emptyList()
            return emptyList()
        }
        val list = NeteaseClient.fetchSearchSuggest(trimmed, NeteaseRepository.cookie(app))
            .getOrNull()?.keywords.orEmpty()
        _searchSuggestions.value = list
        return list
    }

    fun loadSearchHistory(context: Context) {
        val raw = context.applicationContext
            .getSharedPreferences(SEARCH_HISTORY_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SEARCH_HISTORY, null)
        _searchHistory.value = decodeSearchHistory(raw)
    }

    fun recordSearchHistory(context: Context, keyword: String) {
        val clean = keyword.trim()
        if (clean.isEmpty()) return
        val next = (listOf(clean) + _searchHistory.value.filterNot { it.equals(clean, ignoreCase = true) })
            .take(15)
        _searchHistory.value = next
        persistSearchHistoryAsync(context, next)
    }

    fun removeSearchHistory(context: Context, keyword: String) {
        val next = _searchHistory.value.filterNot { it == keyword }
        _searchHistory.value = next
        persistSearchHistoryAsync(context, next)
    }

    fun clearSearchHistory(context: Context) {
        _searchHistory.value = emptyList()
        val app = context.applicationContext
        NeteaseRepository.ioScope.launch {
            app.getSharedPreferences(SEARCH_HISTORY_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_SEARCH_HISTORY)
                .apply()
        }
    }

    private fun persistSearchHistoryAsync(context: Context, items: List<String>) {
        val app = context.applicationContext
        NeteaseRepository.ioScope.launch {
            app.getSharedPreferences(SEARCH_HISTORY_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SEARCH_HISTORY, LibrarySyncProtocol.json.encodeToString(items))
                .apply()
        }
    }

    fun decodeSearchHistory(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            LibrarySyncProtocol.json.decodeFromString<List<String>>(raw)
                .map(String::trim)
                .filter(String::isNotBlank)
                .distinct()
                .take(15)
        }.getOrDefault(emptyList())
    }
}
