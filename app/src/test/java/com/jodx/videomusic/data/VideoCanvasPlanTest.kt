package com.jodx.videomusic.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCanvasPlanTest {
    private val fourMinutes = 240_000L

    @Test
    fun tooShortVideoGetsNoClips() {
        assertTrue(VideoCanvasPlan.clips(10_000, seed = 1).isEmpty())
    }

    @Test
    fun clipsAreInOrderInsideTheVideoAndSkipIntroAndOutro() {
        val clips = VideoCanvasPlan.clips(fourMinutes, seed = 42)
        assertTrue(clips.size in VideoCanvasPlan.MIN_CLIPS..VideoCanvasPlan.MAX_CLIPS)
        assertEquals(clips.sortedBy { it.startMs }, clips)
        clips.forEach {
            assertTrue(it.lengthMs in VideoCanvasPlan.MIN_CLIP_MS..VideoCanvasPlan.MAX_CLIP_MS)
            assertTrue(it.startMs >= fourMinutes / 10 - 1)
            assertTrue(it.endMs <= fourMinutes - fourMinutes * 12 / 100 + 1)
        }
        clips.zipWithNext().forEach { (a, b) -> assertTrue(a.endMs <= b.startMs) }
    }

    @Test
    fun clipCountIsRandomBetweenThreeAndTenAndAWeakNetworkCapsItAtFive() {
        val counts = (1..200).map { VideoCanvasPlan.clips(fourMinutes, seed = it).size }.toSet()
        assertTrue(counts.all { it in VideoCanvasPlan.MIN_CLIPS..VideoCanvasPlan.MAX_CLIPS })
        assertTrue("counts should vary with the seed: $counts", counts.size > 3)
        assertTrue(counts.max() > 8)
        (1..50).forEach {
            val weak = VideoCanvasPlan.clips(fourMinutes, seed = it, maxClips = VideoCanvasPlan.SLOW_NETWORK_MAX_CLIPS)
            assertTrue(weak.size in VideoCanvasPlan.MIN_CLIPS..VideoCanvasPlan.SLOW_NETWORK_MAX_CLIPS)
        }
        assertTrue(VideoCanvasPlan.clips(75_000, seed = 5).size >= VideoCanvasPlan.MIN_CLIPS)
    }

    @Test
    fun everySceneIsRandomlyFourToSixSecondsLong() {
        val lengths = (1..100).flatMap { VideoCanvasPlan.clips(fourMinutes, seed = it) }.map { it.lengthMs }
        assertTrue(lengths.all { it in 4_000L..6_000L })
        assertTrue("lengths should vary: ${lengths.toSet().size}", lengths.toSet().size > 20)
        assertTrue(lengths.min() < 4_400L && lengths.max() > 5_600L)
        // Clips of one cut do not all share one length.
        assertTrue(VideoCanvasPlan.clips(fourMinutes, seed = 9).map { it.lengthMs }.toSet().size > 1)
    }

    @Test
    fun differentSeedsGiveDifferentCuts() {
        assertTrue(VideoCanvasPlan.clips(fourMinutes, 1) != VideoCanvasPlan.clips(fourMinutes, 2))
    }

    @Test
    fun sameSeedGivesTheSameCut() {
        assertEquals(VideoCanvasPlan.clips(fourMinutes, 7), VideoCanvasPlan.clips(fourMinutes, 7))
    }

    @Test
    fun loudestStretchesAreChosenWhenAWaveformIsKnown() {
        // 100 bars over four minutes (2.4 s each); loud blocks near bars 30, 55 and 80.
        val bars = FloatArray(100) { 0.1f }
        for (b in listOf(30, 55, 80)) for (j in 0 until 3) bars[b + j] = 1f
        val loudStarts = listOf(30, 55, 80).map { it * 2_400L }
        var hits = 0
        for (seed in 1..40) {
            val clips = VideoCanvasPlan.clips(fourMinutes, seed = seed, energy = bars)
            assertTrue(clips.size >= 3)
            // Random among the best moments, so every cut still reaches at least one loud block.
            if (loudStarts.any { l -> clips.any { l + 3_600 > it.startMs && l < it.endMs } }) hits++
        }
        assertEquals(40, hits)
    }

    @Test
    fun aFlatWaveformFallsBackToTheEvenSpread() {
        val flat = FloatArray(100) { 0.5f }
        assertEquals(VideoCanvasPlan.clips(fourMinutes, 3), VideoCanvasPlan.clips(fourMinutes, 3, flat))
    }
}

class VideoCanvasSourceTest {
    private val song = Song(
        id = "abc", title = "Blinding Lights", artist = "The Weeknd", album = "After Hours",
        duration = 200_000, source = SongSource.YOUTUBE,
    )

    private fun video(id: String, title: String, channel: String, seconds: Long) = VideoItem(
        videoId = id, title = title, channelName = channel, thumbnailUrl = null,
        duration = seconds, viewCount = "",
    )

    @Test
    fun picksTheOfficialVideoOverLyricAndLiveUploads() {
        val picked = VideoCanvasSource.pick(
            song,
            listOf(
                video("lyr", "The Weeknd - Blinding Lights (Lyric Video)", "Fan", 201),
                video("live", "Blinding Lights (Live at SNL)", "The Weeknd", 230),
                video("mv", "The Weeknd - Blinding Lights (Official Video)", "TheWeekndVEVO", 262),
            )
        )
        assertEquals("mv", picked?.videoId)
    }

    @Test
    fun rejectsANamesakeBySomeoneElse() {
        val picked = VideoCanvasSource.pick(song, listOf(video("x", "Blinding Lights piano tutorial", "Pianist", 200)))
        assertEquals(null, picked)
    }

    @Test
    fun rejectsAVideoOfTheWrongLength() {
        val picked = VideoCanvasSource.pick(song, listOf(video("x", "The Weeknd - Blinding Lights (10 HOURS)", "The Weeknd", 36_000)))
        assertEquals(null, picked)
    }

    @Test
    fun cheapestPrefersNearest360pAvcAndSkipsHdrAndManifests() {
        val ladder = listOf(
            VideoQuality("1080p", "u1080", format = "mp4", codec = "avc1", height = 1080),
            VideoQuality("360p", "u360vp9", format = "webm", codec = "vp09", height = 360),
            VideoQuality("360p", "u360avc", format = "mp4", codec = "avc1", height = 360),
            VideoQuality("360p", "uhdr", height = 360, dynamicRange = VideoDynamicRange.HDR10),
            VideoQuality("auto", "manifest", isDASH = true, height = 360),
        )
        assertEquals("u360avc", VideoCanvasSource.cheapest(ladder)?.url)
    }

    @Test
    fun cheapestPrefersLowFpsVideoOnlyAndLowestBitrate() {
        val ladder = listOf(
            VideoQuality("360p", "https://x/a?clen=9000000&dur=100", format = "mp4", codec = "avc1", height = 360, frameRate = 60, audioUrl = "a"),
            VideoQuality("360p", "https://x/b?clen=9000000&dur=100", format = "mp4", codec = "avc1", height = 360, frameRate = 30),
            VideoQuality("360p", "https://x/c?clen=5000000&dur=100", format = "mp4", codec = "avc1", height = 360, frameRate = 30, audioUrl = "a"),
            VideoQuality("360p", "https://x/d?clen=3000000&dur=100", format = "mp4", codec = "avc1", height = 360, frameRate = 30, audioUrl = "a"),
        )
        assertEquals("https://x/d?clen=3000000&dur=100", VideoCanvasSource.cheapest(ladder)?.url)
    }

    @Test
    fun onlyTheOriginalReleaseBorrowsTheOfficialVideo() {
        fun song(title: String, artist: String = "The Weeknd") =
            Song(id = "i", title = title, artist = artist, album = "After Hours", duration = 200_000, source = SongSource.YOUTUBE)
        assertTrue(VideoCanvasSource.isOfficialRelease(song("Blinding Lights")))
        assertTrue(VideoCanvasSource.isOfficialRelease(song("Baby Doll (From \"Ragini MMS 2\")", "Meet Bros Anjjan, Kanika Kapoor")))
        assertTrue(!VideoCanvasSource.isOfficialRelease(song("Blinding Lights (Slowed + Reverb)")))
        assertTrue(!VideoCanvasSource.isOfficialRelease(song("Blinding Lights - Remix")))
        assertTrue(!VideoCanvasSource.isOfficialRelease(song("Blinding Lights (Lofi)")))
        assertTrue(!VideoCanvasSource.isOfficialRelease(song("Blinding Lights", artist = "DJ Someone")))
    }

    @Test
    fun aShortCommonTitleNeedsTheArtistToMatch() {
        val dil = song.copy(title = "Dil", artist = "Some Singer")
        val picked = VideoCanvasSource.pick(dil, listOf(video("x", "Dil - Other Film Full Song", "Random Channel", 200)))
        assertEquals(null, picked)
    }
}
