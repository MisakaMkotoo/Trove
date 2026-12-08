package com.exodidio.tune.player

import android.media.AudioManager

internal const val PlaybackLogTag = "TunePlayback"

/** Android sends this action when the current music output is about to become audible. */
internal fun audioBecomingNoisyRequiresPause(action: String?): Boolean =
    action == AudioManager.ACTION_AUDIO_BECOMING_NOISY

internal enum class AudioFocusChangeAction { Pause, PauseAndResumeOnGain, Duck, Restore, Ignore }

internal fun audioFocusChangeAction(change: Int): AudioFocusChangeAction = when (change) {
    AudioManager.AUDIOFOCUS_LOSS -> AudioFocusChangeAction.Pause
    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> AudioFocusChangeAction.PauseAndResumeOnGain
    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> AudioFocusChangeAction.Duck
    AudioManager.AUDIOFOCUS_GAIN -> AudioFocusChangeAction.Restore
    else -> AudioFocusChangeAction.Ignore
}

/** AAudio streams cannot be restarted after Android disconnects their output route. */
internal fun audioOutputDisconnectRequiresRecovery(isOutputDisconnected: Boolean): Boolean = isOutputDisconnected

/** A newly selected queue takes precedence over restoring the prior session. */
internal fun playbackActionReplacesRestoredQueue(action: String?): Boolean = when (action) {
    PlaybackService.ActionPlay, PlaybackService.ActionShuffle -> true
    else -> false
}
