package com.example.rehab_monitor.ui

import com.example.rehab_monitor.ui.components.GrainSurfaceDefaults
import com.example.rehab_monitor.ui.components.ProceduralNoiseGenerator
import com.example.rehab_monitor.ui.components.REHAB_AGSL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GrainSurfaceTest {

    @Test
    fun `noise tile has exact 64KB footprint and 256x256 dimensions`() {
        val generator = ProceduralNoiseGenerator(seed = 1337L)
        assertEquals(65536, generator.noiseTile.size)
        assertEquals(65536, ProceduralNoiseGenerator.TILE_BYTE_COUNT)
        assertEquals(256, ProceduralNoiseGenerator.TILE_SIZE)
    }

    @Test
    fun `noise generation is deterministic with identical seed`() {
        val genA = ProceduralNoiseGenerator(seed = 1337L)
        val genB = ProceduralNoiseGenerator(seed = 1337L)

        assertEquals(genA.noiseTile[0], genB.noiseTile[0])
        assertEquals(genA.noiseTile[1024], genB.noiseTile[1024])
        assertEquals(genA.noiseTile[65535], genB.noiseTile[65535])
        assertTrue(genA.noiseTile.contentEquals(genB.noiseTile))
    }

    @Test
    fun `different seeds produce distinct noise tiles`() {
        val genA = ProceduralNoiseGenerator(seed = 1337L)
        val genB = ProceduralNoiseGenerator(seed = 9999L)

        assertFalse(genA.noiseTile.contentEquals(genB.noiseTile))
    }

    @Test
    fun `noise tile values cover full 8-bit dynamic range`() {
        val generator = ProceduralNoiseGenerator(seed = 1337L)
        var minVal = Int.MAX_VALUE
        var maxVal = Int.MIN_VALUE

        for (byte in generator.noiseTile) {
            val uByte = byte.toInt() and 0xFF
            if (uByte < minVal) minVal = uByte
            if (uByte > maxVal) maxVal = uByte
        }

        assertTrue("Min value should be <= 10 (actual $minVal)", minVal <= 10)
        assertTrue("Max value should be >= 245 (actual $maxVal)", maxVal >= 245)
    }

    @Test
    fun `AGSL shader string contains required uniforms and syntax guards`() {
        assertTrue("Must declare uniform float2 uSize", REHAB_AGSL.contains("uniform float2 uSize;"))
        assertTrue("Must use half4 main entry point", REHAB_AGSL.contains("half4 main(float2 fragCoord)"))
        assertTrue("Must guard against non-positive dimensions", REHAB_AGSL.contains("if (uSize.x <= 0.0 || uSize.y <= 0.0)"))
        assertTrue("Must use 32-bit float for hash21", REHAB_AGSL.contains("float hash21(float2 point)"))
        assertTrue("Must perform explicit SkSL vector broadcast for grain", REHAB_AGSL.contains("color += half3(grain * 0.055);"))
        assertTrue("Must blend sage, lilac, and peach fields", REHAB_AGSL.contains("sageField") && REHAB_AGSL.contains("lilacField") && REHAB_AGSL.contains("peachField"))
    }

    @Test
    fun `AGSL support detection accurately distinguishes API levels`() {
        assertFalse("API 24 must not support AGSL", GrainSurfaceDefaults.isAgslSupported(24))
        assertFalse("API 30 must not support AGSL", GrainSurfaceDefaults.isAgslSupported(30))
        assertFalse("API 31 must not support AGSL", GrainSurfaceDefaults.isAgslSupported(31))
        assertFalse("API 32 must not support AGSL", GrainSurfaceDefaults.isAgslSupported(32))
        assertTrue("API 33 must support AGSL", GrainSurfaceDefaults.isAgslSupported(33))
        assertTrue("API 34 must support AGSL", GrainSurfaceDefaults.isAgslSupported(34))
    }

    @Test
    fun `fallback shader creation runs without crashing`() {
        val generator = ProceduralNoiseGenerator.DEFAULT_INSTANCE
        val shader = generator.createFallbackShader(1080f, 2400f)
        assertNotNull(shader)

        val zeroShader = generator.createFallbackShader(0f, 0f)
        assertNotNull(zeroShader)
    }
}
