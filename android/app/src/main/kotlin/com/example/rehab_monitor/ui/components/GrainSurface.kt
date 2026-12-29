package com.example.rehab_monitor.ui.components

import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush

object GrainSurfaceDefaults {
    val CalmStoneFallback: Color = Color(0xFFE5E4DE)
    const val DefaultGrainAlpha: Float = 0.08f

    fun isAgslSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        return sdkInt >= Build.VERSION_CODES.TIRAMISU
    }
}

const val REHAB_AGSL: String = """
uniform float2 uSize;

float hash21(float2 point) {
    point = fract(point * float2(123.34, 345.45));
    point += dot(point, point + 34.345);
    return fract(point.x * point.y);
}

float noise(float2 point) {
    float2 cell = floor(point);
    float2 local = fract(point);
    local = local * local * (3.0 - 2.0 * local);
    return mix(
        mix(hash21(cell), hash21(cell + float2(1.0, 0.0)), local.x),
        mix(hash21(cell + float2(0.0, 1.0)), hash21(cell + float2(1.0, 1.0)), local.x),
        local.y
    );
}

float fbm(float2 point) {
    float value = 0.0;
    float amplitude = 0.5;
    for (int octave = 0; octave < 4; octave++) {
        value += amplitude * noise(point);
        point *= 2.03;
        amplitude *= 0.5;
    }
    return value;
}

half4 main(float2 fragCoord) {
    if (uSize.x <= 0.0 || uSize.y <= 0.0) {
        return half4(0.0);
    }

    float2 uv = fragCoord / uSize;
    float warp = fbm(uv * 2.4 + float2(4.0, 7.0));
    float2 field = uv * 3.1 + float2(warp * 0.7, warp * -0.5);
    
    float sageField = smoothstep(0.36, 0.64, fbm(field + float2(3.0, 1.0)));
    float lilacField = smoothstep(0.40, 0.68, fbm(field * 0.85 + float2(8.0, 4.0)));
    float peachField = smoothstep(0.45, 0.73, fbm(field * 1.15 + float2(1.0, 9.0)));
    float grain = hash21(floor(fragCoord)) - 0.5;

    half3 color = half3(0.91, 0.89, 0.87);
    color = mix(color, half3(0.62, 0.74, 0.64), half(sageField * 0.62));
    color = mix(color, half3(0.72, 0.63, 0.84), half(lilacField * 0.58));
    color = mix(color, half3(0.96, 0.70, 0.58), half(peachField * 0.50));

    color += half3(grain * 0.055);

    return half4(color, 1.0);
}
"""

/**
 * Dual-Tier Organic Rehabilitation Background Surface:
 * - Tier 1 (API 33+): Hardware-accelerated AGSL RuntimeShader with dynamic uSize uniform.
 * - Tier 2 (API 24–32): Zero-allocation cached multi-stop radial gradients + 64KB procedural noise tile.
 * - Tier 3 (Fallback/Accessibility): Flat calm stone surface (Color(0xFFE5E4DE)).
 *
 * @param modifier Compose Modifier
 * @param grainAlpha Alpha intensity for the noise layer (default: 0.08f)
 * @param forceFallback If true, forces Tier 2 fallback regardless of SDK level (useful for testing)
 * @param content Composable slot inside BoxScope
 */
@Composable
fun GrainSurface(
    modifier: Modifier = Modifier,
    grainAlpha: Float = GrainSurfaceDefaults.DefaultGrainAlpha,
    forceFallback: Boolean = false,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val canUseAgsl = !forceFallback && GrainSurfaceDefaults.isAgslSupported()

    val runtimeShader: RuntimeShader? = remember(canUseAgsl) {
        if (canUseAgsl) {
            runCatching { RuntimeShader(REHAB_AGSL) }.getOrNull()
        } else {
            null
        }
    }

    if (runtimeShader != null) {
        // TIER 1: Android 13+ (API 33+) Hardware AGSL RuntimeShader
        Box(
            modifier = modifier.drawWithCache {
                if (size.width <= 0f || size.height <= 0f) {
                    return@drawWithCache onDrawBehind {}
                }
                runtimeShader.setFloatUniform("uSize", size.width, size.height)
                val brush = ShaderBrush(runtimeShader)
                onDrawBehind {
                    drawRect(brush = brush)
                }
            },
            content = content
        )
    } else {
        // TIER 2: Android 7.0–12L (API 24–32) Zero-Allocation Gradients + Procedural Noise
        val noiseGenerator = remember { ProceduralNoiseGenerator.DEFAULT_INSTANCE }
        val noiseBitmap = remember(noiseGenerator) {
            runCatching { noiseGenerator.getOrCreateBitmap() }.getOrNull()
        }
        val noiseShader = remember(noiseBitmap) {
            noiseBitmap?.let {
                runCatching { BitmapShader(it, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }.getOrNull()
            }
        }
        val noiseBrush = remember(noiseShader) {
            noiseShader?.let { ShaderBrush(it) }
        }

        Box(
            modifier = modifier
                .background(GrainSurfaceDefaults.CalmStoneFallback)
                .drawWithCache {
                    if (size.width <= 0f || size.height <= 0f) {
                        return@drawWithCache onDrawBehind {}
                    }

                    // ZERO-ALLOCATION AT 60 FPS:
                    // Radial gradient brushes are allocated ONLY when size changes, never in onDrawBehind.
                    val sageBrush = Brush.radialGradient(
                        colors = listOf(Color(0x9E9DBC9E), Color.Transparent),
                        center = Offset(size.width * 0.25f, size.height * 0.20f),
                        radius = size.width * 0.60f
                    )
                    val lilacBrush = Brush.radialGradient(
                        colors = listOf(Color(0x94B8A1D6), Color.Transparent),
                        center = Offset(size.width * 0.80f, size.height * 0.50f),
                        radius = size.width * 0.70f
                    )
                    val peachBrush = Brush.radialGradient(
                        colors = listOf(Color(0x80F5B394), Color.Transparent),
                        center = Offset(size.width * 0.40f, size.height * 0.85f),
                        radius = size.width * 0.65f
                    )

                    onDrawBehind {
                        drawRect(brush = sageBrush)
                        drawRect(brush = lilacBrush)
                        drawRect(brush = peachBrush)
                        if (noiseBrush != null) {
                            drawRect(
                                brush = noiseBrush,
                                alpha = grainAlpha,
                                blendMode = BlendMode.Overlay
                            )
                        }
                    }
                },
            content = content
        )
    }
}
