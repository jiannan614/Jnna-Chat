package uk.jnna.chat.ui.onboarding

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.jnna.chat.R
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy
import kotlin.math.cos
import kotlin.math.sin

/**
 * The onboarding wordmark, written rather than displayed.
 *
 * The first onboarding page used to play a bundled MP4 whose only content was the old "Agora"
 * lettering. Re-cutting that video was not an option, so the word is drawn here: it is revealed
 * left to right behind a moving edge with a pen glow riding it, the way a Latin word looks while
 * it is being written. Nothing lives in an asset any more, so the name, the weight and the accent
 * on the J are all editable here.
 */
@Composable
internal fun JnnaWordmarkHero(
    isDarkTheme: Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = LocalAgoraMotionPolicy.current
    val ink = if (isDarkTheme) Color.White else Color(0xFF101214)
    // The launcher icon is a silver chrome J on black, so the wordmark stays black-and-white:
    // the J keeps a metal gradient instead of being tinted with the theme accent.
    val chrome = if (isDarkTheme) {
        Brush.linearGradient(
            listOf(Color(0xFFFFFFFF), Color(0xFFC9CDD3), Color(0xFF8B9099), Color(0xFFF2F4F7)),
            start = Offset.Zero,
            end = Offset(120f, 180f),
        )
    } else {
        Brush.linearGradient(
            listOf(Color(0xFF0E1013), Color(0xFF444A52), Color(0xFF111316)),
            start = Offset.Zero,
            end = Offset(120f, 180f),
        )
    }

    val infinite = rememberInfiniteTransition(label = "wordmark")
    val cycle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            // A long hold after the final stroke: the word is the page's subject, and a loop that
            // restarts the instant it finishes reads as a loading indicator instead. The write
            // phase is deliberately unhurried — the wordmark is the first thing a user sees, and
            // a fast reveal read as a splash animation rather than as lettering.
            animation = tween(durationMillis = 7200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wordmarkCycle",
    )
    val written = if (motion.allowContinuousMotion) {
        // 0 → 0.74 writes the word; the flourish and the diamond arrive after it, so the mark is
        // finished before it rests instead of everything appearing at once.
        val t = (cycle / 0.74f).coerceIn(0f, 1f)
        t * t * (3f - 2f * t)
    } else {
        1f
    }
    val flourish = if (motion.allowContinuousMotion) {
        ((cycle - 0.74f) / 0.18f).coerceIn(0f, 1f)
    } else {
        1f
    }
    val sparkle = if (motion.allowContinuousMotion) {
        ((cycle - 0.86f) / 0.14f).coerceIn(0f, 1f)
    } else {
        1f
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                // A calligraphic script, written rather than set: Great Vibes' long swash on the
                // J is what makes the reveal read as pen-on-paper, and the chrome gradient keeps
                // it monochrome like the launcher mark.
                Text(
                    text = "Jnna",
                    style = TextStyle(brush = chrome),
                    fontFamily = FontFamily(Font(R.font.great_vibes)),
                    fontSize = 104.sp,
                    lineHeight = 112.sp,
                    modifier = Modifier
                        // Great Vibes' capital J carries a negative left bearing (-65/1000 em) and a
                        // deep swash below the baseline (-374/1000 em); without padding the pen-clip
                        // (clipRect defaults left/top/bottom to 0/size) shaves those strokes off.
                        .padding(horizontal = 24.dp, vertical = 16.dp)
                        .drawWithContent {
                            // Clipping to the pen position is what turns a static word into a written
                            // one, without authoring four glyph outlines by hand.
                            clipRect(right = size.width * written) {
                                this@drawWithContent.drawContent()
                            }
                        },
                )
                if (motion.allowContinuousMotion && written < 1f) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val x = size.width * written
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(ink.copy(alpha = 0.35f), Color.Transparent),
                                center = Offset(x, size.height * 0.52f),
                                radius = size.height * 0.34f,
                            ),
                            radius = size.height * 0.34f,
                            center = Offset(x, size.height * 0.52f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            // Embellishment: two hairlines drawn outwards with a small diamond at the centre, the
            // way a bookplate finishes a name. Kept thin and low-contrast on purpose.
            Canvas(modifier = Modifier.size(width = 210.dp, height = 16.dp)) {
                val cy = size.height / 2f
                val cx = size.width / 2f
                val gap = 9.dp.toPx()
                val reach = (size.width / 2f - 2.dp.toPx()) *
                    (0.35f + 0.65f * flourish)
                val alpha = 0.55f * flourish
                if (alpha > 0f) {
                    drawLine(
                        brush = Brush.horizontalGradient(
                            listOf(Color.Transparent, ink.copy(alpha = alpha)),
                        ),
                        start = Offset(cx - reach, cy),
                        end = Offset(cx - gap, cy),
                        strokeWidth = 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        brush = Brush.horizontalGradient(
                            listOf(ink.copy(alpha = alpha), Color.Transparent),
                        ),
                        start = Offset(cx + gap, cy),
                        end = Offset(cx + reach, cy),
                        strokeWidth = 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                if (sparkle > 0f) {
                    val r = 4.dp.toPx() * sparkle
                    val diamond = Path().apply {
                        moveTo(cx, cy - r)
                        lineTo(cx + r, cy)
                        lineTo(cx, cy + r)
                        lineTo(cx - r, cy)
                        close()
                    }
                    drawPath(diamond, color = ink.copy(alpha = 0.85f * sparkle))
                }
            }
        }
    }
}

/**
 * Three vendors orbiting the app mark: the page that explains "bring your own key", drawn as the
 * keys themselves.
 *
 * Same reasoning as [JnnaWordmarkHero]: the original was a video asset showing vendors this build
 * does not target. The centre is the J from the launcher icon, stroked rather than typeset so it
 * keeps its shape at any size.
 */
@Composable
internal fun KeyOrbitHero(
    modifier: Modifier = Modifier,
) {
    val motion = LocalAgoraMotionPolicy.current
    val scheme = MaterialTheme.colorScheme
    val infinite = rememberInfiniteTransition(label = "keyOrbit")
    val orbit by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbitAngle",
    )
    val angle = if (motion.allowContinuousMotion) orbit * 360f else 0f

    val satellites = remember {
        listOf(
            R.drawable.provider_deepseek to 270f,
            R.drawable.provider_qwen to 30f,
            R.drawable.provider_kimi to 150f,
        )
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val span = minOf(maxWidth, maxHeight)
        val orbitRadius = span * 0.30f
        val badgeRadius = span * 0.19f

        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val orbitPx = orbitRadius.toPx()
            val badgePx = badgeRadius.toPx()

            // Orbit hairline: shows the chips are circling the mark, not scattered near it.
            drawCircle(
                color = scheme.onSurface.copy(alpha = 0.07f),
                radius = orbitPx,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )

            // Monochrome badge: the launcher mark is chrome on black, so the hero never picks up
            // The mark itself is the launcher artwork, not a hand-drawn J: the icon already
            // carries the chrome loop, and a stroked letterform next to it looked like a second,
            // conflicting logo.
            drawCircle(
                color = scheme.onSurface.copy(alpha = 0.06f),
                radius = badgePx,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // The same calligraphic hand as the wordmark, printed as a single letter. The launcher
        // artwork was tried here and read as a second, busier logo inside the orbit.
        Box(
            modifier = Modifier
                .size(badgeRadius * 2)
                .clip(CircleShape)
                .background(scheme.onSurface.copy(alpha = 0.03f))
                .border(1.dp, scheme.onSurface.copy(alpha = 0.18f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "J",
                style = TextStyle(
                    brush = Brush.linearGradient(
                        listOf(
                            scheme.onSurface,
                            scheme.onSurface.copy(alpha = 0.55f),
                            scheme.onSurface,
                        ),
                    ),
                ),
                fontFamily = FontFamily(Font(R.font.great_vibes)),
                fontSize = (badgeRadius.value * 1.55f).sp,
                modifier = Modifier.offset(y = (-2).dp),
            )
        }

        satellites.forEach { (iconRes, startAngle) ->
            val radians = Math.toRadians((angle + startAngle).toDouble())
            Box(
                modifier = Modifier
                    .offset(
                        x = orbitRadius * cos(radians).toFloat(),
                        y = orbitRadius * sin(radians).toFloat(),
                    )
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHigh)
                    .border(
                        width = 1.dp,
                        color = scheme.onSurface.copy(alpha = 0.08f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = scheme.onSurface,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}
