package build.servera.app.pages.servicesettings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import build.servera.app.model.Saving
import build.servera.core.JSONValue
import build.servera.core.Tone
import build.servera.core.code.Syntax
import build.servera.core.project.ChangeWords
import build.servera.core.project.label
import build.servera.core.said
import build.servera.core.service.problem
import build.servera.core.servicesettings.Check
import build.servera.core.servicesettings.SettingCheck
import build.servera.core.servicesettings.SettingRules
import build.servera.core.words
import build.servera.design.CancelButton
import build.servera.design.Chevron
import build.servera.design.CopyButton
import build.servera.design.Corner
import build.servera.design.DialogFrame
import build.servera.design.Dot
import build.servera.design.DrawnCheck
import build.servera.design.Ends
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MainButton
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Motion
import build.servera.design.Size
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.TextArea
import build.servera.design.Tinted
import build.servera.design.WorkButton
import build.servera.design.breaking
import build.servera.design.codeColours
import build.servera.design.coloured
import build.servera.design.fieldGround
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.pressRow
import build.servera.design.type
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// The rows of a service's settings. A field saves when it is left, a switch or a choice at once; what is saved
// and not deployed yet has a blue dot; what could not be saved says why under its control.

/**
 * One setting: its name, and at its end its control, its value or its way on. With `stacks` the control is a
 * field: in a column of its own, on a phone under the name.
 */
@Composable
fun SettingRow(
    title: String,
    /** What the name means, for whoever hears it. */
    hint: String? = null,
    /** It is saved and not deployed yet, and what runs instead. */
    waiting: String? = null,
    problem: String? = null, note: String? = null,
    /** The note is something a machine reads. */
    monoNote: Boolean = false,
    tone: Tone? = null, value: String? = null, mono: Boolean = false, stacks: Boolean = false,
    /** What it holds can take several lines: its name stands beside the first. */
    tall: Boolean = false,
    /** Its name is something a machine reads, as a path. */
    monoTitle: Boolean = false,
    modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, lead: (@Composable () -> Unit)? = null, control: (@Composable () -> Unit)? = null,
) {
    val wide = LocalWide.current
    val large = largeType
    val column = LocalSettingColumn.current
    @Composable fun name() = Column(Modifier.semantics(mergeDescendants = true) { if (hint != null) stateDescription = hint }, Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, if (monoTitle) Step.Caption else Step.Body, Medium, Inks.Fg, Modifier.weight(1f, fill = false), mono = monoTitle, lines = if (large) Int.MAX_VALUE else if (stacks) 1 else 2)
            AnimatedVisibility(waiting != null, enter = scaleIn(Motion.surface()) + fadeIn(Motion.surface()), exit = scaleOut(Motion.surface()) + fadeOut(Motion.leave())) { Dot(Tone.Change, label = waiting) }
        }
        if (note != null) Text(note, Step.Caption, ink = tone?.ink ?: Inks.FgMuted, mono = monoNote)
    }
    @Composable fun shown(value: String) = Text(value, if (mono) Step.Caption else Step.Body, ink = Inks.FgMuted, mono = mono, tabular = true, lines = if (large) Int.MAX_VALUE else 1, overflow = TextOverflow.MiddleEllipsis)
    @Composable fun line(modifier: Modifier) = Row(
        modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = if (stacks) 6.dp else 10.dp),
        Arrangement.spacedBy(16.dp), if (tall) Alignment.Top else Alignment.CenterVertically,
    ) {
        lead?.invoke()
        if (large) Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { name(); if (value != null) shown(value) }
        else Box(Modifier.weight(1f).heightIn(min = if (tall) Size.Field else 0.dp), Alignment.CenterStart) {
            Ends(16.dp, first = { name() }, second = value?.let { { shown(it) } })
        }
        if (control != null) { if (stacks) Box(Modifier.width(column)) { control() } else control() }
        if (onClick != null) Chevron()
    }
    Column(modifier.fillMaxWidth()) {
        if (onClick != null) line(Modifier.pressRow(onClick = onClick).semantics(mergeDescendants = true) {})
        else if (stacks && !wide) Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp), Arrangement.spacedBy(8.dp)) { name(); control?.invoke() }
        else line(Modifier)
        if (problem != null) Text(
            problem, Step.Caption, ink = Inks.Danger,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }.align(Alignment.End).then(if (stacks && wide) Modifier.width(column + 40.dp) else Modifier.fillMaxWidth()).padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
        )
    }
}

/** An address to take somewhere else, whole: on a phone it stands under its name. */
@Composable
fun AddressRow(title: String, address: String, hint: String? = null, note: String? = null) {
    if (LocalWide.current) SettingRow(title, hint = hint, note = note, value = address, mono = true) { CopyButton(address, "Copy $address") }
    else Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(title, Step.Body, Medium, Inks.Fg)
            Text(address.breaking, Step.Caption, ink = Inks.FgMuted, mono = true, modifier = Modifier.semantics { contentDescription = address })
            if (note != null) Text(note, Step.Caption, ink = Inks.FgMuted)
        }
        CopyButton(address, "Copy $address")
    }
}

// Typed

/** How the keyboard takes what is typed. `Value` is what is sent as it is: in any script, nothing of it corrected. */
enum class Keys { Code, Name, Number, Value }

private fun keyboard(keys: Keys, action: ImeAction = ImeAction.Done) = KeyboardOptions(
    if (keys == Keys.Name) KeyboardCapitalization.Sentences else KeyboardCapitalization.None, autoCorrectEnabled = keys == Keys.Name,
    keyboardType = when (keys) { Keys.Code -> KeyboardType.Ascii; Keys.Name, Keys.Value -> KeyboardType.Text; Keys.Number -> KeyboardType.Decimal }, imeAction = action,
)

/** What a field holds that is not saved yet. It outlives the row: what fails once that is gone is said in a toast. */
@Stable
private class Draft(val settings: ServiceSettings) {
    var text by mutableStateOf<String?>(null)
    var problem by mutableStateOf<String?>(null)
    var saving by mutableStateOf<String?>(null)
    var saved by mutableStateOf(false)
    /** Its field says so. */
    val marked: Boolean get() = saving != null || saved
    var here = true
    private var pause: Job? = null

    // As the row has them now.
    var title = ""
    var value = ""
    var prompt = ""
    var check: Check? = null
    var save: suspend (String) -> Unit = {}

    fun type(text: String) { this.text = text; problem = null }
    fun putBack() { text = null; problem = null }

    /** Someone who steps to 4 passes 2 and 3: it is saved once they stop. A deploy waits for that too. */
    fun step(to: Int) {
        type(to.toString())
        pause?.cancel()
        pause = settings.home.saving.launch { Saving.hold(settings.home.installation.id) { delay(700); commit() } }
    }

    fun commit() {
        pause?.cancel()
        val typed = text ?: return
        var next = typed.trim()
        // "Automatic", where the field says "Automatic, 3000".
        if (listOf(prompt, prompt.substringBefore(", ")).any { it.equals(next, ignoreCase = true) }) next = ""
        if (next == saving) return
        if (next == value) return putBack()
        val wrong = check?.invoke(next)
        problem = wrong
        val home = settings.home
        if (wrong != null) {
            // Deploy can take the page away right under it.
            if (!here) home.toasts.fail("$title was not saved. $wrong")
            return
        }
        saving = next
        home.saving.launch {
            try {
                save(next)
                // Unless something else was typed in the meantime.
                if (text == typed) text = null
                saving = null
                saved = true
                delay(1800)
                saved = false
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                saving = null
                if (here) problem = e.said else home.toasts.fail("${settings.name}: ${e.words}")
            }
        }
    }
}

/**
 * A setting that is typed. It saves when the field is left or the keyboard's "done" is pressed, and says so with
 * a check; Esc puts back what was saved. What cannot be saved stays in the field with the reason.
 */
@Composable
fun SettingField(
    title: String, value: String, hint: String? = null, waiting: String? = null,
    /** Stands for an empty field, and can be typed for one too: "Automatic", "No limit". */
    prompt: String = "",
    check: Check? = null,
    /** What the number is in, inside the field at its end. */
    unit: String? = null,
    /** What is typed into a shell or read by a machine. */
    mono: Boolean = false,
    /** A command: it wraps, and the field grows with it. */
    long: Boolean = false,
    /** Several lines: Return begins the next one. */
    lines: Boolean = false,
    /** What it is written in, for its colours. */
    lang: Syntax.Lang = Syntax.Lang.Text,
    /** What it could look like, in an empty field. */
    example: String? = null,
    /** − and + at its end. */
    steps: IntRange? = null,
    /** What it can be filled with from a menu at its end, and a line over them. */
    offers: List<String> = emptyList(), offersNote: String? = null,
    /** Shown, but not this person's to change. */
    locked: Boolean = false,
    keys: Keys = Keys.Code, modifier: Modifier = Modifier, mark: (@Composable () -> Unit)? = null,
    /** What else can be done with what it holds, behind ⋯. */
    menu: (@Composable ColumnScope.() -> Unit)? = null,
    save: suspend (String) -> Unit,
) {
    val settings = LocalSettings.current
    if (!settings.canEdit || locked) return ShownSetting(title, value, hint, waiting, prompt, unit, mono, modifier, mark, lines, lang)
    val draft = remember(settings) { Draft(settings) }
    SideEffect { draft.title = title; draft.value = value; draft.prompt = prompt; draft.check = check; draft.save = save }
    DisposableEffect(draft) { draft.here = true; onDispose { draft.here = false; draft.commit() } }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val asker = remember { FocusRequester() }
    val text = draft.text ?: value
    SettingRow(title, hint = hint, waiting = waiting, problem = draft.problem, stacks = true, tall = long || lines, modifier = modifier) {
        // A keyboard keeps the letters a field began with until it is left.
        val machine = mono && (focused || text.isNotEmpty())
        BasicTextField(
            text, { typed ->
                // Return leaves a field that grows too; a command of several lines is pasted.
                if (long && !lines && typed.length == text.length + 1 && "\n" in typed && typed.replace("\n", "") == text.replace("\n", "")) focus.clearFocus()
                else if (typed != text) draft.type(typed)
            },
            Modifier.fillMaxWidth().focusRequester(asker).onFocusChanged { if (focused && !it.isFocused) draft.commit(); focused = it.isFocused }.onPreviewKeyEvent {
                when {
                    it.type != KeyEventType.KeyDown -> false
                    it.key == Key.Escape -> { draft.putBack(); focus.clearFocus(); true }
                    it.key == Key.Tab -> { draft.commit(); focus.moveFocus(if (it.isShiftPressed) FocusDirection.Previous else FocusDirection.Next); true }
                    else -> false
                }
            }.semantics { contentDescription = title },
            textStyle = type(if (machine) Step.Caption else Step.Body, mono = machine, color = Inks.Fg.color),
            // With "done" the keyboard has no key for a new line.
            keyboardOptions = keyboard(keys, if (lines) ImeAction.Default else ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }), singleLine = !long && !lines, maxLines = if (long || lines) 18 else 1, cursorBrush = SolidColor(Inks.Fg.color), visualTransformation = codeColours(lang),
            decorationBox = { inner ->
                Row(
                    Modifier.fieldGround(focused, draft.problem != null).heightIn(min = Size.Field).padding(start = 14.dp, end = if (steps != null || offers.isNotEmpty() || menu != null) 4.dp else 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (mark != null) Box(Modifier.padding(end = 10.dp)) { mark() }
                    Box(Modifier.weight(1f).padding(vertical = if (long || lines) 9.dp else 0.dp)) {
                        if (text.isEmpty()) Text(example ?: prompt, Step.Body, ink = Inks.FgSubtle, lines = 1)
                        inner()
                        // Beside a text that wraps it would take some of the width: the lines would break anew, and the page jump.
                        if ((long || lines) && draft.marked) {
                            val ground = (if (focused) Inks.Bg else Inks.Field).color
                            Box(Modifier.align(Alignment.TopEnd).background(Brush.horizontalGradient(0f to ground.copy(alpha = 0f), 0.5f to ground)).padding(start = 20.dp)) { SaveMark(draft) }
                        }
                    }
                    FieldEnds(title, long || lines, draft, text, value, prompt, unit, steps, offers, offersNote, menu)
                }
            },
        )
    }
}

/** That it is being saved, or was. */
@Composable
private fun SaveMark(draft: Draft) = Box(Modifier.height(16.dp).padding(horizontal = 6.dp).semantics { contentDescription = if (draft.saving != null) "Saving" else "Saved" }, Alignment.Center) {
    if (draft.saving != null) Tinted(Inks.FgMuted) { Spinner(14.dp) } else DrawnCheck(16.dp, Inks.Success)
}

@Composable
private fun FieldEnds(
    title: String, grows: Boolean, draft: Draft, text: String, value: String, prompt: String, unit: String?, steps: IntRange?, offers: List<String>, offersNote: String?, menu: (@Composable ColumnScope.() -> Unit)?,
) {
    if (!grows && draft.marked) SaveMark(draft)
    else if (unit != null) Text(unit, Step.Body, ink = Inks.FgSubtle, modifier = Modifier.padding(start = 8.dp))
    if (steps != null) {
        val now = text.trim().toIntOrNull() ?: prompt.toIntOrNull() ?: steps.first
        IconButton(Icons.Minus, "Fewer ${title.lowercase()}", 16.dp, enabled = now > steps.first) { draft.step((now - 1).coerceIn(steps)) }
        IconButton(Icons.Plus, "More ${title.lowercase()}", 16.dp, enabled = now < steps.last) { draft.step((now + 1).coerceIn(steps)) }
    }
    if (offers.isNotEmpty()) MenuButton("$title: choices", menu = {
        // Those that contain what is being typed, or all of them.
        val typed = draft.text.orEmpty().trim()
        val hits = if (typed.isEmpty()) offers else offers.filter { it.contains(typed, ignoreCase = true) }.ifEmpty { offers }
        MenuSection(offersNote, first = true) { for (offer in hits.take(80)) MenuItem(offer, checked = offer == value) { draft.type(offer); draft.commit() } }
    }) { FieldEnd(Icons.ChevronDown) }
    if (menu != null) MenuButton("More about the ${title.lowercase()}", menu = menu) { FieldEnd(Icons.Ellipsis) }
}

/** A mark that can be pressed at the end of a field. */
@Composable
private fun FieldEnd(icon: Icons) = Box(Modifier.size(Size.Target), Alignment.Center) { Icon(icon, 16.dp, Inks.FgMuted) }

/** Only to be read: a long one is there whole, on a phone under its name. */
@Composable
internal fun ShownSetting(title: String, value: String, hint: String?, waiting: String?, prompt: String, unit: String?, mono: Boolean, modifier: Modifier, mark: (@Composable () -> Unit)?, lines: Boolean = false, lang: Syntax.Lang = Syntax.Lang.Text) {
    val wide = LocalWide.current
    val long = value.length > 18 || "\n" in value
    val machine = mono && value.isNotEmpty()
    SettingRow(title, hint = hint, waiting = waiting, stacks = long, tall = long, modifier = modifier) {
        Row(
            if (long) Modifier.fillMaxWidth().heightIn(min = if (wide) Size.Field else 0.dp) else Modifier,
            Arrangement.spacedBy(8.dp, if (wide) Alignment.End else Alignment.Start), Alignment.CenterVertically,
        ) {
            mark?.invoke()
            // The body of a request can have thousands of lines, and what stands below it is to be reached.
            SelectionContainer(if (lines && long) Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()) else Modifier) { Text(if (value.isEmpty()) AnnotatedString(prompt) else if (unit != null) AnnotatedString("$value $unit") else coloured(value, lang), if (machine) Step.Caption else Step.Body, ink = Inks.FgMuted, mono = machine, tabular = true, align = if (wide) TextAlign.End else TextAlign.Start) }
        }
    }
}

/** A setting that is text, by its path. */
@Composable
fun TextSetting(
    path: String, hint: String? = null, prompt: String = "", check: Check? = null, mono: Boolean = false, long: Boolean = false,
    offers: List<String> = emptyList(), offersNote: String? = null, locked: Boolean = false, mark: (@Composable () -> Unit)? = null, menu: (@Composable ColumnScope.() -> Unit)? = null,
    lines: Boolean = false, example: String? = null, keys: Keys = Keys.Code, lang: Syntax.Lang = ChangeWords.lang(path),
    /** What is meant by what was typed: an image's name, of its page's address. */
    read: (String) -> String = { it },
) {
    val settings = LocalSettings.current
    SettingField(
        ChangeWords.label(path), settings[path].string.orEmpty(), hint, settings.waiting(path), prompt, check, mono = mono, long = long, lines = lines, lang = lang, example = example, offers = offers, offersNote = offersNote,
        locked = locked, keys = keys, modifier = Modifier.anchored(path), mark = mark, menu = menu,
    ) { settings.save(path, JSONValue.text(read(it))) }
}

/** A setting that is a number: whole and in a range, unless it is read and written in a way of its own. */
@Composable
fun NumberSetting(
    path: String, check: Check, hint: String? = null, prompt: String = "", unit: String? = null, steps: IntRange? = null, offers: List<String> = emptyList(), offersNote: String? = null,
    keys: Keys = Keys.Number, read: (String) -> Double? = { it.toDoubleOrNull() }, write: (Double) -> String = SettingCheck::plain,
) {
    val settings = LocalSettings.current
    SettingField(
        ChangeWords.label(path), if (settings.isSet(path)) settings[path].double?.let(write).orEmpty() else "", hint, settings.waiting(path), prompt, check, unit, steps = steps,
        offers = offers, offersNote = offersNote, keys = keys, modifier = Modifier.anchored(path),
    ) { settings.save(path, JSONValue.number(if (it.isEmpty()) null else read(it))) }
}

// Chosen

/** A switch that saves at once, and says under it why it could not. */
@Composable
fun SwitchControlRow(title: String, on: Boolean, hint: String? = null, waiting: String? = null, note: String? = null, tone: Tone? = null, modifier: Modifier = Modifier, save: suspend (Boolean) -> Unit) {
    val settings = LocalSettings.current
    var problem by remember { mutableStateOf<String?>(null) }
    // What it was switched to, until that is saved.
    var next by remember { mutableStateOf<Boolean?>(null) }
    val now = next ?: on
    SettingRow(title, hint = hint, waiting = waiting, problem = problem, note = note, tone = tone, value = if (settings.canEdit) null else if (now) "On" else "Off", modifier = modifier, control = if (!settings.canEdit) null else { {
        Switch(now, title, enabled = next == null) { to ->
            next = to
            settings.home.saving.launch {
                try { save(to); problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said } finally { next = null }
            }
        }
    } })
}

/** A setting that is on or off, by its path. */
@Composable
fun SwitchSetting(path: String, hint: String? = null) {
    val settings = LocalSettings.current
    SwitchControlRow(ChangeWords.label(path), SettingRules.isOn(path, settings[path]), hint, settings.waiting(path), modifier = Modifier.anchored(path)) { settings.save(path, JSONValue.Bool(it)) }
}

/** `hint`: what it does, in the open menu only. */
class SettingChoice(val id: String, val label: String, val hint: String? = null, val disabled: Boolean = false)

/** A setting with a few values: a field that opens a menu, where each says what it does. */
@Composable
fun ChoiceRow(
    title: String, value: String, options: List<SettingChoice>, hint: String? = null, waiting: String? = null, problem: String? = null, note: String? = null,
    /** What the field says, where that is more than the choice's name. */
    shown: String? = null,
    /** How what is chosen is doing. */
    dot: Tone? = null,
    prompt: String = "Choose", modifier: Modifier = Modifier, pick: (String) -> Unit,
) {
    val says = shown ?: options.firstOrNull { it.id == value }?.label
    if (!LocalSettings.current.canEdit) return SettingRow(title, hint = hint, waiting = waiting, note = note, value = says ?: prompt, modifier = modifier)
    SettingRow(title, hint = hint, waiting = waiting, problem = problem, note = note, stacks = true, modifier = modifier) {
        MenuButton("$title: ${says ?: prompt}", Modifier.fillMaxWidth(), menu = {
            for (option in options) MenuItem(option.label, checked = option.id == value, note = option.hint, enabled = !option.disabled) { pick(option.id) }
        }) {
            FieldFace {
                if (dot != null) Dot(dot)
                Text(says ?: prompt, Step.Body, ink = if (says == null) Inks.FgSubtle else Inks.Fg, lines = 1)
            }
        }
    }
}

/** Saves a choice at once, and keeps why it could not. */
@Composable
fun SavedChoiceRow(path: String, value: String, options: List<SettingChoice>, title: String? = null) {
    val settings = LocalSettings.current
    var problem by remember { mutableStateOf<String?>(null) }
    ChoiceRow(title ?: ChangeWords.label(path), value, options, waiting = settings.waiting(path), problem = problem, modifier = Modifier.anchored(path)) { next ->
        settings.home.saving.launch {
            try { settings.save(path, JSONValue.text(next)); problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said }
        }
    }
}

/** What a field looks like that opens something: what is chosen, and the arrow. */
@Composable
fun FieldFace(arrow: Boolean = true, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Control.dp)).background(Inks.Field.color).heightIn(min = Size.Field).padding(start = 14.dp, end = 17.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp), Alignment.CenterVertically, content)
    if (arrow) Icon(Icons.ChevronDown, 16.dp, Inks.FgMuted)
}

/** The same as something to press. */
@Composable
fun FieldPress(label: String, says: String, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) =
    Box(Modifier.clip(RoundedCornerShape(Corner.Control.dp)).clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "$label: $says" }) { FieldFace(content = content) }

// Advanced

/** A row most services leave alone, and whether it is set here. */
class AdvancedRow(
    val id: String, val set: Boolean,
    /** Rows with an address of their own that come with this one. */
    val brings: Set<String> = emptySet(),
)

/**
 * What most services leave alone, folded at the end of a pane. A row that is set stands above the fold, where it
 * is seen; which ones do is decided when the pane opens, so none moves while it is used.
 */
@Composable
fun Advanced(rows: List<AdvancedRow>, content: @Composable (String) -> Unit) {
    val target = LocalSettings.current.target
    val shown = remember { rows.filter { it.set }.map { it.id }.toSet() }
    var open by remember { mutableStateOf(false) }
    val (above, folded) = rows.map { it.id }.partition { it in shown }
    LaunchedEffect(target) { if (rows.any { it.id in folded && (target == it.id || target in it.brings) }) open = true }
    for (id in above) key(id) { content(id) }
    if (folded.isEmpty()) return
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.surface(), label = "turn")
    Row(
        Modifier.fillMaxWidth().pressRow { open = !open }.semantics { stateDescription = if (open) "Open" else "Closed" }.heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Text("Advanced", Step.Body, Medium, Inks.FgMuted, Modifier.weight(1f))
        Icon(Icons.ChevronDown, 16.dp, Inks.FgSubtle, Modifier.offset(x = 4.dp).rotate(turn))
    }
    if (open) for (id in folded) key(id) { content(id) }
}

// In a dialog

/** Takes away what a dialog sets, at its other end: "Remove Schedule". */
class Removal(val label: String, val run: suspend () -> Unit)

/** A dialog that sets something: its fields, why it could not be saved, and its two buttons. Who may only look reads what is set. */
@Composable
fun SettingForm(title: String, text: String? = null, submit: String = "Save", removal: Removal? = null, save: suspend () -> Unit, fields: @Composable ColumnScope.() -> Unit) {
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val dismiss = LocalDismiss.current
    suspend fun attempt(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        try { work(); problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said } finally { busy = false }
    }
    DialogFrame(title, text, actions = if (LocalSettings.current.canEdit) listOfNotNull(
        removal?.let { { WorkButton(it.label, Kind.Destructive, enabled = !busy) { attempt(it.run) } } },
        { CancelButton() },
        { WorkButton(submit, Kind.Primary, enabled = !busy) { attempt(save) } },
    ) else listOf({ MainButton("Done", leaves = true) { dismiss() } })) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
            fields()
            problem?.let { Text(it, Step.Caption, ink = Inks.Danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) }
        }
    }
}

/** A field of a dialog: its name over it, what it is in inside it, and what is wrong under it. */
@Composable
fun FormInput(
    label: String, text: String, onChange: (String) -> Unit, prompt: String = "", unit: String? = null, mono: Boolean = false, long: Boolean = false, hint: String? = null,
    keys: Keys = Keys.Code, focusesFirst: Boolean = false, check: Check? = null,
    /** What to say when it is empty and the dialog was sent; without it, it may be. */
    wants: String? = null,
    /** What is wrong is said once it was left, the dialog was sent or nobody types any more. */
    patient: Boolean = false, modifier: Modifier = Modifier,
    /** What it is written in, for its colours. */
    lang: Syntax.Lang = if (mono && long) Syntax.Lang.Shell else Syntax.Lang.Text,
) {
    var left by remember { mutableStateOf(false) }
    val problem = if (text.isBlank()) wants else check?.invoke(text.trim())
    val wrong = if (text.isBlank() || patient && !left) null else problem
    if (patient) LaunchedEffect(text) { if (text.isNotEmpty()) { left = false; delay(1500); left = true } }
    FormField(label, hint, wrong, problem, modifier) {
        val watch = Modifier.onFocusChanged { if (!it.hasFocus && text.isNotEmpty()) left = true }
        if (!LocalSettings.current.canEdit) ReadInput(label, text, prompt, unit, mono, lang)
        else if (long) TextArea(label, text, onChange, prompt, mono, 1..6, wrong != null, focusesFirst, modifier = watch, lang = lang)
        else Field(
            label, text, onChange, prompt, mono, wrong = wrong != null, focusesFirst = focusesFirst, keyboard = when (keys) { Keys.Code -> KeyboardType.Ascii; Keys.Name, Keys.Value -> KeyboardType.Text; Keys.Number -> KeyboardType.Decimal },
            capitals = if (keys == Keys.Name) KeyboardCapitalization.Sentences else KeyboardCapitalization.None, modifier = watch, lang = lang,
            trail = unit?.let { { Text(it, Step.Body, ink = Inks.FgSubtle, modifier = Modifier.padding(end = 8.dp)) } },
        )
    }
}

@Composable
private fun ReadInput(label: String, text: String, prompt: String, unit: String?, mono: Boolean, lang: Syntax.Lang) {
    val set = text.isNotEmpty()
    val shown = if (set) text else prompt
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Control.dp)).background(Inks.Field.color).heightIn(min = Size.Field).padding(horizontal = 14.dp, vertical = 9.dp).semantics(mergeDescendants = true) { contentDescription = label },
        Alignment.CenterStart,
    ) { SelectionContainer { Text(if (unit != null && shown.toDoubleOrNull() != null) AnnotatedString("$shown $unit") else coloured(shown, if (set) lang else Syntax.Lang.Text), if (mono && set) Step.Caption else Step.Body, ink = if (set) Inks.Fg else Inks.FgMuted, mono = mono && set) } }
}

/** Something in a dialog that is on or off, and what that does. */
@Composable
fun FormSwitch(label: String, on: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp)) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
        Text(label, Step.Body, Medium, Inks.Fg)
        if (hint != null) Text(hint, Step.Caption, ink = Inks.FgMuted)
    }
    if (LocalSettings.current.canEdit) Switch(on, label, onChange = onChange) else Text(if (on) "On" else "Off", Step.Body, ink = Inks.FgMuted)
}
