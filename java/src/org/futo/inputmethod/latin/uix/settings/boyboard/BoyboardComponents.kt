package org.futo.inputmethod.latin.uix.settings.boyboard

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import org.futo.inputmethod.latin.uix.theme.Typography

/**
 * Boyboard's settings row components — the fork's own answer to FUTO's
 * `SettingItem` / `SettingToggleRaw` (uix/settings/Components.kt).
 *
 * FUTO's row reserves an 80 dp leading gutter (4 + 16 + 48 + 12 dp) even when
 * no icon is passed — the 48 dp icon column renders unconditionally — and a
 * 68 dp minimum height. On a phone-width screen that is a large dead margin
 * before the first letter of every icon-less row. Boyboard rows drop the
 * gutter (16 dp padding instead, plus a modest 32 dp icon column only when an
 * icon is actually passed) and sit at a 56 dp minimum height.
 *
 * The API deliberately mirrors the FUTO components these replace
 * (title / subtitle / onClick / icon? / disabled / subcontent / trailing
 * content) so that when upstream changes a settings page, its diff re-expresses
 * mechanically: a `SettingItem(...)` call becomes a `BoyboardRow(...)`.
 * FUTO's own component files are NOT forked — they keep merging cleanly from
 * upstream, and this layer is boyboard's. See docs/boyboard-settings-ui.md for
 * the decision record and the merge runbook; keep both current when this layer
 * changes.
 */

/**
 * A settings row: title over an optional subtitle (or [subcontent] — FUTO shows
 * one or the other, subtitle winning), an optional leading icon, and an
 * optional trailing control. The whole row is clickable when [onClick] is
 * given; [disabled] greys the text and blocks the click.
 *
 * 16 dp horizontal padding aligns the text with the slider rows; minimum
 * height 56 dp (FUTO's non-compact rows are 68 dp plus the 80 dp gutter).
 */
@Composable
fun BoyboardRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    disabled: Boolean = false,
    subcontent: (@Composable () -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .let {
                if (onClick != null) {
                    it.clickable(enabled = !disabled, onClick = onClick)
                } else {
                    it
                }
            }
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier.width(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                icon()
            }
            Spacer(Modifier.width(12.dp))
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(if (disabled) 0.5f else 1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                title,
                style = Typography.Heading.RegularMl,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.heightIn(min = 24.dp),
            )

            if (subtitle != null) {
                Text(
                    subtitle,
                    style = Typography.SmallMl,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (subcontent != null) {
                subcontent()
            }
        }

        Box(contentAlignment = Alignment.Center, content = content)
    }
}

/**
 * A [BoyboardRow] with a trailing [Switch]: the cleanup / keep-ready style
 * toggles. Tapping anywhere on the row flips the switch (FUTO's
 * `SettingToggleRaw` behavior), and the row carries a single switch semantic
 * node so accessibility and the settings search see one control, not a row
 * plus a switch. [enabled] greys the row and blocks changes (e.g. an
 * English-only rule while cleanup language is not English). [icon] is the
 * optional leading icon — keep it on pages where sibling rows carry icons so
 * the text column stays aligned (typically a [BoyboardRowIcon]).
 */
@Composable
fun BoyboardToggleRow(
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    enabled: Boolean = true,
    icon: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    BoyboardRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        disabled = !enabled,
        onClick = { onChange(!checked) },
        modifier = Modifier.clearAndSetSemantics {
            this.text = AnnotatedString("$title. ${subtitle ?: ""}")
            this.role = Role.Switch
            this.toggleableState = ToggleableState(checked)
        },
    ) {
        Switch(
            checked = checked,
            onCheckedChange = { onChange(it) },
            enabled = enabled,
        )
    }
}

/**
 * A slider settings row: title with the current value opposite it, the slider,
 * and a description line below — the pause-length / warm-hold shape.
 *
 * The dragged value is kept locally and handed to [onFinished] when the user
 * lets go, so a drag saves once and someone who never moves the slider keeps
 * the stored value. [valueText] formats the value for the label (it is
 * composable because the pages format through string resources); [steps]
 * gives the slider's discrete stops.
 *
 * 16 dp horizontal padding keeps the title aligned with [BoyboardRow] text.
 */
@Composable
fun BoyboardSliderRow(
    title: String,
    description: String,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    initialValue: Float,
    valueText: @Composable (Float) -> String,
    onFinished: (Float) -> Unit,
) {
    var dragged by remember(initialValue) { mutableFloatStateOf(initialValue) }
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = Typography.Heading.RegularMl,
                modifier = Modifier.weight(1f),
            )
            Text(
                valueText(dragged),
                style = Typography.SmallMl,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = dragged,
            onValueChange = { dragged = it },
            onValueChangeFinished = { onFinished(dragged) },
            valueRange = valueRange,
            steps = steps,
        )
        Text(
            description,
            style = Typography.SmallMl,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * A row icon, tinted the way FUTO tints `NavigationItem` icons (content
 * color at 75% alpha) and marked decorative: the row's title carries the
 * meaning for accessibility and search, so the icon gets no content
 * description. Pass it through [BoyboardRow.icon] / [BoyboardToggleRow.icon]
 * so every icon on a repointed page shares one tint.
 */
@Composable
fun BoyboardRowIcon(@DrawableRes icon: Int) {
    Icon(
        painter = painterResource(icon),
        contentDescription = null,
        tint = LocalContentColor.current.copy(alpha = 0.75f),
    )
}