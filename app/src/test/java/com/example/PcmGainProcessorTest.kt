package com.example.recording

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmGainProcessorTest {
    @Test fun silenceRemainsSilent() {
        val samples = ShortArray(320)
        PcmGainProcessor().process(samples)
        assertTrue(samples.all { it == 0.toShort() })
    }

    @Test fun quietNoiseFloorIsNotAmplified() {
        val samples = ShortArray(320) { if (it % 2 == 0) 40 else -40 }
        val original = samples.copyOf()
        PcmGainProcessor().process(samples)
        assertArrayEquals(original, samples)
    }

    @Test fun quietSignalGainIsBounded() {
        val processor = PcmGainProcessor()
        repeat(8) {
            val samples = ShortArray(320) { if (it % 2 == 0) 400 else -400 }
            processor.process(samples)
            assertTrue(samples[0].toInt() in 400..1200)
            if (it == 7) assertEquals(1200, samples[0].toInt())
        }
    }

    @Test fun clippingProtectionPreservesZeroAndBoundsSamples() {
        val samples = shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE, 0, 20000)
        PcmGainProcessor().process(samples)
        assertTrue(samples.all { it.toInt() in -30000..30000 })
        assertEquals(0, samples[2].toInt())
    }

    @Test fun onlyRequestedRangeIsChanged() {
        val samples = shortArrayOf(10, 300, -300, 20)
        PcmGainProcessor().process(samples, 1, 2)
        assertEquals(10, samples[0].toInt())
        assertEquals(20, samples[3].toInt())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidRange() {
        PcmGainProcessor().process(ShortArray(4), -1, 2)
    }

    @Test fun emptyBufferIsSafe() {
        PcmGainProcessor().process(shortArrayOf())
    }
}
