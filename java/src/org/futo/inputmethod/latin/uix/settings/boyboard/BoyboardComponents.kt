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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import kotlin.math.pow
import org.futo.inputmethod.latin.uix.SettingsKey
import org.futo.inputmethod.latin.uix.settings.DataStoreItem
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.useDataStore
import org.futo.inputmethod.latin.uix.settings.useSharedPrefsInt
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

/**
 * A group of radio rows under a section title — the Boyboard counterpart of
 * FUTO's `SettingRadio` (swipe suggestion mode, number-row style), with one
 * deliberate deviation: the [RadioButton] sits **trailing** instead of in a
 * leading icon column, so option text starts at the same 16 dp as every
 * other row on the page. FUTO's leading radio costs 44 dp of indent; the
 * fork keeps dead space at zero (docs/boyboard-settings-ui.md). The radio
 * semantics are FUTO's. [hints] render beside the radio — FUTO uses them
 * for little key-layout previews — and [subcontent] fills the row's
 * subtitle area (Swipe uses it for suggestion previews).
 */
@Composable
fun <T> BoyboardRadioGroup(
    title: String,
    options: List<T>,
    optionNames: List<String>,
    setting: DataStoreItem<T>,
    hints: List<@Composable () -> Unit>? = null,
    subcontent: List<@Composable () -> Unit>? = null,
) {
    ScreenTitle(title, showBack = false)
    Column {
        options.zip(optionNames).forEachIndexed { i, (option, name) ->
            val hint = hints?.getOrNull(i)
            BoyboardRow(
                title = name,
                onClick = { setting.setValue(option) },
                modifier = Modifier.clearAndSetSemantics {
                    this.text = AnnotatedString(name)
                    this.role = Role.RadioButton
                    this.selected = setting.value == option
                },
                subcontent = subcontent?.getOrNull(i),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hint != null) {
                        hint()
                        Spacer(Modifier.width(8.dp))
                    }
                    RadioButton(selected = setting.value == option, onClick = null)
                }
            }
        }
    }
}

/**
 * The slider family, Boyboard-rendered: a section title, an optional
 * description, and a row of "current value | slider". Faithful to FUTO's
 * `SettingSliderForDataStoreItem` — [power] curves the slider's travel,
 * [transform] maps slider position to the stored value (saved live, as
 * FUTO does), [hardRange] clamps typed values — and to its tap-the-value
 * affordance: tapping the value text opens a number field so an exact value
 * can be typed (applied on done / focus loss; an unparseable entry falls
 * back to [default]).
 *
 * Prefer the [BoyboardSettingSlider] / [BoyboardSettingSliderSharedPrefsInt]
 * wrappers, which bind a [SettingsKey] or a shared-preferences int the way
 * FUTO's `SettingSlider` / `SettingSliderSharedPrefsInt` do.
 */
@Composable
fun <T : Number> BoyboardSettingSliderRow(
    title: String,
    item: DataStoreItem<T>,
    default: T,
    range: ClosedFloatingPointRange<Float>,
    transform: (Float) -> T,
    indicator: (T) -> String = { it.toString() },
    hardRange: ClosedFloatingPointRange<Float> = range,
    power: Float = 1.0f,
    subtitle: String? = null,
    steps: Int = 0,
) {
    val (value, setValue) = item

    var virtualValue by remember {
        mutableFloatStateOf(value.toFloat().let {
            if (it == Float.POSITIVE_INFINITY || it == Float.NEGATIVE_INFINITY) {
                it
            } else {
                it.pow(1.0f / power)
            }
        })
    }
    var isTextFieldVisible by remember { mutableStateOf(false) }
    var hasTextFieldFocusedYet by remember { mutableStateOf(false) }
    var textFieldValue by remember(value) {
        val s = value.toString()
        mutableStateOf(TextFieldValue(s, selection = TextRange(0, s.length)))
    }

    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(isTextFieldVisible) {
        if (isTextFieldVisible) focusRequester.requestFocus()
    }

    Column {
        ScreenTitle(title, showBack = false)
        if (subtitle != null) {
            Text(
                subtitle,
                style = Typography.Body.MediumMl,
                modifier = Modifier.padding(16.dp, 0.dp),
            )
        }
        Row(modifier = Modifier.padding(16.dp, 0.dp)) {
            if (isTextFieldVisible) {
                val apply = {
                    if (isTextFieldVisible) {
                        val number = textFieldValue.text.trim().toFloatOrNull()
                        val newValue = if (number != null) {
                            transform(number.coerceIn(hardRange))
                        } else {
                            default
                        }

                        setValue(newValue)
                        virtualValue = newValue.toFloat().pow(1.0f / power)

                        isTextFieldVisible = false
                        textFieldValue = TextFieldValue()
                    }
                }

                BasicTextField(
                    value = textFieldValue,
                    onValueChange = { textFieldValue = it },
                    modifier = Modifier
                        .weight(0.33f)
                        .align(Alignment.CenterVertically)
                        .focusRequester(focusRequester)
                        .onFocusChanged {
                            if (it.isFocused) hasTextFieldFocusedYet = true
                            else if (!it.isFocused && hasTextFieldFocusedYet) apply()
                        },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    keyboardActions = KeyboardActions(
                        onDone = { apply() },
                    ),
                    singleLine = true,
                    textStyle = Typography.SmallMl.copy(color = MaterialTheme.colorScheme.onBackground),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                )
            } else {
                Text(
                    text = indicator(value),
                    modifier = Modifier
                        .weight(0.33f)
                        .align(Alignment.CenterVertically)
                        .clickable {
                            hasTextFieldFocusedYet = false
                            isTextFieldVisible = true
                        },
                    style = Typography.SmallMl,
                )
            }
            Slider(
                value = virtualValue,
                onValueChange = {
                    virtualValue = it
                    setValue(transform(it.pow(power)))
                },
                valueRange = range.start.pow(1.0f / power) .. range.endInclusive.pow(1.0f / power),
                enabled = !isTextFieldVisible,
                modifier = Modifier.weight(1.0f),
                steps = steps,
            )
        }
    }
}

/**
 * [BoyboardSettingSliderRow] bound to a [SettingsKey], mirroring FUTO's
 * `SettingSlider` (blocking read, the key's own default).
 */
@Composable
fun <T : Number> BoyboardSettingSlider(
    title: String,
    setting: SettingsKey<T>,
    range: ClosedFloatingPointRange<Float>,
    transform: (Float) -> T,
    indicator: (T) -> String = { it.toString() },
    hardRange: ClosedFloatingPointRange<Float> = range,
    power: Float = 1.0f,
    subtitle: String? = null,
    steps: Int = 0,
) {
    BoyboardSettingSliderRow(
        title = title,
        item = useDataStore(setting, blocking = true),
        default = setting.default,
        range = range,
        transform = transform,
        indicator = indicator,
        hardRange = hardRange,
        power = power,
        subtitle = subtitle,
        steps = steps,
    )
}

/**
 * [BoyboardSettingSliderRow] bound to a shared-preferences int, mirroring
 * FUTO's `SettingSliderSharedPrefsInt`.
 */
@Composable
fun BoyboardSettingSliderSharedPrefsInt(
    title: String,
    key: String,
    default: Int,
    range: ClosedFloatingPointRange<Float>,
    transform: (Float) -> Int,
    indicator: (Int) -> String = { it.toString() },
    hardRange: ClosedFloatingPointRange<Float> = range,
    power: Float = 1.0f,
    subtitle: String? = null,
    steps: Int = 0,
) {
    BoyboardSettingSliderRow(
        title = title,
        item = useSharedPrefsInt(key, default),
        default = default,
        range = range,
        transform = transform,
        indicator = indicator,
        hardRange = hardRange,
        power = power,
        subtitle = subtitle,
        steps = steps,
    )
}