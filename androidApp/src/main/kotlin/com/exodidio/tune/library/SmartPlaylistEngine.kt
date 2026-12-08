package com.exodidio.tune.library

import com.exodidio.tune.R

internal data class SmartPlaylistPreset(
    val titleRes: Int,
    val spec: SmartPlaylistSpec,
)

internal object SmartPlaylistPresets {
    val presets: List<SmartPlaylistPreset> = listOf(
        SmartPlaylistPreset(
            titleRes = R.string.smart_playlist_preset_top_played,
            spec = SmartPlaylistSpec(
                matchMode = SmartPlaylistMatchMode.All,
                rules = listOf(SmartPlaylistRule(SmartPlaylistField.PlayCount, SmartPlaylistOperator.GreaterThan, "0")),
                sortBy = SmartPlaylistSortBy.PlayCountDesc,
                limit = 25,
            ),
        ),
        SmartPlaylistPreset(
            titleRes = R.string.smart_playlist_preset_recent,
            spec = SmartPlaylistSpec(
                matchMode = SmartPlaylistMatchMode.All,
                rules = listOf(SmartPlaylistRule(SmartPlaylistField.DateAddedDays, SmartPlaylistOperator.LessThan, "30")),
                sortBy = SmartPlaylistSortBy.DateAddedDesc,
                limit = 50,
            ),
        ),
        SmartPlaylistPreset(
            titleRes = R.string.smart_playlist_preset_lossless,
            spec = SmartPlaylistSpec(
                matchMode = SmartPlaylistMatchMode.All,
                rules = listOf(SmartPlaylistRule(SmartPlaylistField.Format, SmartPlaylistOperator.Equals, "lossless")),
                sortBy = SmartPlaylistSortBy.TitleAsc,
            ),
        ),
        SmartPlaylistPreset(
            titleRes = R.string.smart_playlist_preset_long,
            spec = SmartPlaylistSpec(
                matchMode = SmartPlaylistMatchMode.All,
                rules = listOf(SmartPlaylistRule(SmartPlaylistField.DurationSec, SmartPlaylistOperator.GreaterThan, "240")),
                sortBy = SmartPlaylistSortBy.DurationDesc,
            ),
        ),
        SmartPlaylistPreset(
            titleRes = R.string.smart_playlist_preset_fav_hot,
            spec = SmartPlaylistSpec(
                matchMode = SmartPlaylistMatchMode.All,
                rules = listOf(
                    SmartPlaylistRule(SmartPlaylistField.Favorite, SmartPlaylistOperator.IsTrue, "true"),
                    SmartPlaylistRule(SmartPlaylistField.PlayCount, SmartPlaylistOperator.GreaterThan, "0"),
                ),
                sortBy = SmartPlaylistSortBy.PlayCountDesc,
            ),
        ),
    )
}
