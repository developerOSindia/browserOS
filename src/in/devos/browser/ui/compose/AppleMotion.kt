package `in`.devos.browser.ui.compose

import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Apple HIG-inspired motion curves, haptics, and Liquid Glass helpers.
 * Respects system Reduce Motion (ANIMATOR_DURATION_SCALE == 0).
 */
object AppleSprings {
    /** Fluid navigation & sheet glide (critically-damped iOS feel). */
    val Fluid = spring<Float>(dampingRatio = 0.86f, stiffness = 340f)
    /** Fast crisp press & pill snap. */
    val Snappy = spring<Float>(dampingRatio = 0.78f, stiffness = 540f)
    /** Gentle tactile detent bounce. */
    val Detent = spring<Float>(dampingRatio = 0.62f, stiffness = 480f)
    /** Sliding segmented-control Dp spring. */
    val PillDp = spring<Dp>(dampingRatio = 0.80f, stiffness = 420f)
}

@Composable
fun rememberReduceMotion(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) {
        try {
            val appReduced = ctx.getSharedPreferences("devos_browser_prefs", android.content.Context.MODE_PRIVATE)
                .getBoolean("reduced_motion", false)
            val sysZero = Settings.Global.getFloat(
                ctx.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
            appReduced || sysZero
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Subtle staggered Apple-style arrival (GPU graphicsLayer only: zero layout shifts).
 * Capped at index 6 so long lists appear immediately without lag.
 */
fun Modifier.appleAppear(index: Int = 0): Modifier = composed {
    val reduce = rememberReduceMotion()
    var visible by remember { mutableStateOf(reduce) }
    val delayMs = (index.coerceAtMost(6) * 38L)

    LaunchedEffect(Unit) {
        if (!reduce) {
            if (delayMs > 0L) delay(delayMs)
            visible = true
        }
    }

    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (reduce) snap() else tween(260, easing = FastOutSlowInEasing),
        label = "appearAlpha"
    )
    val offsetY by animateFloatAsState(
        targetValue = if (visible) 0f else 26f,
        animationSpec = if (reduce) snap() else AppleSprings.Fluid,
        label = "appearY"
    )
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.965f,
        animationSpec = if (reduce) snap() else AppleSprings.Fluid,
        label = "appearScale"
    )

    graphicsLayer {
        this.alpha = alpha
        this.translationY = offsetY
        this.scaleX = scale
        this.scaleY = scale
    }
}

/**
 * Subtle top-edge Liquid Glass specular rim brush (pure vector, zero bitmap blur overhead).
 */
fun appleSpecularBorder(isDark: Boolean, accentTint: Color? = null): Brush {
    if (accentTint != null) {
        return Brush.verticalGradient(
            listOf(
                accentTint.copy(alpha = if (isDark) 0.55f else 0.45f),
                accentTint.copy(alpha = if (isDark) 0.22f else 0.18f)
            )
        )
    }
    return if (isDark) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.24f),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.04f)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.95f),
                Color.Black.copy(alpha = 0.08f)
            )
        )
    }
}

/**
 * Authentic iOS UISegmentedControl with a spring-animated floating glass thumb + micro-haptics.
 */
@Composable
fun AppleSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 42.dp,
    useBrandGradient: Boolean = false
) {
    if (options.isEmpty()) return
    val c = LocalBrowserOsColors.current
    val haptic = LocalHapticFeedback.current
    val reduce = rememberReduceMotion()
    val safeIdx = selectedIndex.coerceIn(0, options.lastIndex)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(13.dp))
            .background(if (c.isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.055f))
            .padding(3.dp)
    ) {
        val segWidth = maxWidth / options.size
        val thumbOffset by animateDpAsState(
            targetValue = segWidth * safeIdx,
            animationSpec = if (reduce) snap() else AppleSprings.PillDp,
            label = "segThumbOffset"
        )

        // Sliding liquid glass thumb
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(segWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(10.dp))
                .then(
                    if (useBrandGradient) {
                        Modifier.background(BrandPalette.BrandGradient)
                    } else {
                        Modifier.background(
                            if (c.isDark) Color.White.copy(alpha = 0.16f) else Color.White
                        )
                    }
                )
        ) {
            if (!useBrandGradient) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(10.dp),
                    color = Color.Transparent,
                    border = BorderStroke(0.75.dp, appleSpecularBorder(c.isDark))
                ) {}
            }
        }

        Row(modifier = Modifier.fillMaxSize()) {
            options.forEachIndexed { idx, label ->
                val active = idx == safeIdx
                val interaction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = interaction,
                            indication = null
                        ) {
                            if (idx != safeIdx) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(idx)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = when {
                            active && useBrandGradient -> Color.White
                            active -> c.text
                            else -> c.textMuted
                        },
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Breathing live status indicator dot (Apple Intelligence / active on-device model feel).
 */
@Composable
fun ApplePulseDot(
    color: Color,
    size: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    val reduce = rememberReduceMotion()
    val scale = if (reduce) {
        1f
    } else {
        val transition = rememberInfiniteTransition(label = "pulseDot")
        val animated by transition.animateFloat(
            initialValue = 0.85f,
            targetValue = 1.45f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dotRingScale"
        )
        animated
    }
    Box(modifier = modifier.size(size * 1.8f), contentAlignment = Alignment.Center) {
        if (!reduce) {
            Box(
                modifier = Modifier
                    .size(size)
                    .scale(scale)
                    .clip(CircleShape)
                    .background(color.copy(alpha = 0.30f))
            )
        }
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(color)
        )
    }
}

/**
 * Smooth iOS-style AI thinking indicator dots (used during streaming start).
 */
@Composable
fun AppleTypingDots(
    color: Color = BrandPalette.Cyan,
    modifier: Modifier = Modifier
) {
    val reduce = rememberReduceMotion()
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (reduce) {
            repeat(3) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(color.copy(alpha = 0.7f))
                )
            }
        } else {
            val transition = rememberInfiniteTransition(label = "typingDots")
            repeat(3) { idx ->
                val bounce by transition.animateFloat(
                    initialValue = 0.45f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(550, delayMillis = idx * 140, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "dot$idx"
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .graphicsLayer {
                            alpha = bounce
                            translationY = (1f - bounce) * -6f
                        }
                        .clip(CircleShape)
                        .background(color)
                )
            }
        }
    }
}
