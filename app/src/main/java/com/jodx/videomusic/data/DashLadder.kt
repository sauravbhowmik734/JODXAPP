package com.jodx.videomusic.data

/** One whole-file rendition with the byte ranges DASH needs to cut it into segments. */
data class DashTrack(
    val url: String,
    val itag: Int,
    val mimeType: String,
    val codecs: String,
    val bitrate: Int,
    val width: Int,
    val height: Int,
    val frameRate: Int,
    val initRange: String,
    val indexRange: String,
    val durationMs: Long,
    val isHdr: Boolean,
)

/**
 * Every rendition of one /player response, so the player can hold them all in
 * one manifest and change resolution without dropping what it has buffered.
 */
data class DashLadder(val video: List<DashTrack>, val audio: List<DashTrack>) {

    /**
     * The video renditions that can switch seamlessly with [width] x [height]:
     * one container and one dynamic range, one per size. VP9 is preferred
     * because it is the family that usually reaches from 144p to 2160p.
     */
    fun family(width: Int, height: Int, isHdr: Boolean): List<DashTrack> =
        video.filter { it.isHdr == isHdr }
            .groupBy { it.mimeType }
            .values
            .map { list -> list.sortedByDescending { it.bitrate }.distinctBy { it.width to it.height } }
            .filter { list -> list.any { it.width == width && it.height == height } }
            .maxWithOrNull(
                compareBy<List<DashTrack>>({ it.size }, { if (it.first().mimeType == "video/webm") 1 else 0 })
            )
            .orEmpty()

    /** A static MPD holding [videos] and the one [sound]. */
    fun manifest(videos: List<DashTrack>, sound: DashTrack): String {
        fun esc(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;")
        fun representation(track: DashTrack, size: String) =
            "<Representation id=\"${track.itag}\" codecs=\"${esc(track.codecs)}\" " +
                "bandwidth=\"${track.bitrate}\"$size><BaseURL>${esc(track.url)}</BaseURL>" +
                "<SegmentBase indexRange=\"${track.indexRange}\">" +
                "<Initialization range=\"${track.initRange}\"/></SegmentBase></Representation>"

        val seconds = (videos.maxOf { it.durationMs }.coerceAtLeast(sound.durationMs)) / 1000.0
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
            append("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"static\" ")
            append("profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\" minBufferTime=\"PT1.5S\" ")
            append("mediaPresentationDuration=\"PT${seconds}S\"><Period>")
            append("<AdaptationSet id=\"0\" contentType=\"video\" mimeType=\"${videos.first().mimeType}\" ")
            append("subsegmentAlignment=\"true\">")
            videos.forEach {
                append(representation(it, " width=\"${it.width}\" height=\"${it.height}\" frameRate=\"${it.frameRate}\""))
            }
            append("</AdaptationSet>")
            append("<AdaptationSet id=\"1\" contentType=\"audio\" mimeType=\"${sound.mimeType}\">")
            append(representation(sound, ""))
            append("</AdaptationSet></Period></MPD>")
        }
    }
}
