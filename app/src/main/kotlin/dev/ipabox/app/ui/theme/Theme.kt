// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app.ui.theme

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.Html
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.annotation.StringRes
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.ipabox.app.ContainerSettings
import kotlinx.coroutines.launch

@Immutable
data class IpaBoxStatusColors(
    val ok: Color,
    val warning: Color,
    val error: Color,
)

@Immutable
data class AppleColors(
    val groupedBackground: Color,
    val cellBackground: Color,
    val elevatedBackground: Color,
    val secondaryGroupedFill: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val quaternaryLabel: Color,
    val separator: Color,
    val accent: Color,
    val accentFill: Color,
    val accentText: Color,
    val green: Color,
    val greenText: Color,
    val orange: Color,
    val orangeText: Color,
    val red: Color,
    val redFill: Color,
    val redText: Color,
    val indigo: Color,
    val purple: Color,
    val teal: Color,
    val gray: Color,
    val fill: Color,
    val secondaryFill: Color,
    val segmentTrack: Color,
    val segmentSelected: Color,
    val switchOff: Color,
    val barBackground: Color,
    val alertBackground: Color,
    val glassBackground: Color,
    val glassBorder: Color,
    val glassHighlight: Color,
    val isDark: Boolean,
)

val AppleLightColors = AppleColors(
    groupedBackground = Color(0xFFF2F2F7),
    cellBackground = Color(0xFFFFFFFF),
    elevatedBackground = Color(0xFFFFFFFF),
    secondaryGroupedFill = Color(0xFFE5E5EA),
    label = Color(0xFF000000),
    secondaryLabel = Color(0xBA3C3C43), // rgba(60,60,67,0.73), >= 4.5:1 on #FFFFFF and #F2F2F7
    tertiaryLabel = Color(0x4D3C3C43), // decorative chevrons only
    quaternaryLabel = Color(0x2E3C3C43), // sheet grabber
    separator = Color(0x243C3C43), // crisp 14% hairline at 3x DPR
    accent = Color(0xFF007AFF),
    accentFill = Color(0xFF0071EC), // white text >= 4.5:1
    accentText = Color(0xFF0062CE), // >= 4.5:1 on cell/grouped/tinted fills
    green = Color(0xFF34C759),
    greenText = Color(0xFF146C2E), // >= 4.5:1 on white (6.53:1) and secondaryFill/grouped (5.11:1)
    orange = Color(0xFFFF9500),
    orangeText = Color(0xFFB25900), // >= 4.5:1 on light surfaces
    red = Color(0xFFFF3B30),
    redFill = Color(0xFFDE332A), // white text >= 4.5:1
    redText = Color(0xFFC82820), // >= 4.5:1 on light surfaces
    indigo = Color(0xFF5856D6),
    purple = Color(0xFFAF52DE),
    teal = Color(0xFF30B0C7),
    gray = Color(0xFF8E8E93),
    fill = Color(0x33787880), // 20%
    secondaryFill = Color(0x1F787880), // 12%
    segmentTrack = Color(0x1F767680), // 12%
    segmentSelected = Color(0xFFFFFFFF),
    switchOff = Color(0xFFE9E9EB),
    barBackground = Color(0xFFFAFBFD),
    alertBackground = Color(0xFFFFFFFF),
    glassBackground = Color(0xF2FFFFFF), // 95% crisp frosted white
    glassBorder = Color(0x1F000000),
    glassHighlight = Color(0xCCFFFFFF),
    isDark = false,
)

val AppleDarkColors = AppleColors(
    groupedBackground = Color(0xFF000000),
    cellBackground = Color(0xFF1C1C1E),
    elevatedBackground = Color(0xFF2C2C2E),
    secondaryGroupedFill = Color(0xFF2C2C2E),
    label = Color(0xFFFFFFFF),
    secondaryLabel = Color(0x99EBEBF5), // rgba(235,235,245,0.60), >= 4.5:1 on #1C1C1E and #000000
    tertiaryLabel = Color(0x4DEBEBF5), // decorative chevrons only
    quaternaryLabel = Color(0x29EBEBF5), // sheet grabber
    separator = Color(0x55545458), // crisp 33% dark hairline
    accent = Color(0xFF0A84FF),
    accentFill = Color(0xFF0974DF), // white text >= 4.5:1
    accentText = Color(0xFF3F9EFF), // >= 4.5:1 on dark surfaces
    green = Color(0xFF30D158),
    greenText = Color(0xFF30D158),
    orange = Color(0xFFFF9F0A),
    orangeText = Color(0xFFFF9F0A),
    red = Color(0xFFFF453A),
    redFill = Color(0xFFD83B31), // white text >= 4.5:1
    redText = Color(0xFFFF5B52),
    indigo = Color(0xFF5E5CE6),
    purple = Color(0xFFBF5AF2),
    teal = Color(0xFF40C8E0),
    gray = Color(0xFF8E8E93),
    fill = Color(0x5C787880), // 36%
    secondaryFill = Color(0x3D787880), // 24%
    segmentTrack = Color(0x3D767680), // 24%
    segmentSelected = Color(0xFF636366),
    switchOff = Color(0xFF39393D),
    barBackground = Color(0xFF121214),
    alertBackground = Color(0xFF1C1C1E),
    glassBackground = Color(0xED1E1E22), // 93% deep frosted graphite
    glassBorder = Color(0x28FFFFFF),
    glassHighlight = Color(0x26FFFFFF),
    isDark = true,
)

private val DarkStatusColors = IpaBoxStatusColors(
    ok = Color(0xFF30D158),
    warning = Color(0xFFFF9F0A),
    error = Color(0xFFFF5B52),
)

private val LightStatusColors = IpaBoxStatusColors(
    ok = Color(0xFF146C2E),
    warning = Color(0xFFB25900),
    error = Color(0xFFC82820),
)

val LocalStatusColors = staticCompositionLocalOf { DarkStatusColors }
val LocalAppleColors = staticCompositionLocalOf { AppleDarkColors }
private val LocalInAppleGroup = compositionLocalOf { false }

private val AppleDarkColorScheme = darkColorScheme(
    primary = AppleDarkColors.accentFill,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0E2A47),
    onPrimaryContainer = AppleDarkColors.accentText,
    secondary = Color(0xFFAEAEB2),
    onSecondary = Color(0xFF1C1C1E),
    secondaryContainer = Color(0xFF2C2C2E),
    onSecondaryContainer = AppleDarkColors.label,
    tertiary = AppleDarkColors.indigo,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF262452),
    onTertiaryContainer = Color(0xFFC2C0FF),
    error = AppleDarkColors.redFill,
    onError = Color.White,
    errorContainer = Color(0xFF4A1816),
    onErrorContainer = AppleDarkColors.redText,
    background = AppleDarkColors.groupedBackground,
    onBackground = AppleDarkColors.label,
    surface = AppleDarkColors.groupedBackground,
    onSurface = AppleDarkColors.label,
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = AppleDarkColors.secondaryLabel,
    outline = AppleDarkColors.gray,
    outlineVariant = AppleDarkColors.separator,
    surfaceContainerLowest = AppleDarkColors.cellBackground,
    surfaceContainerLow = AppleDarkColors.cellBackground,
    surfaceContainer = AppleDarkColors.cellBackground,
    surfaceContainerHigh = AppleDarkColors.secondaryGroupedFill,
    surfaceContainerHighest = Color(0xFF3A3A3C),
)

private val AppleLightColorScheme = lightColorScheme(
    primary = AppleLightColors.accentFill,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3F0FF),
    onPrimaryContainer = AppleLightColors.accentText,
    secondary = Color(0xFF48484F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8E8ED),
    onSecondaryContainer = AppleLightColors.label,
    tertiary = AppleLightColors.indigo,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFECEBFF),
    onTertiaryContainer = Color(0xFF3E3CA8),
    error = AppleLightColors.redFill,
    onError = Color.White,
    errorContainer = Color(0xFFFFE5E3),
    onErrorContainer = AppleLightColors.redText,
    background = AppleLightColors.groupedBackground,
    onBackground = AppleLightColors.label,
    surface = AppleLightColors.groupedBackground,
    onSurface = AppleLightColors.label,
    surfaceVariant = Color(0xFFE5E5EA),
    onSurfaceVariant = AppleLightColors.secondaryLabel,
    outline = AppleLightColors.gray,
    outlineVariant = AppleLightColors.separator,
    surfaceContainerLowest = AppleLightColors.cellBackground,
    surfaceContainerLow = AppleLightColors.cellBackground,
    surfaceContainer = AppleLightColors.cellBackground,
    surfaceContainerHigh = AppleLightColors.secondaryGroupedFill,
    surfaceContainerHighest = Color(0xFFD1D1D6),
)

private val IpaBoxShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

// CJK-balanced iOS Dynamic Type scale in sp (>= 11.sp minimum per typography.md)
private val IpaBoxTypography = Typography(
    displayLarge = TextStyle(
        fontSize = 52.sp,
        lineHeight = 58.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
    ),
    headlineLarge = TextStyle(
        fontSize = 30.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.4).sp,
    ),
    headlineMedium = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp,
    ),
    headlineSmall = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontSize = 18.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.15).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 16.5.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontSize = 14.5.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp,
    ),
    bodyLarge = TextStyle(
        fontSize = 15.5.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.sp,
    ),
    bodySmall = TextStyle(
        fontSize = 12.5.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.sp,
    ),
    labelLarge = TextStyle(
        fontSize = 14.5.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.1.sp,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 13.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.1.sp,
    ),
)

/**
 * Returns the corner shape for an item inside an iOS inset-grouped list.
 * Outer items carry 18.dp corners; interior items stay flush.
 */
fun expressiveGroupShape(index: Int, count: Int): RoundedCornerShape {
    val outer = 18.dp
    val inner = 0.dp
    if (count <= 1) return RoundedCornerShape(outer)
    return when (index) {
        0 -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        count - 1 -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> RoundedCornerShape(inner)
    }
}

/**
 * Flat instant press highlight matching UIKit cell/control selection — zero circular Material ripple.
 */
object IosPressIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        IosPressNode(interactionSource)

    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = System.identityHashCode(this)

    private class IosPressNode(
        private val interactionSource: InteractionSource,
    ) : Modifier.Node(), DrawModifierNode {
        private var isPressed = false

        override fun onAttach() {
            coroutineScope.launch {
                interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> {
                            isPressed = true
                            invalidateDraw()
                        }
                        is PressInteraction.Release, is PressInteraction.Cancel -> {
                            isPressed = false
                            invalidateDraw()
                        }
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (isPressed) {
                drawRect(color = Color(0x1E787880))
            }
        }
    }
}

@Composable
fun ExpressiveGroupItem(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Unspecified,
    dividerStartIndent: Dp = 16.dp,
    content: @Composable () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    if (LocalInAppleGroup.current) {
        Column(modifier = modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .let {
                        if (containerColor != Color.Unspecified) it.background(containerColor) else it
                    },
            ) {
                content()
            }
            if (index < count - 1) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = apple.separator,
                    modifier = Modifier.padding(start = dividerStartIndent),
                )
            }
        }
    } else {
        Surface(
            shape = expressiveGroupShape(index, count),
            color = if (containerColor != Color.Unspecified) containerColor else apple.cellBackground,
            contentColor = apple.label,
            modifier = modifier.fillMaxWidth(),
        ) {
            content()
        }
    }
}

@Composable
fun ExpressiveListGroup(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = apple.cellBackground,
        contentColor = apple.label,
        modifier = modifier.fillMaxWidth(),
    ) {
        CompositionLocalProvider(LocalInAppleGroup provides true) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

object IpaBoxThemeTokens {
    val status: IpaBoxStatusColors
        @Composable
        @ReadOnlyComposable
        get() = LocalStatusColors.current

    val apple: AppleColors
        @Composable
        @ReadOnlyComposable
        get() = LocalAppleColors.current
}

object AppThemeState {
    private var initialized = false
    private val modeState = mutableIntStateOf(ContainerSettings.THEME_SYSTEM)
    private var liquidGlassInitialized = false
    private val liquidGlassState = mutableStateOf(false)

    fun current(context: Context): Int {
        if (!initialized) {
            initialized = true
            modeState.intValue = ContainerSettings.getThemeMode(context.applicationContext)
        }
        return modeState.intValue
    }

    fun setMode(context: Context, mode: Int) {
        initialized = true
        ContainerSettings.setThemeMode(context.applicationContext, mode)
        modeState.intValue = ContainerSettings.getThemeMode(context.applicationContext)
    }

    fun isLiquidGlassTabBar(context: Context): Boolean {
        if (!liquidGlassInitialized) {
            liquidGlassInitialized = true
            liquidGlassState.value = ContainerSettings.isLiquidGlassTabBarEnabled(context.applicationContext)
        }
        return liquidGlassState.value
    }

    fun setLiquidGlassTabBar(context: Context, enabled: Boolean) {
        liquidGlassInitialized = true
        ContainerSettings.setLiquidGlassTabBarEnabled(context.applicationContext, enabled)
        liquidGlassState.value = enabled
    }
}

@Composable
fun IpaBoxTheme(
    darkTheme: Boolean? = null,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val useDarkTheme = darkTheme ?: when (AppThemeState.current(context)) {
        ContainerSettings.THEME_LIGHT -> false
        ContainerSettings.THEME_DARK -> true
        else -> isSystemInDarkTheme()
    }
    val appleColors = if (useDarkTheme) AppleDarkColors else AppleLightColors
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDarkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        useDarkTheme -> AppleDarkColorScheme
        else -> AppleLightColorScheme
    }
    val statusColors = if (useDarkTheme) DarkStatusColors else LightStatusColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insets = WindowCompat.getInsetsController(window, view)
            insets.isAppearanceLightStatusBars = !useDarkTheme
            insets.isAppearanceLightNavigationBars = !useDarkTheme
        }
    }

    CompositionLocalProvider(
        LocalStatusColors provides statusColors,
        LocalAppleColors provides appleColors,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = IpaBoxTypography,
            shapes = IpaBoxShapes,
        ) {
            // Override MaterialTheme's ripple() with flat iOS press highlight globally
            CompositionLocalProvider(
                LocalIndication provides IosPressIndication,
                content = content,
            )
        }
    }
}

@Composable
fun htmlStringResource(@StringRes id: Int): AnnotatedString {
    val raw = stringResource(id)
    val spanned: Spanned = Html.fromHtml(raw, Html.FROM_HTML_MODE_COMPACT)
    return buildAnnotatedString {
        append(spanned.toString())
        val spans = spanned.getSpans(0, spanned.length, StyleSpan::class.java)
        for (span in spans) {
            if (span.style == Typeface.BOLD || span.style == Typeface.BOLD_ITALIC) {
                addStyle(
                    SpanStyle(fontWeight = FontWeight.Bold),
                    spanned.getSpanStart(span),
                    spanned.getSpanEnd(span),
                )
            }
        }
    }
}
