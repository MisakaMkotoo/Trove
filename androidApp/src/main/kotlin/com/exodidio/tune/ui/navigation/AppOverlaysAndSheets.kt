package com.exodidio.tune.ui.navigation

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.exodidio.tune.AppIntent
import com.exodidio.tune.LibraryDestinationModel
import com.exodidio.tune.PlaybackModel
import com.exodidio.tune.R
import com.exodidio.tune.SettingsDestinationModel
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.ui.components.MaterialSymbol
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.TrackContextBottomSheet
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.components.TuneBottomSheet
import com.exodidio.tune.ui.components.TuneDialog
import com.exodidio.tune.ui.components.TunePillButtonVariant
import com.exodidio.tune.ui.components.tuneLiquidGlassBackground
import com.exodidio.tune.ui.screens.CreateEqualizerProfileBottomSheet
import com.exodidio.tune.ui.screens.CreatePlaylistBottomSheet
import com.exodidio.tune.ui.screens.EqualizerProfileMenuBottomSheet
import com.exodidio.tune.ui.screens.NeteasePlaylistEditorBottomSheet
import com.exodidio.tune.ui.theme.LocalTuneColors
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

internal enum class EqualizerProfileSheet { Menu, Create, DeleteConfirmation }

@Composable
internal fun AppModalOverlays(
    showCreatePlaylistSheet: Boolean,
    createPlaylistForTracks: List<String>?,
    onDismissCreatePlaylist: () -> Unit,
    library: LibraryDestinationModel,
    showCreateNeteasePlaylistSheet: Boolean,
    createNeteaseBusy: Boolean,
    createNeteaseError: String?,
    onSetCreateNeteaseBusy: (Boolean) -> Unit,
    onSetCreateNeteaseError: (String?) -> Unit,
    onDismissCreateNeteasePlaylist: () -> Unit,
    showLyricsInfoSheet: Boolean,
    onDismissLyricsInfoSheet: () -> Unit,
    equalizerProfileSheet: EqualizerProfileSheet?,
    onEqualizerProfileSheetChange: (EqualizerProfileSheet?) -> Unit,
    settings: SettingsDestinationModel,
) {
    val coroutineScope = rememberCoroutineScope()
    if (showCreatePlaylistSheet) {
        CreatePlaylistBottomSheet(
            onDismiss = onDismissCreatePlaylist,
            onCreate = { name, artworkUri ->
                val trackIds = createPlaylistForTracks
                onDismissCreatePlaylist()
                trackIds?.let { library.playlists.onCreateWithTracks(name, artworkUri, it) }
                    ?: library.playlists.onCreate(name, artworkUri)
            },
        )
    }
    if (showCreateNeteasePlaylistSheet) {
        val createdToast = stringResource(R.string.netease_playlist_created)
        val failedTemplate = stringResource(R.string.netease_operation_failed, "{err}")
        val appContext = LocalContext.current
        NeteasePlaylistEditorBottomSheet(
            isCreate = true,
            busy = createNeteaseBusy,
            errorMessage = createNeteaseError,
            onDismiss = {
                if (!createNeteaseBusy) {
                    onDismissCreateNeteasePlaylist()
                }
            },
            onSubmit = { name, description, isPrivate ->
                if (createNeteaseBusy) return@NeteasePlaylistEditorBottomSheet
                onSetCreateNeteaseBusy(true)
                onSetCreateNeteaseError(null)
                coroutineScope.launch {
                    NeteaseRepository.createNeteasePlaylist(
                        context = appContext,
                        name = name,
                        description = description,
                        privacyPrivate = isPrivate,
                    ).onSuccess {
                        onSetCreateNeteaseBusy(false)
                        onDismissCreateNeteasePlaylist()
                        Toast.makeText(appContext, createdToast, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        onSetCreateNeteaseBusy(false)
                        val msg = err.message.orEmpty()
                        onSetCreateNeteaseError(msg)
                        Toast.makeText(appContext, failedTemplate.replace("{err}", msg), Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }
    if (showLyricsInfoSheet) {
        TuneBottomSheet(
            title = { Text(stringResource(R.string.lyrics_info_title)) },
            onDismiss = onDismissLyricsInfoSheet,
        ) {
            Text(
                text = stringResource(R.string.lyrics_info_description),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                color = LocalTuneColors.current.textMuted,
            )
        }
    }
    when (equalizerProfileSheet) {
        EqualizerProfileSheet.Menu -> EqualizerProfileMenuBottomSheet(
            isDefault = settings.equalizer.selectedProfile.isDefault,
            onDismiss = { onEqualizerProfileSheetChange(null) },
            onCreate = { onEqualizerProfileSheetChange(EqualizerProfileSheet.Create) },
            onReset = {
                settings.onEqualizerProfileReset(settings.equalizer.presetKey)
                onEqualizerProfileSheetChange(null)
            },
            onDelete = { onEqualizerProfileSheetChange(EqualizerProfileSheet.DeleteConfirmation) },
        )
        EqualizerProfileSheet.Create -> CreateEqualizerProfileBottomSheet(
            onDismiss = { onEqualizerProfileSheetChange(null) },
            onCreate = { name ->
                settings.onEqualizerProfileCreate(name)
                onEqualizerProfileSheetChange(null)
            },
        )
        EqualizerProfileSheet.DeleteConfirmation -> TuneDialog(
            title = stringResource(R.string.equalizer_profile_delete_title),
            description = stringResource(R.string.equalizer_profile_delete_description),
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { onEqualizerProfileSheetChange(null) },
            confirmLabel = stringResource(R.string.equalizer_profile_delete),
            onConfirm = {
                settings.onEqualizerProfileDelete(settings.equalizer.presetKey)
                onEqualizerProfileSheetChange(null)
            },
            confirmVariant = TunePillButtonVariant.Destructive,
        )
        null -> Unit
    }
}

@Composable
internal fun BoxScope.NeteaseSessionExpiredBannerOverlay(
    visible: Boolean,
    reduceMotion: Boolean,
    reduceTransparency: Boolean,
    isFullScreenPlayerVisible: Boolean,
    hazeState: HazeState?,
    onRelogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = if (reduceMotion) {
            EnterTransition.None
        } else {
            fadeIn(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                slideInVertically(
                    initialOffsetY = { -it / 2 },
                    animationSpec = tween(240, easing = FastOutSlowInEasing),
                )
        },
        exit = if (reduceMotion) {
            ExitTransition.None
        } else {
            fadeOut(animationSpec = tween(180, easing = FastOutSlowInEasing)) +
                slideOutVertically(
                    targetOffsetY = { -it / 2 },
                    animationSpec = tween(200, easing = FastOutSlowInEasing),
                )
        },
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(top = 66.dp, start = 16.dp, end = 16.dp),
    ) {
        NeteaseSessionExpiredBanner(
            hazeState = if (isFullScreenPlayerVisible || reduceTransparency) null else hazeState,
            darkOverlay = isFullScreenPlayerVisible,
            reduceTransparency = reduceTransparency,
            onRelogin = onRelogin,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun AppTrackContextSheetHost(
    request: TrackContextBottomSheetRequest?,
    fromPlayer: Boolean,
    playback: PlaybackModel,
    library: LibraryDestinationModel,
    onDismiss: () -> Unit,
    onCreatePlaylistForTracks: (List<String>) -> Unit,
    closeFullScreenPlayerThen: ((() -> Unit) -> Unit),
    onIntent: (AppIntent) -> Unit,
) {
    request ?: return
    TrackContextBottomSheet(
        request = request,
        onDismiss = onDismiss,
        onArtistSelected = { artist ->
            onDismiss()
            val neteaseId = artist.neteaseArtistId
            if (neteaseId != null && neteaseId > 0L) {
                if (fromPlayer) {
                    closeFullScreenPlayerThen {
                        onIntent(AppIntent.OpenNeteaseArtist(neteaseId, artist.name, returnToPlayer = true))
                    }
                } else {
                    onIntent(AppIntent.OpenNeteaseArtist(neteaseId, artist.name))
                }
            } else {
                if (fromPlayer) {
                    closeFullScreenPlayerThen {
                        onIntent(AppIntent.OpenArtistDetails(artist.id, returnToPlayer = true))
                    }
                } else {
                    onIntent(AppIntent.OpenArtistDetails(artist.id))
                }
            }
        },
        onSearchLyrics = playback.onSearchLyrics,
        onLyricsSelected = playback.onLyricsSelected,
        playlists = library.playlists.availablePlaylists,
        onPlaylistMembershipChange = library.playlists.onMembershipChange,
        onCreatePlaylistRequested = onCreatePlaylistForTracks,
    )
}

@Composable
private fun NeteaseSessionExpiredBanner(
    hazeState: HazeState?,
    darkOverlay: Boolean,
    reduceTransparency: Boolean,
    onRelogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalTuneColors.current
    val shape = RoundedCornerShape(999.dp)
    val textColor = if (darkOverlay) Color.White else colors.textMain
    val mutedColor = if (darkOverlay) Color.White.copy(alpha = 0.72f) else colors.textMuted
    val borderColor = if (darkOverlay) Color.White.copy(alpha = 0.18f) else colors.borderGlass
    val surfaceModifier = if (darkOverlay) {
        Modifier
            .clip(shape)
            .background(Color(0xE81E1E22))
            .border(0.5.dp, borderColor, shape)
    } else {
        Modifier
            .clip(shape)
            .then(
                if (reduceTransparency) {
                    Modifier.background(colors.glassOpaque)
                } else {
                    Modifier.tuneLiquidGlassBackground(
                        hazeState = hazeState,
                        colors = colors,
                        shape = shape,
                        enableLens = false,
                    )
                },
            )
            .border(0.5.dp, borderColor, shape)
    }
    Row(
        modifier = surfaceModifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MaterialSymbol(
            symbol = MaterialSymbols.Info,
            contentDescription = null,
            size = 18.dp,
            tint = colors.primary,
        )
        Text(
            text = stringResource(R.string.netease_session_expired_banner),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .clip(shape)
                .background(colors.primary)
                .clickable(role = Role.Button, onClick = onRelogin)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.netease_relogin_action),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onPrimary,
                maxLines = 1,
            )
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.netease_session_expired_later),
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            MaterialSymbol(
                symbol = MaterialSymbols.Close,
                contentDescription = stringResource(R.string.netease_session_expired_later),
                size = 16.dp,
                tint = mutedColor,
            )
        }
    }
}
