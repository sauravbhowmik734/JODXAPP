package com.jodx.videomusic.data

/** The parts of the app liquid glass can be switched on for. */
enum class GlassArea {
    /** Home, Search and Library, and the bar that switches between them. */
    TABS,

    /** Everything else except Settings: the players, artist and channel pages, sheets, dialogs. */
    EVERYWHERE,

    /** The Settings pages only. */
    SETTINGS
}

/**
 * Liquid glass as one snapshot. [enabled] is the master switch; the three area
 * switches only mean something while it is on. Off by default: the app is
 * exactly what it was before this option existed.
 */
data class GlassCustomization(
    val enabled: Boolean = false,
    val tabs: Boolean = true,
    val everywhere: Boolean = true,
    val settings: Boolean = true,
) {
    /** True when every area is on: the whole app wears glass. */
    val all: Boolean get() = enabled && tabs && everywhere && settings

    /** All Glass: every area on, or glass off entirely. */
    fun withAll(on: Boolean): GlassCustomization =
        copy(enabled = on, tabs = true, everywhere = true, settings = true)

    fun applies(area: GlassArea): Boolean = enabled && when (area) {
        GlassArea.TABS -> tabs
        GlassArea.EVERYWHERE -> everywhere
        GlassArea.SETTINGS -> settings
    }
}
