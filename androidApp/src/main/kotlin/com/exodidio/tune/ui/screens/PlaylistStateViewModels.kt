package com.exodidio.tune.ui.screens

import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel

/** 网易云歌单页的页面级状态：随页面条目存活，出栈时由 PageEntryOwner 清理。 */
internal class NeteasePlaylistStateViewModel : ViewModel() {
    val multiSelectMode = mutableStateOf(false)
    val selectedSongIds = mutableStateOf<Set<Long>>(emptySet())
    val isReordering = mutableStateOf(false)
    private var boundPlaylistId: String? = null

    /** 同一个页面条目内切换歌单/专辑时复位页面级状态，避免旧 id 的 VM 与选择残留。 */
    fun bindPlaylist(playlistId: String?) {
        if (boundPlaylistId == playlistId) return
        boundPlaylistId = playlistId
        multiSelectMode.value = false
        selectedSongIds.value = emptySet()
        isReordering.value = false
    }
}

/** 本地歌单页的页面级状态。 */
internal class LocalPlaylistStateViewModel : ViewModel() {
    val multiSelectMode = mutableStateOf(false)
    val selectedTrackIds = mutableStateOf<Set<String>>(emptySet())
    val isReordering = mutableStateOf(false)
}
