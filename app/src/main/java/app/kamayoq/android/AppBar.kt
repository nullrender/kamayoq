package app.kamayoq.android

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The app's three places (decided on 19/11/2026); search lives in the Library's magnifier. */
enum class AppTab(@StringRes val label: Int, val icon: ImageVector) {
    HOME(R.string.nav_home, KamayoqIcons.home),
    LIBRARY(R.string.nav_library, KamayoqIcons.library),
    SETTINGS(R.string.nav_settings, KamayoqIcons.settings),
}

/**
 * The floating bar of the boards (DESIGN.md, "Barra de navegação"): every item labelled, the chosen
 * one in the text colour on the inverted background, the others in the secondary text colour.
 */
@Composable
internal fun AppBar(current: AppTab, onSelect: (AppTab) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val barShape = RoundedCornerShape(24.dp)
    val pillRadius = 15.dp
    val pillShape = RoundedCornerShape(pillRadius)
    val focusRingWidth = 3.dp
    val focusSeparatorWidth = 2.dp
    val innerFocusShape = RoundedCornerShape(pillRadius - focusRingWidth)
    Row(
        modifier = modifier.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
            .fillMaxWidth().height(64.dp)
            .background(colors.surfaceContainerHigh, barShape)
            .border(1.dp, colors.outlineVariant, barShape)
            .padding(horizontal = 6.dp)
            .selectableGroup(),
    ) {
        AppTab.entries.forEach { tab ->
            val chosen = tab == current
            val interactionSource = remember { MutableInteractionSource() }
            val focused by interactionSource.collectIsFocusedAsState()
            val pillContentColor = if (chosen) colors.surface else colors.onSurface
            // Keep the whole column as the touch target, but paint press and focus feedback only
            // inside the rounded icon pill so the highlight never spills into the bar's corners.
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight()
                    .selectable(
                        selected = chosen,
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(tab) },
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                // Material 3 focus indicator (3 dp inner ring in secondary) plus content-coloured
                // state layer; on the inverted selected pill, an inner surface ring separates
                // secondary from the onSurface fill so focus stays above 3:1 in both themes.
                CompositionLocalProvider(LocalContentColor provides pillContentColor) {
                    Box(
                        modifier = Modifier.size(width = 56.dp, height = 30.dp)
                            .clip(pillShape)
                            .then(if (chosen) Modifier.background(colors.onSurface, pillShape) else Modifier)
                            .indication(interactionSource, LocalIndication.current)
                            .then(
                                if (focused) {
                                    Modifier.border(focusRingWidth, colors.secondary, pillShape)
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (focused && chosen) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .padding(focusRingWidth)
                                    .border(focusSeparatorWidth, colors.surface, innerFocusShape),
                            )
                        }
                        Icon(
                            tab.icon,
                            contentDescription = null,
                            tint = if (chosen) colors.surface else colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Text(
                    stringResource(tab.label),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium),
                    color = if (chosen) colors.onSurface else colors.onSurfaceVariant,
                )
            }
        }
    }
}
