package uk.jnna.chat.ui.settings

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.jnna.chat.R
import uk.jnna.chat.ui.components.CircularBackButton
import uk.jnna.chat.ui.components.clearFocusOnTap

// ── Shared geometry for the iOS-style collapsing large title, used by the
//    Settings home page and every settings sub-page so the morph is identical. ──
internal val SettingsBarHeight = 64.dp          // fixed top bar height (below the status bar)
internal val SettingsTitleDockTop = 18.dp       // docked title's top inside the bar
internal val SettingsTitleBottomInset = 40.dp   // big title's top-left, measured up from the header bottom
internal val SettingsTitleAreaHeight = 60.dp    // big-title header room; taller = longer rise
internal val SettingsTitleExpandedFont = 33.sp
internal val SettingsTitleCollapsedFont = 22.sp
internal val SettingsContentMaxWidth = 840.dp

/** Gentle ease applied to the title's scale + horizontal tuck only — its vertical rise stays
 *  glued 1:1 to the scrolling header, so the shrink-and-dock follows a curve, not dead-linear. */
internal val SettingsTitleEasing = CubicBezierEasing(0.2f, 0f, 0.5f, 1f)

/** Travel distance (Dp) the docked title rises through, derived from the shared geometry. */
internal val settingsTitleTravel: Dp
    get() = SettingsBarHeight + SettingsTitleAreaHeight - SettingsTitleBottomInset - SettingsTitleDockTop

/**
 * Settings top bar: back button, page title and [actions], with **no background of its own**.
 *
 * It used to be a collapsing large title with a docked bar that painted `colorScheme.background`
 * at the scroll fraction, because rows scrolling underneath would otherwise show through the
 * title. The owner asked for that slab gone. Instead of hiding it behind a scrim the bar area is
 * now excluded from the scroll container (see the two scaffolds), so nothing ever passes under
 * the title and no background is needed. The title therefore stays docked at its small size.
 */
@Composable
internal fun CollapsingSettingsTitleBar(
    title: String,
    backDescription: String,
    statusBarTop: Dp,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = SettingsContentMaxWidth)
                .fillMaxWidth(),
        ) {
            val titleX = if (LocalSettingsPaneBackButtonVisible.current) 70.dp else 24.dp
            if (LocalSettingsPaneBackButtonVisible.current) {
                CircularBackButton(
                    onClick = onBack,
                    contentDescription = backDescription,
                    modifier = Modifier.padding(start = 16.dp, top = statusBarTop + 12.dp)
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 4.dp, top = statusBarTop + 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
                content = actions
            )
            // offset() and the default TopStart alignment both mirror for RTL, so the title sits
            // beside the back arrow on the correct side without extra work.
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                fontSize = SettingsTitleCollapsedFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .widthIn(max = (maxWidth - titleX - 16.dp).coerceAtLeast(0.dp))
                    .offset(x = titleX, y = statusBarTop + SettingsTitleDockTop),
            )
        }
    }
}

/**
 * Collapsing-large-title scaffold for **scrolling-Column** settings sub-pages. Behaviour is identical
 * to the Settings home page: the content scrolls 1:1 with the finger under a tall header that holds
 * the big title; the title rises glued to it (linear) while its scale + horizontal tuck are eased.
 */
@Composable
fun CollapsingSettingsScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = SettingsContentMaxWidth)
                .fillMaxWidth()
                // 顶栏区域不进滚动容器：内容永远不会滚到标题下面，所以标题栏不需要任何底色
                // 去遮它（那条黑底就是之前用来遮这个的）。
                .padding(top = statusBarTop + SettingsBarHeight)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(scrollState)
                .clearFocusOnTap()
                .padding(horizontal = 24.dp)
        ) {
            content()
            Spacer(modifier = Modifier.height(32.dp))
        }
        CollapsingSettingsTitleBar(
            title = title,
            backDescription = stringResource(R.string.back),
            statusBarTop = statusBarTop,
            onBack = onBack,
            actions = actions
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            floatingActionButton()
        }
    }
}

/**
 * Collapsing-large-title scaffold for **LazyColumn** settings sub-pages (dynamic lists). Uses the
 * exact mechanism of the Settings home page: a tall header spacer (item 0) holds the big title and
 * scrolls away 1:1, the overlay title rises glued to it. Provide list content via [content].
 */
@Composable
fun CollapsingSettingsLazyScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentHorizontalPadding: Dp = 24.dp,
    contentBottomPadding: Dp = 32.dp,
    actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    aiDisclaimer: Boolean = false,
    content: LazyListScope.() -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = SettingsContentMaxWidth)
                .fillMaxWidth()
                // 顶栏区域不进滚动容器：内容永远不会滚到标题下面，所以标题栏不需要任何底色。
                .padding(top = statusBarTop + SettingsBarHeight)
                .navigationBarsPadding()
                .imePadding()
                .clearFocusOnTap()
                .padding(horizontal = contentHorizontalPadding),
        ) {
            content()
            if (aiDisclaimer) {
                // The last thing on the page, where a footer belongs: everything above it is
                // generated text, and the app says so once rather than on every row.
                item {
                    Text(
                        text = stringResource(R.string.ai_disclaimer_settings),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
            }
            item { Spacer(modifier = Modifier.height(contentBottomPadding)) }
        }
        CollapsingSettingsTitleBar(
            title = title,
            backDescription = stringResource(R.string.back),
            statusBarTop = statusBarTop,
            onBack = onBack,
            actions = actions
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            floatingActionButton()
        }
    }
}
