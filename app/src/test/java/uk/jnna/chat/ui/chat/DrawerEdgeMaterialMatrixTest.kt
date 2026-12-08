package uk.jnna.chat.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jnna.chat.ui.theme.AgoraTheme
import uk.jnna.chat.ui.theme.AppearanceEffects
import uk.jnna.chat.ui.theme.ColorSchemePreset
import uk.jnna.chat.ui.theme.GlassFamily
import uk.jnna.chat.ui.theme.GlassStyle
import uk.jnna.chat.ui.theme.ThemeMode
import uk.jnna.chat.ui.theme.glassMaterialSpec

/**
 * The drawer's edge work, verified per material × light/dark × colour scheme.
 *
 * "无边缘" is a statement about pixels, so this test renders the real [DrawerPane] and reads the
 * bitmap instead of trusting that the right modifiers are present:
 *  - the last pixel of the right edge has to be the backdrop again (the fade reached zero);
 *  - the fade band must be a ramp, never a step (a step *is* the visible vertical line);
 *  - the top, left and bottom edges must not be brighter than the pane a few dp inside — that
 *    difference is exactly what a 1 dp hairline or a rim stroke looks like.
 *
 * The 20 dp overscan is why the last three can pass: the plate's outline is drawn off-screen.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawerEdgeMaterialMatrixTest(
    private val style: GlassStyle,
    private val dark: Boolean,
    private val preset: ColorSchemePreset,
) {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun paneHasNoRightSeamAndNoBorderOnTheOtherEdges() {
        val screenWidth = 411.dp
        val feather = drawerFeather(style, screenWidth)
        // The cap belongs to the family, not to a material name: a dense film needs the wider band,
        // a refracting pane dissolves in the narrower one. Reading it from the spec keeps this
        // assertion honest for every material added later.
        val cap = if (glassMaterialSpec(style).family == GlassFamily.FILM) 44.dp else 32.dp
        assertTrue("$style: feather is degenerate ($feather)", feather > 0.dp)
        assertTrue("$style: feather exceeds its cap ($feather)", feather <= cap)
        // A backdrop the pane can never be mistaken for: mid green, far from both a white-ish
        // light pane and a dark surface.
        val backdropArgb = Backdrop.toArgb()
        compose.setContent {
            AgoraTheme(
                themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT,
                colorSchemePreset = preset,
                appearanceEffects = AppearanceEffects(
                    glassEnabled = true,
                    glassStyle = style,
                ),
            ) {
                Box(modifier = Modifier.fillMaxSize().background(Backdrop)) {
                    DrawerPane(
                        drawerShape = RectangleShape,
                        feather = feather,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        // No content: this test is about the material's own edges.
                    }
                }
            }
        }
        compose.waitForIdle()
        val bitmap = drawToBitmap()

        val density = bitmap.width / screenWidth.value
        val featherPx = (feather.value * density).roundToInt()
        val midY = bitmap.height / 2

        // 1. The fade actually reaches zero at the very edge, showing the backdrop through.
        val edge = bitmap.getPixel(bitmap.width - 1, midY)
        assertTrue(
            "$style/$dark/$preset: right edge still shows the pane (${edge.hex()})",
            channelDelta(edge, backdropArgb) <= 6,
        )

        // 2. No step inside the band: a hard seam is a per-pixel jump of 40+.
        var previous = bitmap.getPixel((bitmap.width - featherPx - 2).coerceAtLeast(0), midY)
        var maxStep = 0
        for (x in (bitmap.width - featherPx - 1).coerceAtLeast(1) until bitmap.width) {
            val current = bitmap.getPixel(x, midY)
            maxStep = max(maxStep, channelDelta(previous, current))
            previous = current
        }
        assertTrue(
            "$style/$dark/$preset: feather contains a hard step ($maxStep)",
            maxStep <= 6,
        )

        // 3a. The plate has to actually reach the three overscanned edges. Without this, a plate
        // that fell short of the edge would "pass" the border check by showing bare backdrop.
        val centerX = bitmap.width / 2
        listOf(
            "top" to bitmap.getPixel(centerX, 0),
            "left" to bitmap.getPixel(0, midY),
            "bottom" to bitmap.getPixel(centerX, bitmap.height - 1),
        ).forEach { (edge, color) ->
            assertTrue(
                "$style/$dark/$preset: $edge edge is not covered by the pane (${color.hex()})",
                channelDelta(color, backdropArgb) > 4,
            )
        }

        // 3b. No border on the three overscanned edges: compare the first 4 px of each edge with
        // a band safely inside the plate.
        val topEdge = averageLuminance(bitmap, (0..3), centerX, vertical = true)
        val topInner = averageLuminance(bitmap, (10..14), centerX, vertical = true)
        assertTrue(
            "$style/$dark/$preset: top edge draws a border (${topEdge.diff(topInner)})",
            topEdge.diff(topInner) <= 6,
        )

        val leftEdge = averageLuminance(bitmap, (0..3), midY, vertical = false)
        val leftInner = averageLuminance(bitmap, (10..14), midY, vertical = false)
        assertTrue(
            "$style/$dark/$preset: left edge draws a border (${leftEdge.diff(leftInner)})",
            leftEdge.diff(leftInner) <= 6,
        )

        val bottomEdge = averageLuminance(bitmap, (0..3), centerX, vertical = true, fromEnd = true)
        val bottomInner = averageLuminance(bitmap, (10..14), centerX, vertical = true, fromEnd = true)
        assertTrue(
            "$style/$dark/$preset: bottom edge draws a border (${bottomEdge.diff(bottomInner)})",
            bottomEdge.diff(bottomInner) <= 6,
        )
    }

    private fun drawToBitmap(): Bitmap {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        return bitmap
    }

    private fun averageLuminance(
        bitmap: Bitmap,
        offsets: IntRange,
        fixed: Int,
        vertical: Boolean,
        fromEnd: Boolean = false,
    ): Double {
        val values = offsets.map { offset ->
            val position = if (fromEnd) {
                (if (vertical) bitmap.height else bitmap.width) - 1 - offset
            } else {
                offset
            }
            val x = if (vertical) fixed else position
            val y = if (vertical) position else fixed
            luminance(bitmap.getPixel(x, y))
        }
        return values.average()
    }

    companion object {
        /** Deliberately not a palette colour, so "pane is gone" cannot pass by coincidence. */
        private val Backdrop = Color(0xFF2F6B4F)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}-{2}")
        fun cases(): List<Array<Any>> = buildList {
            // Every material, both themes, two palettes that sit far apart in hue. A material added
            // to the table without a case here ships with its drawer edge unverified.
            GlassStyle.entries.forEach { style ->
                listOf(false, true).forEach { dark ->
                    listOf(
                        ColorSchemePreset.FOREST,
                        ColorSchemePreset.MIDNIGHT,
                    ).forEach { preset ->
                        add(arrayOf(style, dark, preset))
                    }
                }
            }
        }
    }
}

private fun luminance(color: Int): Double {
    val r = (color shr 16) and 0xFF
    val g = (color shr 8) and 0xFF
    val b = color and 0xFF
    return (r * 299 + g * 587 + b * 114) / 1000.0
}

private fun Double.diff(other: Double): Int = abs(this - other).roundToInt()

private fun channelDelta(a: Int, b: Int): Int = max(
    max(abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)), abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF))),
    abs((a and 0xFF) - (b and 0xFF)),
)

private fun Int.hex(): String = "#%08X".format(this)
