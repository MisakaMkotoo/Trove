package com.exodidio.tune.ui.navigation

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.exodidio.tune.lyrics.endMs as sharedEndMs
import com.exodidio.tune.lyrics.startMs as sharedStartMs

internal typealias PlayerLyricWord = com.exodidio.tune.lyrics.PlayerLyricWord
internal typealias PlayerLyricLine = com.exodidio.tune.lyrics.PlayerLyricLine
internal typealias PlayerLyricAccompaniment = com.exodidio.tune.lyrics.PlayerLyricAccompaniment
internal typealias ParsedPlayerLyrics = com.exodidio.tune.lyrics.ParsedPlayerLyrics
internal typealias LyricsSeekDirection = com.exodidio.tune.lyrics.LyricsSeekDirection
internal typealias LyricsScrollMode = com.exodidio.tune.lyrics.LyricsScrollMode

internal fun PlayerLyricLine.startMs(): Long? = sharedStartMs()

internal fun PlayerLyricLine.endMs(): Long? = sharedEndMs()

internal const val ForwardSeekAnimatedApproachRows = com.exodidio.tune.lyrics.ForwardSeekAnimatedApproachRows
internal const val BrowseIdleReturnMs = com.exodidio.tune.lyrics.BrowseIdleReturnMs
internal val LyricCreditPattern = com.exodidio.tune.lyrics.LyricCreditPattern

/** 歌词绘制层满幅到屏幕边，文字内容缩进这段距离。 */
internal val LyricsContentHorizontalInset = 35.dp

internal fun lyricFontScale(level: Int): Float = com.exodidio.tune.lyrics.lyricFontScale(level)

internal fun TextStyle.scaledBy(scale: Float): TextStyle =
    if (scale == 1f) this else copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)

internal fun lyricsSeekDirection(targetIndex: Int, firstVisibleIndex: Int): LyricsSeekDirection =
    com.exodidio.tune.lyrics.lyricsSeekDirection(targetIndex, firstVisibleIndex)

internal fun parseTtmlTimestamp(value: String): Float? =
    com.exodidio.tune.lyrics.parseTtmlTimestamp(value)

internal fun parseTtmlLyrics(content: String): List<PlayerLyricLine> =
    com.exodidio.tune.lyrics.parseTtmlLyrics(content)

internal fun parsePlayerLyrics(content: String): List<PlayerLyricLine> =
    com.exodidio.tune.lyrics.parsePlayerLyrics(content)

internal fun parsePlayerLyricsDocument(content: String?): ParsedPlayerLyrics =
    com.exodidio.tune.lyrics.parsePlayerLyricsDocument(content)

internal fun buildCountdownLine(firstVocalStartMs: Long): PlayerLyricLine =
    com.exodidio.tune.lyrics.buildCountdownLine(firstVocalStartMs)

internal fun hasSyncedPlayerLyrics(content: String?): Boolean =
    com.exodidio.tune.lyrics.hasSyncedPlayerLyrics(content)

internal fun shouldResumeLyricsAutoScroll(
    selectedLineIndex: Int?,
    activeIndex: Int,
    activeIndexWhenLineSelected: Int?,
    selectedLineAnimationComplete: Boolean,
): Boolean = com.exodidio.tune.lyrics.shouldResumeLyricsAutoScroll(
    selectedLineIndex = selectedLineIndex,
    activeIndex = activeIndex,
    activeIndexWhenLineSelected = activeIndexWhenLineSelected,
    selectedLineAnimationComplete = selectedLineAnimationComplete,
)

internal fun shouldFollowLyricsActiveLine(previousActiveLineInViewport: Boolean, returnedToForeground: Boolean): Boolean =
    com.exodidio.tune.lyrics.shouldFollowLyricsActiveLine(previousActiveLineInViewport, returnedToForeground)

internal fun shouldResetLyricsForReplay(previousPositionMs: Long, currentPositionMs: Long): Boolean =
    com.exodidio.tune.lyrics.shouldResetLyricsForReplay(previousPositionMs, currentPositionMs)

internal fun displayedLyricsPositionMs(playbackPositionMs: Long, pendingSeekPositionMs: Long?): Long =
    com.exodidio.tune.lyrics.displayedLyricsPositionMs(playbackPositionMs, pendingSeekPositionMs)

internal fun shouldEnterLyricsBrowseMode(isUserDragging: Boolean, isFollowingSelectedLine: Boolean = false): Boolean =
    com.exodidio.tune.lyrics.shouldEnterLyricsBrowseMode(isUserDragging, isFollowingSelectedLine)

internal fun shouldSeekFromLyricTap(dragDistancePx: Float, tapSlopPx: Float): Boolean =
    com.exodidio.tune.lyrics.shouldSeekFromLyricTap(dragDistancePx, tapSlopPx)

internal fun syncedLyricBlurRadius(distance: Int) = when (distance) {
    0 -> 0.dp
    1 -> 0.35.dp
    2 -> 1.25.dp
    else -> 2.dp
}
