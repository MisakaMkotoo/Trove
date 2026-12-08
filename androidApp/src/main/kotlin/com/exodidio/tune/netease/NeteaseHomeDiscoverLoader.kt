package com.exodidio.tune.netease

import android.content.Context
import android.util.Log
import com.exodidio.tune.R
import com.exodidio.tune.sync.AndroidSyncRuntime
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal object NeteaseHomeDiscoverLoader {
    private val _discover = MutableStateFlow(DiscoverData())
    val discover: StateFlow<DiscoverData> = _discover.asStateFlow()
    private var discoverJob: Job? = null
    @Volatile private var discoverLoadedAt = 0L

    private val _homeFeed = MutableStateFlow(HomeFeedData())
    val homeFeed: StateFlow<HomeFeedData> = _homeFeed.asStateFlow()
    private var homeFeedJob: Job? = null
    @Volatile private var homeFeedLoadedAt = 0L
    @Volatile private var restoredHomeFeedCache: Pair<String, CachedHomeFeed>? = null

    private val _recommendedPlaylists = MutableStateFlow(RecommendedPlaylistsState())
    val recommendedPlaylists: StateFlow<RecommendedPlaylistsState> = _recommendedPlaylists.asStateFlow()
    private var recommendedPlaylistsJob: Job? = null
    @Volatile private var recommendedPlaylistsLoadedAt = 0L

    fun resetOnLogout() {
        discoverJob?.cancel()
        homeFeedJob?.cancel()
        recommendedPlaylistsJob?.cancel()
        discoverLoadedAt = 0L
        homeFeedLoadedAt = 0L
        restoredHomeFeedCache = null
        recommendedPlaylistsLoadedAt = 0L
        _homeFeed.value = HomeFeedData()
        _discover.value = DiscoverData()
        _recommendedPlaylists.value = RecommendedPlaylistsState()
    }

    fun loadDiscover(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        if (discoverJob?.isActive == true) return
        if (!force && _discover.value.loaded &&
            System.currentTimeMillis() - discoverLoadedAt < NeteaseRepository.DISCOVER_TTL_MS
        ) {
            return
        }
        discoverJob = NeteaseRepository.ioScope.launch {
            _discover.update { it.copy(loading = true) }
            val cookie = NeteaseRepository.cookie(app)
            val rankingsJob = async { NeteaseClient.fetchToplists(cookie) }
            val blocksJob = cookie?.let { session -> async { NeteaseClient.fetchHomeBlocks(session) } }
            val newSongsJob = async { NeteaseClient.fetchNewSongs(cookie, limit = 12) }

            val rankingsResult = rankingsJob.await()
            val blocksResult = blocksJob?.await()
            val newSongsResult = newSongsJob.await()
            if (!cookie.isNullOrBlank()) {
                NeteaseRepository.handleSessionResultError(blocksResult?.exceptionOrNull())
                NeteaseRepository.handleSessionResultError(newSongsResult.exceptionOrNull())
            }

            val rankings = rankingsResult.getOrNull().orEmpty().take(10).map { list ->
                DiscoverPlaylist(
                    id = list.id,
                    name = list.name,
                    subtitle = list.updateFrequency,
                    coverUrl = list.coverUrl,
                    coverPath = NeteaseImageStore.cached(app, list.coverUrl)?.absolutePath,
                )
            }
            val curated = blocksResult?.getOrNull().orEmpty()
                .firstOrNull { it.code.contains("OFFICIAL_PLAYLIST", true) || it.title.contains("甄选") }
                ?.playlists.orEmpty()
                .take(10)
                .map { payload ->
                    DiscoverPlaylist(
                        id = payload.id,
                        name = payload.name,
                        subtitle = payload.description,
                        coverUrl = payload.coverUrl,
                        coverPath = NeteaseImageStore.cached(app, payload.coverUrl)?.absolutePath,
                    )
                }
            val songs = NeteaseFeedLoader.materializeEntries(newSongsResult.getOrNull().orEmpty())

            _discover.value = DiscoverData(
                loading = false,
                loaded = true,
                rankings = rankings,
                curated = curated,
                newSongs = songs,
                rankingsError = rankingsResult.exceptionOrNull()?.message,
                curatedError = blocksResult?.exceptionOrNull()?.message,
                newSongsError = newSongsResult.exceptionOrNull()?.message,
            )
            discoverLoadedAt = System.currentTimeMillis()
            Log.d(
                "NeteaseRepo",
                "discover rankings=${rankings.size} curated=${curated.size} songs=${songs.size} " +
                    "errors=${listOfNotNull(rankingsResult.exceptionOrNull()?.message, blocksResult?.exceptionOrNull()?.message).size}",
            )
            fillCovers(app, cookie, rankings + curated)
        }
    }

    fun restoreHomeFeedFromCache() {
        val app = NeteaseRepository.appContext ?: return
        NeteaseRepository.ioScope.launch {
            if (_homeFeed.value.loaded) return@launch
            runCatching { NeteaseCacheMigration.runIfNeeded(app, NeteaseRepository.cookie(app)) }
            val cacheKey = HomeFeedCache.ownerKey(NeteaseCacheIdentity.resolveAccountUid(app))
            val cached = HomeFeedCache.read(app, cacheKey) ?: return@launch
            if (_homeFeed.value.loaded) return@launch
            restoredHomeFeedCache = cacheKey to cached
            _homeFeed.value = cached.feed.copy(loading = false, loaded = true, error = null)
            homeFeedLoadedAt = cached.fetchedAt
            AndroidSyncRuntime.syncStore.awaitLoaded()
            AndroidSyncRuntime.syncStore.putPlaybackOnlyTracks(
                cached.feed.sections.flatMap { it.songs } + (cached.feed.artistNew?.songs ?: emptyList()),
            )
        }
    }

    fun loadHomeFeed(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        if (homeFeedJob?.isActive == true) return
        if (!force && _homeFeed.value.loaded &&
            System.currentTimeMillis() - homeFeedLoadedAt < NeteaseRepository.DISCOVER_TTL_MS
        ) {
            return
        }
        homeFeedJob = NeteaseRepository.ioScope.launch {
            _homeFeed.update { it.copy(loading = true) }
            val cookie = NeteaseRepository.cookie(app)
            val cacheKey = HomeFeedCache.ownerKey(NeteaseCacheIdentity.resolveAccountUid(app))
            val cached = if (force) {
                null
            } else {
                restoredHomeFeedCache?.takeIf { it.first == cacheKey }?.second
                    ?: HomeFeedCache.read(app, cacheKey)?.also { restoredHomeFeedCache = cacheKey to it }
            }
            if (cached != null) {
                _homeFeed.value = cached.feed.copy(loading = false, loaded = true, error = null)
                homeFeedLoadedAt = cached.fetchedAt
                AndroidSyncRuntime.syncStore.putPlaybackOnlyTracks(
                    cached.feed.sections.flatMap { it.songs } + (cached.feed.artistNew?.songs ?: emptyList()),
                )
                if (HomeFeedCache.isFresh(cached.fetchedAt, System.currentTimeMillis())) {
                    Log.d("NeteaseRepo", "homeFeed from disk fresh age=${cached.fetchedAt}")
                    return@launch
                }
                _homeFeed.update { it.copy(loading = true) }
            }
            val hasSession = !cookie.isNullOrBlank()
            val blocksJob = async { NeteaseClient.fetchHomeBlocks(cookie) }
            val recommendedJob = if (hasSession) async { NeteaseClient.fetchRecommendedResources(cookie) } else null
            val recommendSongsJob = if (hasSession) async { NeteaseClient.fetchRecommendSongs(cookie, limit = 30) } else null
            val personalizedPlaylistsJob = async { NeteaseClient.fetchRecommendedPlaylists(cookie, limit = 12) }
            val guestNewSongsJob = if (!hasSession) async { NeteaseClient.fetchNewSongs(null, limit = 18) } else null

            val blocksResult = blocksJob.await()
            val recommendedResult = recommendedJob?.await()
            val recommendSongsResult = recommendSongsJob?.await()
            val personalizedResult = personalizedPlaylistsJob.await()
            val guestNewSongsResult = guestNewSongsJob?.await()
            if (hasSession) {
                listOfNotNull(blocksResult, recommendSongsResult, recommendedResult, personalizedResult).forEach { res ->
                    res.exceptionOrNull()?.let { NeteaseRepository.handleSessionResultError(it) }
                }
            }
            val blocks = blocksResult.getOrNull().orEmpty()

            val blockSections = blocks
                .filter { block ->
                    block.songs.isNotEmpty() &&
                        !block.code.contains("NEW_ALBUM", ignoreCase = true) &&
                        !block.code.contains("SUBSCRIBE", ignoreCase = true)
                }
                .map { block ->
                    val isTailoredBlock = block.code.equals("HOMEPAGE_BLOCK_STYLE_RCMD", ignoreCase = true) ||
                        block.title.contains("因为你听过") ||
                        block.title.contains("为你定制") ||
                        block.title.startsWith("根据")
                    HomeSongSection(
                        title = block.title,
                        titleRes = if (isTailoredBlock && block.title.isBlank()) R.string.home_section_tailored_fallback else null,
                        songs = NeteaseFeedLoader.materializeEntries(block.songs).take(18),
                    )
                }
                .filter { it.songs.isNotEmpty() }
            val favoriteSongs = NeteaseFeedLoader.materializeEntries(recommendSongsResult?.getOrNull().orEmpty()).take(30)
            val favoriteSection = favoriteSongs.takeIf { it.isNotEmpty() }?.let { songs ->
                HomeSongSection(
                    title = "",
                    titleRes = R.string.home_section_favorite_rec,
                    songs = songs,
                )
            }
            val guestFallbackSection = if (!hasSession && blockSections.isEmpty()) {
                NeteaseFeedLoader.materializeEntries(guestNewSongsResult?.getOrNull().orEmpty())
                    .takeIf { it.isNotEmpty() }
                    ?.let { songs ->
                        HomeSongSection(
                            title = "",
                            titleRes = R.string.discover_section_new_songs,
                            songs = songs,
                        )
                    }
            } else {
                null
            }
            val sections = blockSections + listOfNotNull(favoriteSection, guestFallbackSection)
            val artistBlock = blocks.firstOrNull {
                it.code.contains("SUBSCRIBE", ignoreCase = true) || it.title.contains("关注")
            }
            val artistNew = artistBlock?.takeIf { it.songs.isNotEmpty() }?.let { block ->
                HomeSongSection(block.title, songs = NeteaseFeedLoader.materializeEntries(block.songs).take(18))
            }
            val recommended = recommendedResult?.getOrNull().orEmpty().map { payload ->
                DiscoverPlaylist(
                    id = payload.id,
                    name = payload.name,
                    subtitle = payload.description,
                    coverUrl = payload.coverUrl,
                    coverPath = NeteaseImageStore.cached(app, payload.coverUrl)?.absolutePath,
                )
            }
            val exclusiveBlock = blocks.firstOrNull { block ->
                block.playlists.isNotEmpty() && (
                    block.code.equals("HOMEPAGE_BLOCK_PLAYLIST_RCMD", ignoreCase = true) ||
                        block.title.contains("专属") ||
                        block.title.contains("推荐歌单")
                    )
            }
            val exclusivePayloads = exclusiveBlock?.playlists?.takeIf { it.isNotEmpty() }
                ?: personalizedResult.getOrNull().orEmpty()
            val recommendedIds = recommended.mapTo(HashSet()) { it.id }
            val exclusivePlaylists = exclusivePayloads
                .filterNot { it.id in recommendedIds }
                .ifEmpty { exclusivePayloads }
                .take(12)
                .map { payload ->
                    DiscoverPlaylist(
                        id = payload.id,
                        name = payload.name,
                        subtitle = payload.description,
                        coverUrl = payload.coverUrl,
                        coverPath = NeteaseImageStore.cached(app, payload.coverUrl)?.absolutePath,
                    )
                }
            val exclusiveTitle = exclusiveBlock?.title?.takeIf { it.isNotBlank() && it != "推荐歌单" }.orEmpty()
            val hasAnyFeedContent = sections.isNotEmpty() ||
                artistNew != null ||
                recommended.isNotEmpty() ||
                exclusivePlaylists.isNotEmpty()
            val resolvedError = resolveHomeFeedError(
                hasSession = hasSession,
                hasAnyContent = hasAnyFeedContent,
                blocksError = blocksResult.exceptionOrNull()?.message,
                recommendSongsError = recommendSongsResult?.exceptionOrNull()?.message,
                recommendedError = recommendedResult?.exceptionOrNull()?.message,
                publicFallbackError = personalizedResult.exceptionOrNull()?.message
                    ?: guestNewSongsResult?.exceptionOrNull()?.message,
            )

            if (!hasAnyFeedContent && cached != null) {
                _homeFeed.value = cached.feed.copy(loading = false, loaded = true, error = resolvedError)
                return@launch
            }
            _homeFeed.value = HomeFeedData(
                loading = false,
                loaded = true,
                sections = sections,
                artistNew = artistNew,
                recommended = recommended,
                exclusiveTitle = exclusiveTitle,
                exclusivePlaylists = exclusivePlaylists,
                error = resolvedError,
            )
            homeFeedLoadedAt = System.currentTimeMillis()
            restoredHomeFeedCache = null
            if (resolvedError == null) {
                HomeFeedCache.write(app, cacheKey, _homeFeed.value)
            }
            Log.d(
                "NeteaseRepo",
                "homeFeed hasSession=$hasSession sections=${sections.map { "${it.title.ifBlank { it.titleRes }}:${it.songs.size}" }} " +
                    "artist=${artistNew?.songs?.size} recommended=${recommended.size} exclusive=${exclusivePlaylists.size} " +
                    "err=$resolvedError",
            )
            fillCovers(app, cookie, recommended + exclusivePlaylists)
        }
    }

    fun resolveHomeFeedError(
        hasSession: Boolean,
        hasAnyContent: Boolean,
        blocksError: String?,
        recommendSongsError: String?,
        recommendedError: String?,
        publicFallbackError: String?,
    ): String? {
        if (hasSession) {
            return blocksError ?: recommendSongsError ?: recommendedError
        }
        return if (hasAnyContent) null else publicFallbackError
    }

    fun loadRecommendedPlaylistsPage(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        if (recommendedPlaylistsJob?.isActive == true) return
        if (!force && _recommendedPlaylists.value.loaded &&
            System.currentTimeMillis() - recommendedPlaylistsLoadedAt < NeteaseRepository.DISCOVER_TTL_MS
        ) {
            return
        }
        val cookie = NeteaseRepository.cookie(app)
        recommendedPlaylistsJob = NeteaseRepository.ioScope.launch {
            _recommendedPlaylists.update { it.copy(loading = true, error = null) }
            val (resourceRes, personalizedRes) = kotlinx.coroutines.coroutineScope {
                val resJob = async { NeteaseClient.fetchRecommendedResources(cookie, limit = 40) }
                val perJob = async { NeteaseClient.fetchRecommendedPlaylists(cookie, limit = 60) }
                resJob.await() to perJob.await()
            }
            val merged = (resourceRes.getOrNull().orEmpty() + personalizedRes.getOrNull().orEmpty())
                .distinctBy { it.id }
                .map { payload ->
                    DiscoverPlaylist(
                        id = payload.id,
                        name = payload.name,
                        subtitle = payload.description,
                        coverUrl = payload.coverUrl,
                        coverPath = NeteaseImageStore.cached(app, payload.coverUrl)?.absolutePath,
                        trackCount = payload.remoteTrackCount,
                    )
                }
            val err = if (merged.isEmpty()) {
                resourceRes.exceptionOrNull()?.message ?: personalizedRes.exceptionOrNull()?.message
            } else {
                null
            }
            _recommendedPlaylists.value = RecommendedPlaylistsState(
                loading = false,
                loaded = true,
                items = merged,
                error = err,
            )
            recommendedPlaylistsLoadedAt = System.currentTimeMillis()
            fillCovers(app, cookie, merged)
        }
    }

    fun updateFavoriteRecFromDaily(entries: List<NeteaseEntryRecord>) {
        val payloads = entries.take(30).map {
            NeteaseEntryPayload(
                songId = it.songId,
                title = it.title,
                artists = it.artists,
                album = it.album,
                durationMs = it.durationMs,
                coverUrl = it.coverUrl,
                albumId = it.albumId,
                artistIds = it.artistIds,
            )
        }
        val tracks = NeteaseFeedLoader.materializeEntries(payloads)
        if (tracks.isEmpty()) return
        _homeFeed.update { feed ->
            val updatedSections = feed.sections.map { section ->
                if (section.titleRes == R.string.home_section_favorite_rec) {
                    section.copy(songs = tracks)
                } else {
                    section
                }
            }
            feed.copy(sections = updatedSections)
        }
    }

    private suspend fun fillCovers(app: Context, cookie: String?, playlists: List<DiscoverPlaylist>) {
        playlists.distinctBy { it.coverUrl }.forEach { playlist ->
            if (playlist.coverPath != null || playlist.coverUrl.isBlank()) return@forEach
            val file = NeteaseImageStore.ensure(app, playlist.coverUrl, cookie).await() ?: return@forEach
            val path = file.absolutePath
            _discover.update { data ->
                data.copy(
                    rankings = data.rankings.withCover(playlist.id, path),
                    curated = data.curated.withCover(playlist.id, path),
                )
            }
            _homeFeed.update { data ->
                data.copy(recommended = data.recommended.withCover(playlist.id, path))
            }
            _recommendedPlaylists.update { data ->
                data.copy(items = data.items.withCover(playlist.id, path))
            }
        }
    }

    private fun List<DiscoverPlaylist>.withCover(id: String, path: String): List<DiscoverPlaylist> =
        map { if (it.id == id && it.coverPath == null) it.copy(coverPath = path) else it }
}
