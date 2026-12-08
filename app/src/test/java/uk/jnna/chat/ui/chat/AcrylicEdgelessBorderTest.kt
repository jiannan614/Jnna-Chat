package uk.jnna.chat.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jnna.chat.ui.theme.AgoraTheme
import uk.jnna.chat.ui.theme.AppearanceEffects
import uk.jnna.chat.ui.theme.GlassIntent
import uk.jnna.chat.ui.theme.GlassStyle
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.ThemeMode
import uk.jnna.chat.ui.theme.acrylicSurface
import uk.jnna.chat.ui.theme.glassMaterialSpec

/**
 * Acrylic's 1 dp hairline is its only outline, so the drawer has to be able to switch it off.
 *
 * This renders the same plate twice — `edgeless = true` next to `edgeless = false` — and measures
 * the boundary. The second plate is the **control**: it proves the probe can see the hairline, so
 * a green first plate means the border is genuinely gone rather than invisible to the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AcrylicEdgelessBorderTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun edgelessDropsTheHairlineAndTheControlProvesItIsVisible() {
        compose.setContent {
            AgoraTheme(
                themeMode = ThemeMode.DARK,
                appearanceEffects = AppearanceEffects(
                    glassEnabled = true,
                    glassStyle = GlassStyle.ACRYLIC,
                ),
            ) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AcrylicPlate(edgeless = true)
                        AcrylicPlate(edgeless = false)
                    }
                }
            }
        }
        compose.waitForIdle()
        val bitmap = drawToBitmap()
        val y = bitmap.height / 2
        val plates = plateStarts(bitmap, y)
        assertTrue("expected two plates, found ${plates.size}", plates.size == 2)

        val edgelessPeak = boundaryPeak(bitmap, plates[0], y)
        val edgelessInner = innerLuminance(bitmap, plates[0], y)
        val borderedPeak = boundaryPeak(bitmap, plates[1], y)
        val borderedInner = innerLuminance(bitmap, plates[1], y)

        assertTrue(
            "control plate must show its hairline ($borderedPeak vs $borderedInner)",
            borderedPeak - borderedInner >= 8,
        )
        assertTrue(
            "edgeless acrylic still draws the 1 dp hairline ($edgelessPeak vs $edgelessInner)",
            edgelessPeak - edgelessInner <= 4,
        )
    }

    private fun drawToBitmap(): Bitmap {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        return bitmap
    }

    /** Left edge of every opaque run on the scanned row — the two plates, in order. */
    private fun plateStarts(bitmap: Bitmap, y: Int): List<Int> {
        val starts = mutableListOf<Int>()
        var runStart = -1
        for (x in 0 until bitmap.width) {
            val bright = luminance(bitmap.getPixel(x, y)) > 15
            if (bright && runStart < 0) {
                runStart = x
            } else if (!bright && runStart >= 0) {
                if (x - runStart > 100) starts += runStart
                runStart = -1
            }
        }
        if (runStart >= 0 && bitmap.width - runStart > 100) starts += runStart
        return starts
    }

    private fun boundaryPeak(bitmap: Bitmap, start: Int, y: Int): Double =
        (start until (start + 3).coerceAtMost(bitmap.width))
            .maxOf { luminance(bitmap.getPixel(it, y)) }

    private fun innerLuminance(bitmap: Bitmap, start: Int, y: Int): Double =
        ((start + 8) until (start + 14).coerceAtMost(bitmap.width))
            .map { luminance(bitmap.getPixel(it, y)) }
            .average()

    @androidx.compose.runtime.Composable
    private fun AcrylicPlate(edgeless: Boolean) {
        Box(
            modifier = Modifier
                .size(PlateSize)
                .acrylicSurface(
                    intent = GlassIntent(
                        shape = RectangleShape,
                        weight = GlassWeight.THICK,
                        fallbackColor = Color.Black,
                        tint = null,
                        interactive = false,
                        backdrop = false,
                        fill = true,
                        behindBlurred = false,
                        accentStrength = null,
                        refract = false,
                        magnify = null,
                        edgeless = edgeless,
                    ),
                    spec = glassMaterialSpec(GlassStyle.ACRYLIC),
                ),
        )
    }

    private companion object {
        val PlateSize = 160.dp
    }
}

private fun luminance(color: Int): Double {
    val r = (color shr 16) and 0xFF
    val g = (color shr 8) and 0xFF
    val b = color and 0xFF
    return (r * 299 + g * 587 + b * 114) / 1000.0
}
