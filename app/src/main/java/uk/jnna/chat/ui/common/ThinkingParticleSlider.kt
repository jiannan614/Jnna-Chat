package uk.jnna.chat.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * One snow grain. Precomputed once so the animation is a pure function of [phase] and never
 * allocates per frame.
 */
private data class Snowflake(
    val start: Float,
    val speed: Float,
    val laneOffset: Float,
    val radiusPx: Float,
    val alpha: Float,
    val wobble: Float,
)

private const val FLAKE_COUNT = 64

/**
 * Effort selector drawn as a track swept by a blizzard.
 *
 * The stock Material slider reads as "one more setting"; the point of this one is to make the
 * effort level felt before it is read. Snow launches from the knob and travels right to left, and
 * the level drives three things at once: how fast the storm moves, how long each grain's streak is,
 * burns. At "off" a few dim grains drift; at the top level the fill is a hard sideways blizzard.
 *
 * The track stays a fixed dark grey in both themes — the contrast between "cold metal" and the
 * theme accent is what makes the fill legible without introducing another surface colour.
 */
@Composable
internal fun ThinkingParticleSlider(
    value: Float,
    maxValue: Int,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val density = androidx.compose.ui.platform.LocalDensity.current
    val safeMax = maxValue.coerceAtLeast(1)
    val fraction = (value / safeMax).coerceIn(0f, 1f)

    // The gesture block below is remembered by pointerInput and only restarts when [enabled] or
    // [safeMax] change, so the callbacks it captured would otherwise be frozen at the first
    // composition: the release handler kept committing the persisted value read at entry instead
    // of the dragged one, which snapped the knob back after every drag. Always read the latest
    // callbacks through rememberUpdatedState.
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)

    // Fixed seed: the grain layout is stable across recompositions, so the storm does not
    // reshuffle every time the level changes.
    val flakes = remember(density) {
        val random = Random(0x5EED)
        val small = 0.7f.dpPx(density)
        val large = 2.1f.dpPx(density)
        List(FLAKE_COUNT) {
            Snowflake(
                start = random.nextFloat(),
                speed = 0.55f + random.nextFloat() * 1.1f,
                laneOffset = (random.nextFloat() - 0.5f) * 0.92f,
                radiusPx = small + random.nextFloat() * (large - small),
                alpha = 0.30f + random.nextFloat() * 0.70f,
                wobble = random.nextFloat() * (2f * PI.toFloat()),
            )
        }
    }

    val intensity = fraction
    // Storm tempo: a lazy drift when thinking is off, a hard gale at the top stop.
    val cycleMs = (3200 - intensity * 2700f).roundToInt().coerceAtLeast(420)

    // Phase is advanced from the frame clock instead of an infinite transition.
    //
    // The transition restarts whenever its duration changes, and the duration follows the level, so
    // every drag event rescheduled the animation and the grains snapped back to the start — the
    // "sticks then jumps" feel while dragging. A clock-driven phase keeps running across level
    // changes and only changes how fast it advances. Both values are read inside the draw lambda,
    // so a moving storm invalidates drawing only, never composition.
    val phaseState = remember { mutableFloatStateOf(0f) }
    val intensityState = remember { mutableFloatStateOf(intensity) }
    SideEffect { intensityState.floatValue = intensity }

    val allowMotion = uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy.current.allowContinuousMotion
    LaunchedEffect(enabled, allowMotion) {
        if (!enabled || !allowMotion) return@LaunchedEffect
        var previous = 0L
        while (true) {
            withFrameNanos { now ->
                if (previous != 0L) {
                    val seconds = (now - previous) / 1_000_000_000f
                    val cycle = (3200 - intensityState.floatValue * 2700f).coerceAtLeast(420f)
                    phaseState.floatValue = (phaseState.floatValue + seconds * 1000f / cycle) % 1f
                }
                previous = now
            }
        }
    }

    val track = Color(0xFF23262A)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerInput(enabled, safeMax) {
                if (!enabled) return@pointerInput
                // awaitEachGesture instead of detectHorizontalDragGestures: a tap on a 36 dp tall
                // bar never crossed the touch slop, so the previous version felt dead unless the
                // finger travelled far enough. Here the first down positions the knob immediately
                // and every move follows, which is what a drag-select control should do.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fun emit(x: Float) {
                        val width = size.width.toFloat()
                        if (width <= 0f) return
                        currentOnValueChange((x / width).coerceIn(0f, 1f) * safeMax)
                    }
                    emit(down.position.x)
                    down.consume()
                    try {
                        drag(down.id) { change ->
                            emit(change.position.x)
                            change.consume()
                        }
                    } finally {
                        // A gesture can be cancelled (the card collapses, the pointer is stolen).
                        // Without this the release never committed and the knob sat on a stop the
                        // store never heard about, which looked like "only the first drag works".
                        currentOnValueChangeFinished()
                    }
                }
            }
    ) {
        val trackHeight = 14.dp.toPx()
        val knobRadiusPx = 11.dp.toPx()
        val top = (size.height - trackHeight) / 2f
        val centerY = top + trackHeight / 2f
        val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
        val trackWidth = size.width
        val filledWidth = (trackWidth * fraction).coerceAtLeast(trackHeight)

        // Base track: dark grey in both themes so the accent fill always reads as "hot".
        drawRoundRect(
            color = track,
            topLeft = Offset(0f, top),
            size = Size(trackWidth, trackHeight),
            cornerRadius = radius,
        )

        // Filled region: a subtle vertical gradient keeps it from looking like flat paint.
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    accent.copy(alpha = if (enabled) 1f else 0.45f),
                    accent.copy(alpha = if (enabled) 0.72f else 0.3f),
                ),
                startY = top,
                endY = top + trackHeight,
            ),
            topLeft = Offset(0f, top),
            size = Size(filledWidth, trackHeight),
            cornerRadius = radius,
        )

        // Blizzard. Each grain is a rounded streak whose length and brightness follow the level:
        // slow fat dots at low effort, long bright dashes at high effort. The vertical wobble
        // stops the grains from reading as beads threaded on the centre line.
        val streakBase = 1.2.dp.toPx() + intensity * 7.5.dp.toPx()
        val brightness = 0.25f + intensity * 0.75f
        // The storm lives in the filled region, one cap-width in from each end. Grains used to sit
        // on the rounded caps instead of falling inside the track.
        val stormLeft = trackHeight * 1.05f
        val stormRight = (filledWidth - trackHeight * 0.25f).coerceAtLeast(stormLeft)
        val phase = phaseState.floatValue
        flakes.forEach { flake ->
            val travel = ((flake.start + phase * flake.speed) % 1f + 1f) % 1f
            // Reverse the travel direction: grains now launch from the knob (right) and drift
            // leftward, so the storm reads as emanating from the thumb's position.
            val x = stormRight - travel * (stormRight - stormLeft)
            val wobble = sin(travel * (2f * PI.toFloat()) + flake.wobble) * trackHeight * 0.14f
            val y = centerY + flake.laneOffset * trackHeight * 0.42f + wobble
            // Grains dissolve as they reach the left edge (the direction of travel) instead of
            // popping out of existence.
            val edgeFade = (1f - travel).coerceIn(0f, 1f).let { it * it * 0.75f + 0.25f }
            val alpha = (flake.alpha * brightness * edgeFade).coerceIn(0f, 1f)
            if (alpha <= 0.01f) return@forEach
            drawLine(
                color = Color.White.copy(alpha = alpha),
                start = Offset(x - streakBase * flake.speed * 0.5f, y),
                end = Offset(x + streakBase * flake.speed * 0.5f, y),
                strokeWidth = flake.radiusPx,
                cap = StrokeCap.Round,
            )
        }

        // Leading highlight: a soft white bloom where the fill ends, the "fluid front".
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.22f + 0.3f * intensity),
                    Color.Transparent,
                ),
                center = Offset(filledWidth, centerY),
                radius = trackHeight * 1.5f,
            ),
            radius = trackHeight * 1.5f,
            center = Offset(filledWidth, centerY),
        )

        // Knob: plain white disc, matching the reference layout's emphasis on the bar itself.
        val knobX = filledWidth.coerceIn(knobRadiusPx, trackWidth - knobRadiusPx)
        drawCircle(
            color = Color.White.copy(alpha = if (enabled) 1f else 0.55f),
            radius = knobRadiusPx,
            center = Offset(knobX, centerY),
        )
        drawCircle(
            color = accent.copy(alpha = 0.9f),
            radius = knobRadiusPx * 0.42f,
            center = Offset(knobX, centerY),
        )
    }
}

/** Dp → px without pulling Density into the data class above. */
private fun Float.dpPx(density: androidx.compose.ui.unit.Density): Float =
    with(density) { dp.toPx() }
