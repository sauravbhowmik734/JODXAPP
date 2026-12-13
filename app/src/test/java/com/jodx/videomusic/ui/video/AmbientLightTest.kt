package com.jodx.videomusic.ui.video

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AmbientLightTest {
    @Test
    fun landscapeVideoInPortraitWindowLeavesBarsAboveAndBelow() {
        val rect = AmbientLight.fittedRect(Size(1080f, 2400f), 16f / 9f)
        assertNotNull(rect)
        assertEquals(1080f, rect!!.width, 0.5f)
        assertEquals(607.5f, rect.height, 0.5f)
        assertEquals((2400f - rect.height) / 2f, rect.top, 0.5f)
    }

    @Test
    fun videoThatFillsTheWindowHasNothingToLight() {
        assertNull(AmbientLight.fittedRect(Size(1920f, 1080f), 16f / 9f))
    }

    @Test
    fun unknownShapeHasNothingToLight() {
        assertNull(AmbientLight.fittedRect(Size(1080f, 2400f), null))
    }

    @Test
    fun levelsAreClampedAndOrdered() {
        assertEquals(AmbientLight.sampleMs(0) > AmbientLight.sampleMs(4), true)
        assertEquals(AmbientLight.glideMs(0) > AmbientLight.glideMs(4), true)
        assertEquals(AmbientLight.reach(0) < AmbientLight.reach(2), true)
        assertEquals(AmbientLight.sampleMs(99), AmbientLight.sampleMs(4))
    }
}
