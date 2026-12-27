package com.jodx.videomusic.data.stream

import android.content.Context
import com.jodx.videomusic.data.ThemePreferences

/**
 * The paths a song's audio can be resolved through, in the order the
 * resolver tries them. Each can be switched off in Settings > Playback and
 * quality > Stream sources.
 *
 * [id] is stored in preferences, so it is frozen: renaming one resets that
 * switch for every install.
 */
internal enum class StreamSource(val id: String) {
    /** One direct visionOS `/player` call under JODX's own identity. */
    VISION_OS("visionos"),

    /** NewPipe Extractor's own client chain, bounded by a budget. */
    NEWPIPE("newpipe"),

    /** The ANDROID_VR client, the first of the last-resort pair. */
    ANDROID_VR("android_vr"),

    /** The IOS client, the second of the last-resort pair. */
    IOS("ios"),
}

/**
 * The sources a resolution may use, read fresh each time. Every source
 * defaults to on, so an install that never opens the page resolves as it
 * always did. An empty set is never returned: a stored state that switched
 * everything off (a restored backup, an edited file) reads as all on, because
 * a song with no source to resolve through simply does not play.
 */
internal fun enabledStreamSources(context: Context): Set<StreamSource> =
    StreamSource.entries
        .filter { ThemePreferences.isStreamSourceEnabled(context, it.id) }
        .toSet()
        .ifEmpty { StreamSource.entries.toSet() }
