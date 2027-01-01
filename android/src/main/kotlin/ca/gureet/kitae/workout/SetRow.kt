// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.gureet.kitae.R
import ca.gureet.kitae.database.Exercise
import ca.gureet.kitae.database.SetDraft
import ca.gureet.kitae.database.SetType
import ca.gureet.kitae.database.WorkoutSet
import ca.gureet.kitae.model.WeightFormatter
import ca.gureet.kitae.model.WeightUnit
import ca.gureet.kitae.ui.components.KamaeIcon
import ca.gureet.kitae.ui.theme.KitaeType
import ca.gureet.kitae.ui.theme.kitaeColors

/** A field being typed in: a set's reps or its weight. */
data class FieldKey(val setId: Long, val isWeight: Boolean)

/** A set's values to save, from the set as it's stored. */
fun WorkoutSet.draft(reps: Int = this.reps, weightKg: Double = this.weightKg) =
    SetDraft(reps, weightKg, SetType.fromStored(type), restSeconds)

/**
 * A set as the workout shows it (the iPhone's `SetRow`), at least 60 tall: its label, which opens
 * its options; its reps, or seconds for a hold; its weight, left out for exercises without weight;
 * and its done button. Typing goes straight into the fields and is saved as it's typed; a field
 * left empty goes back to what it was. A done set that's a new best ([isBest]) says so, small, over
 * its weight. With [showsLastTime], as in a workout, what the set was last time ([lastTime], from
 * `lastTimePlaces`) shows in grey under its reps and weight, or "--" when it wasn't done then.
 */
@Composable
fun SetRow(
    set: WorkoutSet,
    label: String,
    exercise: Exercise,
    formatter: WeightFormatter,
    focused: FieldKey?,
    onFocus: (FieldKey?) -> Unit,
    onOptions: () -> Unit,
    onChange: (SetDraft) -> Unit,
    onToggleDone: () -> Unit,
    isBest: Boolean = false,
    showsLastTime: Boolean = false,
    lastTime: SetDraft? = null,
) {
    val colors = kitaeColors
    val haptics = LocalHapticFeedback.current
    // Lined up at the top, so the label and the done button stay beside the fields when last
    // time's line is under them.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        val optionsLabel = stringResource(R.string.set_options, label)
        Box(
            Modifier
                .width(52.dp)
                .height(60.dp)
                .clickable(onClickLabel = optionsLabel, role = Role.Button, onClick = onOptions)
                .semantics { contentDescription = optionsLabel },
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(label, Modifier.padding(start = 2.dp), color = colors.inkSoft, style = KitaeType.setLabel, maxLines = 1)
        }
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.fillMaxWidth().height(60.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SetFields(set, exercise, formatter, focused, onFocus, onChange, isBest)
            }
            if (showsLastTime) LastTimeText(lastTime, exercise, formatter)
        }
        val doneLabel = stringResource(if (set.isDone) R.string.mark_set_not_done else R.string.mark_set_done, label)
        Box(Modifier.height(60.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(48.dp)
                    .clickable(onClickLabel = doneLabel, role = Role.Checkbox) {
                        if (!set.isDone) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        onToggleDone()
                    }
                    .semantics { stateDescription = if (set.isDone) "✓" else "" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(44.dp).background(if (set.isDone) colors.olive else colors.field, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    KamaeIcon(R.drawable.ic_check, doneLabel, tint = if (set.isDone) colors.onOlive else colors.inkFaint, size = 22.dp)
                }
            }
        }
    }
}

/** A set's reps, or seconds, and its weight when the exercise uses any, for [SetRow]. */
@Composable
private fun RowScope.SetFields(
    set: WorkoutSet,
    exercise: Exercise,
    formatter: WeightFormatter,
    focused: FieldKey?,
    onFocus: (FieldKey?) -> Unit,
    onChange: (SetDraft) -> Unit,
    isBest: Boolean,
) {
    val reps = FieldKey(set.id, isWeight = false)
    NumberField(
        caption = stringResource(if (exercise.isIsometric) R.string.field_seconds else R.string.field_reps),
        value = set.reps.toString(),
        keyboardType = KeyboardType.Number,
        isDone = set.isDone,
        isFocused = focused == reps,
        onFocus = { onFocus(if (it) reps else null) },
        parse = { text -> text.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) && it.length <= 4 }?.toInt() },
        onValue = { value -> if (value != set.reps) onChange(set.draft(reps = value)) },
        modifier = if (exercise.usesWeight) Modifier.width(100.dp) else Modifier.weight(1f),
    )
    if (exercise.usesWeight) {
        val weight = FieldKey(set.id, isWeight = true)
        NumberField(
            caption = stringResource(R.string.field_weight),
            value = formatter.string(set.weightKg),
            unit = formatter.unit.symbol,
            keyboardType = KeyboardType.Decimal,
            isDone = set.isDone,
            isFocused = focused == weight,
            onFocus = { onFocus(if (it) weight else null) },
            parse = formatter::kilograms,
            onValue = { kg -> if (formatter.string(kg) != formatter.string(set.weightKg)) onChange(set.draft(weightKg = kg)) },
            modifier = Modifier.weight(1f),
            badge = if (isBest && set.isDone) stringResource(R.string.new_best) else null,
        )
    }
}

/**
 * What a set was last time, small and grey under its fields: "8 × 80.0 kg", or "--" when there's
 * none. TalkBack reads "Last time 8 reps at 80 kilograms", or "No last time".
 */
@Composable
private fun LastTimeText(lastTime: SetDraft?, exercise: Exercise, formatter: WeightFormatter) {
    val spoken = spokenLastSet(lastTime, exercise, formatter)
    Text(
        formatter.lastSet(lastTime, exercise.isIsometric, exercise.usesWeight),
        Modifier.padding(start = 14.dp, bottom = 2.dp).semantics { contentDescription = spoken },
        color = kitaeColors.inkSoft,
        style = KitaeType.fieldCaption.copy(fontSize = 11.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A set from last time as it's read aloud (the iPhone's `WeightFormatter.spokenLastSet`). */
@Composable
@ReadOnlyComposable
private fun spokenLastSet(set: SetDraft?, exercise: Exercise, formatter: WeightFormatter): String {
    if (set == null) return stringResource(R.string.no_last_set)
    val amount = if (exercise.isIsometric) {
        pluralStringResource(R.plurals.seconds_spoken, set.reps, set.reps)
    } else {
        pluralStringResource(R.plurals.reps, set.reps, set.reps)
    }
    if (!exercise.usesWeight || set.weightKg <= 0) return stringResource(R.string.last_set_spoken_plain, amount)
    val number = formatter.spoken(set.weightKg)
    val units = if (formatter.unit == WeightUnit.Pounds) R.plurals.pounds_spoken else R.plurals.kilograms_spoken
    val weight = pluralStringResource(units, if (number == "1") 1 else 2, number)
    return stringResource(R.string.last_set_spoken, amount, weight)
}

/**
 * A number typed in place: Field, or OliveSoft once the set is done, with a 2 dp olive border
 * while typing. [parse] reads what's typed; [onValue] gets each value that can be read. [badge]
 * shows at the end of the caption, after a small star.
 */
@Composable
internal fun <T> NumberField(
    caption: String,
    value: String,
    keyboardType: KeyboardType,
    isDone: Boolean,
    isFocused: Boolean,
    onFocus: (Boolean) -> Unit,
    parse: (String) -> T?,
    onValue: (T) -> Unit,
    modifier: Modifier = Modifier,
    unit: String? = null,
    badge: String? = null,
) {
    val colors = kitaeColors
    val focusManager = LocalFocusManager.current
    var text by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    // What's stored changes from elsewhere too, like the steps above the keyboard.
    LaunchedEffect(value) {
        if (parse(text.text) != parse(value)) text = TextFieldValue(value, TextRange(value.length))
    }
    val ink = if (isDone) colors.onOliveSoft else colors.ink
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .height(56.dp)
            .background(if (isDone) colors.oliveSoft else colors.field, shape)
            .then(if (isFocused) Modifier.border(2.dp, colors.olive, shape) else Modifier)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(caption, Modifier.weight(1f), color = ink, style = KitaeType.fieldCaption, maxLines = 1)
            if (badge != null) {
                KamaeIcon(R.drawable.ic_star, null, Modifier.padding(end = 3.dp), tint = ink, size = 10.dp)
                Text(badge, color = ink, style = KitaeType.fieldCaption.copy(fontWeight = FontWeight.Bold), maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = text,
                onValueChange = { changed ->
                    text = changed
                    parse(changed.text)?.let(onValue)
                },
                modifier = Modifier
                    .weight(1f, fill = unit == null)
                    .then(if (unit != null) Modifier.width(56.dp) else Modifier)
                    .onFocusChanged { state ->
                        onFocus(state.isFocused)
                        if (!state.isFocused && parse(text.text) == null) text = TextFieldValue(value, TextRange(value.length))
                    }
                    .semantics { contentDescription = caption.removePrefix(".") },
                textStyle = KitaeType.typed.copy(color = ink),
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                singleLine = true,
                cursorBrush = SolidColor(colors.olive),
            )
            if (unit != null) Text(unit, Modifier.padding(start = 4.dp), color = ink, style = KitaeType.sectionCaption)
        }
    }
}
