package com.exodidio.tune.ui.screens

import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel

/** 专辑详情页的页面级状态。 */
internal class AlbumPageStateViewModel : ViewModel() {
    val multiSelectMode = mutableStateOf(false)
    val selectedTrackIds = mutableStateOf<Set<String>>(emptySet())
}

/** 网易云音乐网盘页的页面级状态。 */
internal class CloudDiskPageStateViewModel : ViewModel() {
    val multiSelectMode = mutableStateOf(false)
    val selectedTrackIds = mutableStateOf<Set<String>>(emptySet())
}

/** 我的下载页的页面级状态。 */
internal class DownloadsPageStateViewModel : ViewModel() {
    val multiSelectMode = mutableStateOf(false)
    val selectedTrackIds = mutableStateOf<Set<String>>(emptySet())
}

/** 资料库-歌曲列表的页面级状态。 */
internal class LibraryTracksPageStateViewModel : ViewModel() {
    val multiSelectMode = mutableStateOf(false)
    val selectedTrackIds = mutableStateOf<Set<String>>(emptySet())
}
