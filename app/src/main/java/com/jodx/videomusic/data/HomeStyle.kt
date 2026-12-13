package com.jodx.videomusic.data

/**
 * The music Home's layout. Chosen under Settings -> Home and navigation ->
 * Home customisation, and in onboarding.
 *
 * [id] is what is stored, so it is frozen: renaming one resets that user's
 * choice. Add a style by appending, never by reordering or renaming.
 *
 * Every style draws the same data from the same HomeViewModel flows; they differ
 * in composition only (see ui/home/SpotlightHomeContent.kt and
 * ui/home/HomeStyleContents.kt).
 */
enum class HomeStyle(val id: String) {
    /** One big hero, then rows. The original Home. */
    CLASSIC("classic"),

    /** Chips, a shortcut grid, paged quick picks, shelves. */
    SPOTLIGHT("spotlight"),

    /** A tinted header with a greeting, tight square tiles and square-cornered shelves. */
    SPOTIFY("spotify"),

    /** A large title, big Listen Now cards, list-style playlists. */
    APPLE_MUSIC("apple_music"),

    /** A dense, edge-to-edge grid of artwork with the titles on the covers. */
    MOSAIC("mosaic"),

    /** What was playing last, then one plain list. */
    MINIMAL("minimal");

    companion object {
        fun fromId(id: String?): HomeStyle? = entries.firstOrNull { it.id == id }
    }
}
