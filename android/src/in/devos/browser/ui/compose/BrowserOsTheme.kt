package `in`.devos.browser.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.ui.Theme as LegacyTheme

@OptIn(ExperimentalTextApi::class)
val PlusJakartaSansFamily: FontFamily = FontFamily(
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.ExtraBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(800))
    )
)

val BrowserOsTypography: Typography = Typography(
    displaySmall = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.Bold, fontSize = 24.sp, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = (-0.15).sp),
    titleMedium = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 21.sp),
    titleSmall = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontFamily = PlusJakartaSansFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 0.5.sp)
)

object BrandPalette {
    val Red = Color(0xFFFF3030)
    val Orange = Color(0xFFFF914D)
    val Cyan = Color(0xFF00CBE5)
    val Emerald = Color(0xFF10B981)
    val Violet = Color(0xFFA78BFA)
    val Obsidian = Color(0xFF05060A)
    val DarkBg = Color(0xFF0D111A)
    val LightBg = Color(0xFFF2F4F8)

    val BrandGradient = Brush.horizontalGradient(listOf(Red, Orange))

    val Accents = listOf(Red, Orange, Cyan, Color(0xFF008F6B))
    val AccentNamesEn = listOf("Signal Red", "Flame Orange", "Electric Cyan", "Privacy Green")
    val AccentNamesHi = listOf("लाल", "नारंगी", "सियान", "हरा")
}

data class BrowserOsColors(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val border: Color,
    val text: Color,
    val textMuted: Color,
    val accent: Color,
    val isPrivate: Boolean,
    val cyanText: Color,
    val orangeText: Color,
    val emeraldText: Color
)

fun adaptiveTextColor(base: Color, isDark: Boolean): Color {
    if (isDark) return base
    return when (base) {
        BrandPalette.Cyan -> Color(0xFF006E7F)
        BrandPalette.Orange -> Color(0xFFB84A00)
        BrandPalette.Emerald -> Color(0xFF046C4E)
        else -> base
    }
}

val LocalBrowserOsColors = staticCompositionLocalOf {
    BrowserOsColors(
        isDark = true,
        bg = BrandPalette.Obsidian,
        surface = Color(0xFF131722),
        surfaceElevated = Color(0xFF1D2231),
        border = Color(0x1FFFFFFF),
        text = Color.White,
        textMuted = Color(0xFF9AA4B8),
        accent = BrandPalette.Red,
        isPrivate = false,
        cyanText = BrandPalette.Cyan,
        orangeText = BrandPalette.Orange,
        emeraldText = BrandPalette.Emerald
    )
}

@Composable
fun BrowserOsTheme(
    themeMode: Int,
    accentIdx: Int,
    isPrivate: Boolean = false,
    content: @Composable () -> Unit
) {
    val accent = BrandPalette.Accents[accentIdx.coerceIn(0, BrandPalette.Accents.lastIndex)]
    val isDark = themeMode != LegacyTheme.MODE_LIGHT
    val colors = if (themeMode == LegacyTheme.MODE_AMOLED) {
        BrowserOsColors(
            isDark = true,
            bg = BrandPalette.Obsidian,
            surface = Color(0xCC141822),
            surfaceElevated = Color(0xE61F2535),
            border = Color(0x1FFFFFFF),
            text = Color.White,
            textMuted = Color(0xFF9AA4B8),
            accent = accent,
            isPrivate = isPrivate,
            cyanText = BrandPalette.Cyan,
            orangeText = BrandPalette.Orange,
            emeraldText = BrandPalette.Emerald
        )
    } else if (themeMode == LegacyTheme.MODE_DARK) {
        BrowserOsColors(
            isDark = true,
            bg = BrandPalette.DarkBg,
            surface = Color(0xD8181D29),
            surfaceElevated = Color(0xEB22293A),
            border = Color(0x22FFFFFF),
            text = Color.White,
            textMuted = Color(0xFFA6B0C3),
            accent = accent,
            isPrivate = isPrivate,
            cyanText = BrandPalette.Cyan,
            orangeText = BrandPalette.Orange,
            emeraldText = BrandPalette.Emerald
        )
    } else {
        BrowserOsColors(
            isDark = false,
            bg = BrandPalette.LightBg,
            surface = Color(0xF5FFFFFF),
            surfaceElevated = Color(0xFFE9EDF5),
            border = Color(0x1A000000),
            text = Color(0xFF141720),
            textMuted = Color(0xFF5A6275),
            accent = accent,
            isPrivate = isPrivate,
            cyanText = Color(0xFF006E7F),
            orangeText = Color(0xFFB84A00),
            emeraldText = Color(0xFF046C4E)
        )
    }

    val m3Scheme = if (isDark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = BrandPalette.Cyan,
            background = colors.bg,
            surface = colors.surface,
            surfaceVariant = colors.surfaceElevated,
            onBackground = colors.text,
            onSurface = colors.text,
            onSurfaceVariant = colors.textMuted,
            outline = colors.border
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = BrandPalette.Cyan,
            background = colors.bg,
            surface = colors.surface,
            surfaceVariant = colors.surfaceElevated,
            onBackground = colors.text,
            onSurface = colors.text,
            onSurfaceVariant = colors.textMuted,
            outline = colors.border
        )
    }

    CompositionLocalProvider(LocalBrowserOsColors provides colors) {
        MaterialTheme(colorScheme = m3Scheme, typography = BrowserOsTypography, content = content)
    }
}

@Composable
fun AmbientScaffold(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val c = LocalBrowserOsColors.current
    val reduce = rememberReduceMotion()
    val drift = if (reduce) {
        0f
    } else {
        val infinite = rememberInfiniteTransition(label = "liquidAura")
        val phase by infinite.animateFloat(
            initialValue = -1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(14000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "auraPhase"
        )
        phase
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.bg)
            .drawBehind {
                val r = maxOf(size.width, size.height) * 0.56f
                val orb1 = if (c.isPrivate) BrandPalette.Cyan else BrandPalette.Red
                val orb2 = if (c.isPrivate) Color(0xFF3B82F6) else BrandPalette.Orange
                val orb3 = BrandPalette.Cyan
                val c1 = Offset(size.width * (0.16f + drift * 0.05f), size.height * (0.06f - drift * 0.02f))
                val c2 = Offset(size.width * (0.90f - drift * 0.06f), size.height * (0.17f + drift * 0.03f))
                val c3 = Offset(size.width * (0.50f + drift * 0.04f), size.height * 0.88f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(orb1.copy(alpha = if (c.isDark) 0.19f else 0.09f), Color.Transparent),
                        center = c1,
                        radius = r
                    ),
                    radius = r,
                    center = c1
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(orb2.copy(alpha = if (c.isDark) 0.14f else 0.07f), Color.Transparent),
                        center = c2,
                        radius = r * 0.85f
                    ),
                    radius = r * 0.85f,
                    center = c2
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(orb3.copy(alpha = if (c.isDark) 0.07f else 0.04f), Color.Transparent),
                        center = c3,
                        radius = r * 0.78f
                    ),
                    radius = r * 0.78f,
                    center = c3
                )
            },
        content = content
    )
}

@Composable
fun ComposeTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val c = LocalBrowserOsColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(
                painter = painterResource(R.drawable.back),
                contentDescription = "Back",
                tint = c.text,
                modifier = Modifier.size(22.dp)
            )
        }
        Column(modifier = Modifier.weight(1f).padding(start = 2.dp)) {
            Text(
                text = title,
                color = c.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
        }
        trailing()
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    radius: Dp = 20.dp,
    borderColor: Color? = null,
    backgroundColor: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = LocalBrowserOsColors.current
    val haptic = LocalHapticFeedback.current
    val reduce = rememberReduceMotion()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.968f else 1f,
        animationSpec = if (reduce) snap() else AppleSprings.Detent,
        label = "cardScale"
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .scale(scale)
            .clip(RoundedCornerShape(radius))
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = ripple(color = c.text.copy(alpha = 0.10f))
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    }
                } else Modifier
            ),
        shape = RoundedCornerShape(radius),
        color = backgroundColor ?: c.surface,
        border = BorderStroke(
            width = 0.85.dp,
            brush = appleSpecularBorder(c.isDark, borderColor)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val c = LocalBrowserOsColors.current
    val fg = adaptiveTextColor(color, c.isDark)
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = if (c.isDark) 0.16f else 0.14f))
            .padding(horizontal = 9.dp, vertical = 3.dp)
    ) {
        Text(
            text = text.uppercase(),
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun ScrollableDialogBody(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

@Composable
fun GradientActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val reduce = rememberReduceMotion()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.955f else 1f,
        animationSpec = if (reduce) snap() else AppleSprings.Detent,
        label = "btnScale"
    )
    Box(
        modifier = modifier
            .height(50.dp)
            .scale(scale)
            .clip(RoundedCornerShape(15.dp))
            .background(BrandPalette.BrandGradient)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = Color.White.copy(alpha = 0.25f))
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun TintedIconBadge(
    @DrawableRes iconRes: Int,
    color: Color,
    size: Dp = 38.dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(11.dp))
            .background(color.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(size * 0.54f)
        )
    }
}
