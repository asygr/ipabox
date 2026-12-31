// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.ipabox.app.R
import kotlin.math.floor
import kotlin.math.max

@Immutable
data class AppleTabItem(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val badgeCount: Int = 0,
)

@Immutable
data class AppleAlertAction(
    val label: String,
    val onClick: () -> Unit,
    val bold: Boolean = false,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * Authentic iOS 12-spoke radial activity indicator (replaces Material CircularProgressIndicator).
 */
@Composable
fun AppleActivityIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    color: Color = IpaBoxThemeTokens.apple.secondaryLabel,
) {
    val transition = rememberInfiniteTransition(label = "iosSpinner")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "iosSpinnerPhase",
    )
    val step = floor(phase).toInt() % 12
    Canvas(modifier = modifier.size(size)) {
        val spokeCount = 12
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val rOuter = this.size.minDimension / 2f
        val rInner = rOuter * 0.48f
        val strokeW = this.size.minDimension * 0.095f
        for (i in 0 until spokeCount) {
            val dist = (i - step + spokeCount) % spokeCount
            val alpha = 0.22f + 0.78f * (dist / (spokeCount - 1).toFloat())
            rotate(degrees = i * (360f / spokeCount), pivot = Offset(cx, cy)) {
                drawLine(
                    color = color.copy(alpha = alpha),
                    start = Offset(cx, cy - rOuter),
                    end = Offset(cx, cy - rInner),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** True while the launcher is displaying the iPadOS-style left sidebar instead of a bottom tab bar. */
val LocalSideNavActive = compositionLocalOf { false }

/**
 * Safe-area-aware bottom clearance for scrollable content sitting behind the tab bar.
 */
@Composable
fun appleTabBarBottomPadding(liquidGlass: Boolean): Dp {
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return navBottom + when {
        LocalSideNavActive.current -> 20.dp
        liquidGlass -> 96.dp
        else -> 66.dp
    }
}

/**
 * Safe-area-aware vertical offset for floating banners positioned above the tab bar.
 */
@Composable
fun appleTabBarBannerOffset(liquidGlass: Boolean): Dp {
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return navBottom + when {
        LocalSideNavActive.current -> 16.dp
        liquidGlass -> 84.dp
        else -> 58.dp
    }
}

/**
 * Compact sticky top bar overlay for top-level Large Title tabs.
 * Shows only a clean status-bar backdrop at rest (eliminating any 44dp dead top void),
 * and smoothly fades in the opaque compact bar with centered title once scrolled.
 */
@Composable
fun AppleScrollTopBarOverlay(
    title: String,
    scrolled: Boolean,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val apple = IpaBoxThemeTokens.apple
    Box(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(apple.groupedBackground)
                .statusBarsPadding(),
        )
        AnimatedVisibility(
            visible = scrolled,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(130)),
        ) {
            AppleNavigationBar(
                title = title,
                scrolled = true,
                showTitleWhenExpanded = true,
                actions = actions,
            )
        }
    }
}

/**
 * Authentic iOS navigation bar:
 * - Centered 16.5.sp SemiBold title that fades in on scroll (or stays visible when [showTitleWhenExpanded]).
 * - True iOS `<` chevron button in accent color (no gray circle, no redundant "Back" text per HIG toolbars.md).
 * - Crisp 0.5.dp bottom separator line on scroll.
 */
@Composable
fun AppleNavigationBar(
    title: String,
    scrolled: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showTitleWhenExpanded: Boolean = false,
    collapseWhenExpanded: Boolean = false,
    backLabel: String? = null,
    onBack: (() -> Unit)? = null,
    leading: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val apple = IpaBoxThemeTokens.apple
    if (collapseWhenExpanded && !scrolled && !showTitleWhenExpanded && onBack == null && leading == null) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .background(apple.groupedBackground)
                .statusBarsPadding()
                .height(6.dp),
        )
        return
    }
    val showBarChrome = scrolled || showTitleWhenExpanded
    val bgColor by animateColorAsState(
        targetValue = if (showBarChrome) apple.barBackground else apple.groupedBackground,
        animationSpec = tween(durationMillis = 160),
        label = "appleNavBg",
    )
    val titleAlpha by animateFloatAsState(
        targetValue = if (showBarChrome) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "appleNavTitleAlpha",
    )
    val dividerAlpha by animateFloatAsState(
        targetValue = if (showBarChrome) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "appleNavDividerAlpha",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(bgColor)
            .statusBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 4.dp),
        ) {
            // Leading / Back button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                if (leading != null) {
                    leading()
                } else if (onBack != null) {
                    AppleBackButton(
                        onClick = onBack,
                        label = backLabel,
                        contentDescription = backLabel ?: stringResource(R.string.back),
                    )
                }
            }

            // Centered iOS Title
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 76.dp)
                    .alpha(titleAlpha),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = apple.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = apple.secondaryLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Trailing actions
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.CenterEnd),
                content = actions,
            )
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = apple.separator.copy(alpha = apple.separator.alpha * dividerAlpha),
        )
    }
}

/**
 * Clean iOS borderless navigation bar icon button (no circle background).
 */
@Composable
fun AppleNavIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = IpaBoxThemeTokens.apple.accentText,
    busy: Boolean = false,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled && !busy, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f),
    ) {
        if (busy) {
            AppleActivityIndicator(size = 18.dp, color = tint)
        } else {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/**
 * Scrollable iOS Large Title header (30.sp Bold) placed inside the scroll container.
 * Title is measured first at full width so trailing controls can never crush it.
 */
@Composable
fun AppleLargeTitleHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            color = apple.label,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                modifier = Modifier.weight(1f),
                content = trailing,
            )
        }
    }
}

/**
 * Adaptive 2-slot layout for list rows with a primary title and trailing value.
 * Measures title first so it is never crushed; stacks value below when side-by-side overflows.
 */
@Composable
fun AppleTitleValueLayout(
    title: @Composable () -> Unit,
    value: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    horizontalGap: Dp = 10.dp,
    verticalGap: Dp = 2.dp,
) {
    Layout(
        contents = listOf(title, value),
        modifier = modifier,
    ) { (titleMeasurables, valueMeasurables), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val titlePlaceable = titleMeasurables.first().measure(loose)
        val valuePlaceable = valueMeasurables.first().measure(loose)
        val gapPx = horizontalGap.roundToPx()
        val vGapPx = verticalGap.roundToPx()
        if (titlePlaceable.width + gapPx + valuePlaceable.width <= constraints.maxWidth) {
            val h = max(titlePlaceable.height, valuePlaceable.height)
            layout(constraints.maxWidth, h) {
                titlePlaceable.placeRelative(0, (h - titlePlaceable.height) / 2)
                valuePlaceable.placeRelative(
                    constraints.maxWidth - valuePlaceable.width,
                    (h - valuePlaceable.height) / 2,
                )
            }
        } else {
            val h = titlePlaceable.height + vGapPx + valuePlaceable.height
            layout(constraints.maxWidth, h) {
                titlePlaceable.placeRelative(0, 0)
                valuePlaceable.placeRelative(0, titlePlaceable.height + vGapPx)
            }
        }
    }
}

@Composable
fun AppleBackButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(start = 2.dp, end = 8.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
            contentDescription = contentDescription,
            tint = apple.accentText,
            modifier = Modifier.size(28.dp),
        )
        if (!label.isNullOrEmpty()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = apple.accentText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun AppleToolbarAddButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
) {
    AppleNavIconAction(
        icon = Icons.Rounded.Add,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        busy = busy,
    )
}

@Composable
fun AppleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val apple = IpaBoxThemeTokens.apple
    val trackColor by animateColorAsState(
        targetValue = if (checked) apple.green else apple.switchOff,
        animationSpec = tween(durationMillis = 180),
        label = "appleSwitchTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = tween(durationMillis = 180),
        label = "appleSwitchThumb",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 51.dp, minHeight = 44.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onValueChange = onCheckedChange,
            ),
    ) {
        Box(
            modifier = Modifier
                .size(width = 51.dp, height = 31.dp)
                .clip(RoundedCornerShape(50))
                .background(trackColor),
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset, y = 2.dp)
                    .size(27.dp)
                    .shadow(elevation = 2.dp, shape = CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

@Composable
fun AppleIconBadge(
    icon: ImageVector,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    iconTint: Color = Color.White,
    size: Dp = 30.dp,
    iconSize: Dp = 17.dp,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        lerp(backgroundColor, Color.White, 0.14f),
                        backgroundColor,
                    ),
                ),
            )
            .border(0.5.dp, Color.White.copy(alpha = 0.15f), shape),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun AppleHairlineDivider(
    modifier: Modifier = Modifier,
    startIndent: Dp = 16.dp,
) {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = IpaBoxThemeTokens.apple.separator,
        modifier = modifier.padding(start = startIndent),
    )
}

@Composable
fun AppleSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
        color = IpaBoxThemeTokens.apple.secondaryLabel,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
    )
}

@Composable
fun AppleSectionFooter(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = IpaBoxThemeTokens.apple.secondaryLabel,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
    )
}

@Composable
fun AppleGroupCard(
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    content: @Composable () -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = apple.cellBackground,
        contentColor = apple.label,
        border = border,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

/**
 * Unified iOS Tab Bar supporting:
 * - [liquidGlass] = false (default): Classic iOS 18 docked full-width translucent bar with 0.5.dp top line, no indicator pill.
 * - [liquidGlass] = true: iOS 26 floating Liquid Glass capsule with neutral lens slider (no Material blue pill).
 */
@Composable
fun AppleTabBar(
    items: List<AppleTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    liquidGlass: Boolean,
    modifier: Modifier = Modifier,
) {
    if (liquidGlass) {
        AppleFloatingTabBar(
            items = items,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            modifier = modifier,
        )
    } else {
        val apple = IpaBoxThemeTokens.apple
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(apple.barBackground),
        ) {
            HorizontalDivider(thickness = 0.5.dp, color = apple.separator)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .height(54.dp),
                ) {
                    items.forEachIndexed { index, item ->
                        val selected = index == selectedIndex
                        val color = if (selected) apple.accentText else apple.secondaryLabel
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .selectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { onSelect(index) },
                                ),
                        ) {
                            Box {
                                Icon(
                                    imageVector = if (selected) item.selectedIcon else item.icon,
                                    contentDescription = item.label,
                                    tint = color,
                                    modifier = Modifier.size(23.dp),
                                )
                                if (item.badgeCount > 0) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 8.dp, y = (-3).dp)
                                            .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(apple.redFill)
                                            .padding(horizontal = 4.dp),
                                    ) {
                                        Text(
                                            text = if (item.badgeCount > 99) "99+" else item.badgeCount.toString(),
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            lineHeight = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = item.label,
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = color,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * iPadOS-style translucent left sidebar navigation for landscape tablets and expanded windows.
 */
@Composable
fun AppleSidebarNav(
    title: String,
    items: List<AppleTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        modifier = modifier
            .fillMaxHeight()
            .width(224.dp)
            .background(apple.barBackground),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 14.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = apple.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
            Spacer(modifier = Modifier.height(6.dp))
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val rowBg = if (selected) {
                    apple.accentFill.copy(alpha = if (apple.isDark) 0.22f else 0.14f)
                } else {
                    Color.Transparent
                }
                val contentColor = if (selected) apple.accentText else apple.label
                val iconColor = if (selected) apple.accentText else apple.secondaryLabel
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(rowBg)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelect(index) },
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Icon(
                        imageVector = if (selected) item.selectedIcon else item.icon,
                        contentDescription = item.label,
                        tint = iconColor,
                        modifier = Modifier.size(21.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.badgeCount > 0) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                                .clip(RoundedCornerShape(50))
                                .background(apple.redFill)
                                .padding(horizontal = 5.dp),
                        ) {
                            Text(
                                text = if (item.badgeCount > 99) "99+" else item.badgeCount.toString(),
                                color = Color.White,
                                fontSize = 11.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(0.5.dp)
                .background(apple.separator),
        )
    }
}

/**
 * Floating iOS 26 Liquid Glass capsule tab bar with a neutral glass lens for the active item.
 */
@Composable
fun AppleFloatingTabBar(
    items: List<AppleTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val apple = IpaBoxThemeTokens.apple
    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        apple.groupedBackground.copy(alpha = 0.72f),
                    ),
                ),
            )
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = apple.glassBackground,
            shadowElevation = 12.dp,
            border = BorderStroke(0.75.dp, apple.glassBorder),
            modifier = Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .height(58.dp),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                // Specular top edge highlight
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .padding(horizontal = 24.dp)
                        .background(apple.glassHighlight)
                        .align(Alignment.TopCenter),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    items.forEachIndexed { index, item ->
                        val selected = index == selectedIndex
                        val lensColor = if (selected) {
                            if (apple.isDark) Color(0x26FFFFFF) else Color(0x14000000)
                        } else {
                            Color.Transparent
                        }
                        val contentColor = if (selected) apple.accentText else apple.secondaryLabel

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(lensColor)
                                .selectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { onSelect(index) },
                                ),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Box {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.icon,
                                        contentDescription = item.label,
                                        tint = contentColor,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    if (item.badgeCount > 0) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .offset(x = 8.dp, y = (-4).dp)
                                                .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                                .clip(RoundedCornerShape(50))
                                                .background(apple.redFill)
                                                .padding(horizontal = 4.dp),
                                        ) {
                                            Text(
                                                text = if (item.badgeCount > 99) "99+" else item.badgeCount.toString(),
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                lineHeight = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = item.label,
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = contentColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AppleStatusPill(
    text: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
    textColor: Color = IpaBoxThemeTokens.apple.secondaryLabel,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val apple = IpaBoxThemeTokens.apple
    val outerModifier = if (onClick != null) {
        modifier
            .defaultMinSize(minHeight = 36.dp)
            .clip(RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
    } else {
        modifier
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = outerModifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(apple.secondaryFill)
                .border(0.5.dp, apple.separator, RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Persistent iOS search bar placed directly under the Large Title header.
 */
@Composable
fun AppleInlineSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
) {
    val apple = IpaBoxThemeTokens.apple
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val showCancel = focused || query.isNotEmpty()

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(apple.secondaryFill)
                .padding(horizontal = 8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = apple.secondaryLabel,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f),
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = apple.secondaryLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = apple.label),
                    cursorBrush = SolidColor(apple.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused },
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { onQueryChange("") },
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(17.dp)
                            .clip(CircleShape)
                            .background(apple.secondaryLabel),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cancel),
                            tint = apple.cellBackground,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = showCancel,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .padding(start = 8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        onQueryChange("")
                        focusManager.clearFocus()
                        onCancel?.invoke()
                    }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.cancel),
                    style = MaterialTheme.typography.bodyLarge,
                    color = apple.accentText,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun AppleSearchCapsule(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .background(apple.groupedBackground)
            .statusBarsPadding()
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(apple.secondaryFill)
                .padding(horizontal = 8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = apple.secondaryLabel,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f),
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = apple.secondaryLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = apple.label),
                    cursorBrush = SolidColor(apple.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { onQueryChange("") },
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(17.dp)
                            .clip(CircleShape)
                            .background(apple.secondaryLabel),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cancel),
                            tint = apple.cellBackground,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .defaultMinSize(minHeight = 36.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onCancel)
                .padding(horizontal = 4.dp),
        ) {
            Text(
                text = stringResource(R.string.cancel),
                style = MaterialTheme.typography.bodyLarge,
                color = apple.accentText,
                maxLines = 1,
            )
        }
    }
}

/**
 * Borderless iOS rounded filled text field (replaces Material OutlinedTextField).
 */
@Composable
fun AppleTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    isError: Boolean = false,
    supportingText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val apple = IpaBoxThemeTokens.apple
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(apple.secondaryFill)
                .then(
                    if (isError) {
                        Modifier.border(1.dp, apple.redFill, RoundedCornerShape(10.dp))
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = apple.secondaryLabel,
                        maxLines = if (singleLine) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = singleLine,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = apple.label),
                    cursorBrush = SolidColor(apple.accent),
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (value.isNotEmpty() && singleLine) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable { onValueChange("") },
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(apple.secondaryLabel),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cancel),
                            tint = apple.cellBackground,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
            }
        }
        if (!supportingText.isNullOrEmpty()) {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.labelMedium,
                color = if (isError) apple.redText else apple.secondaryLabel,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/**
 * Authentic iOS selection row with trailing blue checkmark (replaces RadioButton/Checkbox rows).
 */
@Composable
fun AppleCheckmarkRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 46.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = apple.label,
            )
            if (!subtitle.isNullOrEmpty()) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = apple.secondaryLabel,
                )
            }
        }
        if (selected) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = apple.accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Modern iOS 26 Alert dialog: 24.dp concentric card, generous padding, and rounded pill buttons.
 */
@Composable
fun AppleAlertDialog(
    onDismissRequest: () -> Unit,
    title: String,
    actions: List<AppleAlertAction>,
    message: String? = null,
    dismissOnClickOutside: Boolean = true,
    wide: Boolean = false,
    content: (@Composable () -> Unit)? = null,
) {
    val apple = IpaBoxThemeTokens.apple
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnClickOutside,
            dismissOnBackPress = dismissOnClickOutside,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = apple.alertBackground,
            shadowElevation = 18.dp,
            border = if (apple.isDark) BorderStroke(0.5.dp, apple.separator) else null,
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 24.dp)
                .width(if (wide) 336.dp else 312.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = apple.label,
                        textAlign = TextAlign.Center,
                    )
                    if (!message.isNullOrEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = apple.secondaryLabel,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (content != null) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false),
                        ) {
                            content()
                        }
                    }
                }

                if (actions.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(18.dp))
                    if (actions.size == 2 && !wide) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            actions.forEach { action ->
                                AppleAlertPillButton(
                                    action = action,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            actions.forEach { action ->
                                AppleAlertPillButton(
                                    action = action,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppleAlertPillButton(
    action: AppleAlertAction,
    modifier: Modifier = Modifier,
) {
    val apple = IpaBoxThemeTokens.apple
    val bgColor = when {
        action.destructive && action.bold -> apple.redFill
        action.destructive -> apple.redFill.copy(alpha = 0.14f)
        action.bold -> apple.accentFill
        else -> apple.secondaryFill
    }
    val textColor = when {
        action.destructive && action.bold -> Color.White
        action.destructive -> apple.redText
        action.bold -> Color.White
        else -> apple.label
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(44.dp)
            .alpha(if (action.enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .clickable(enabled = action.enabled, onClick = action.onClick)
            .padding(horizontal = 14.dp),
    ) {
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (action.bold) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun AppleSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val apple = IpaBoxThemeTokens.apple
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(apple.segmentTrack)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 32.dp)
                    .then(
                        if (selected) {
                            Modifier.shadow(elevation = 1.dp, shape = RoundedCornerShape(7.dp))
                        } else {
                            Modifier
                        },
                    )
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (selected) apple.segmentSelected else Color.Transparent)
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelect(index) },
                    )
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = apple.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun AppleSheetDragHandle(modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 5.dp)
                .clip(RoundedCornerShape(50))
                .background(IpaBoxThemeTokens.apple.quaternaryLabel),
        )
    }
}

@Composable
fun AppleSheetHeader(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    trailingBadge: String? = null,
) {
    val apple = IpaBoxThemeTokens.apple
    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 40.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = apple.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 64.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            if (trailingBadge != null) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = apple.secondaryFill,
                ) {
                    Text(
                        text = trailingBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = apple.secondaryLabel,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(apple.secondaryFill),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cancel),
                        tint = apple.secondaryLabel,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun AppleProminentButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pill: Boolean = false,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = if (pill) RoundedCornerShape(50) else RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = apple.accentFill,
            contentColor = Color.White,
            disabledContainerColor = apple.secondaryFill,
            disabledContentColor = apple.secondaryLabel,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        contentPadding = contentPadding,
        modifier = modifier.heightIn(min = 48.dp),
        content = content,
    )
}

@Composable
fun AppleTintedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pill: Boolean = false,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = if (pill) RoundedCornerShape(50) else RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = apple.secondaryFill,
            contentColor = apple.accentText,
            disabledContainerColor = apple.secondaryFill,
            disabledContentColor = apple.secondaryLabel,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        contentPadding = contentPadding,
        modifier = modifier.heightIn(min = 48.dp),
        content = content,
    )
}

@Composable
fun AppleDestructiveButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pill: Boolean = false,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val apple = IpaBoxThemeTokens.apple
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = if (pill) RoundedCornerShape(50) else RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = apple.redFill,
            contentColor = Color.White,
            disabledContainerColor = apple.secondaryFill,
            disabledContentColor = apple.secondaryLabel,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        contentPadding = contentPadding,
        modifier = modifier.heightIn(min = 48.dp),
        content = content,
    )
}

@Composable
fun AppleRestartBanner(
    text: String,
    actionLabel: String,
    busy: Boolean,
    onRestart: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val apple = IpaBoxThemeTokens.apple
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = apple.elevatedBackground,
        shadowElevation = 6.dp,
        border = BorderStroke(0.5.dp, apple.separator),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        ) {
            AppleIconBadge(
                icon = Icons.Rounded.RestartAlt,
                backgroundColor = apple.orange,
                size = 28.dp,
                iconSize = 17.dp,
            )
            CompositionLocalProvider(LocalContentColor provides apple.label) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = apple.label,
                    modifier = Modifier.weight(1f),
                )
            }
            AppleProminentButton(
                onClick = onRestart,
                enabled = !busy,
                pill = true,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.heightIn(min = 34.dp),
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                )
            }
            if (!busy) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(android.R.string.cancel),
                        tint = apple.secondaryLabel,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
