package build.servera.app.pages.variables

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.model.InstallationHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.Saving
import build.servera.app.pages.service.does
import build.servera.app.pages.service.setPublic
import build.servera.core.APIError
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.attempt
import build.servera.core.said
import build.servera.core.variables.Dotenv
import build.servera.core.variables.ListedVariable
import build.servera.core.variables.References
import build.servera.core.variables.VariableChange
import build.servera.core.variables.VariableList
import build.servera.core.variables.VariablePatch
import build.servera.core.variables.VariableProblem
import build.servera.design.Clipboard
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * The variables of a service, or those the services of a project share, in the environment in view. What it
 * shows is what the server last said with the edits on top that it has not answered yet: an edit shows at once,
 * a slow answer never brings an old value back, and a refused edit is simply gone.
 */
@Stable
class VariableStore(
    val project: ProjectModel, private val home: InstallationHome, private val context: Context,
    /** None: the shared ones. */
    val service: UUID?,
) {
    private val environment = project.environmentID
    private val client = project.client
    private val query = project.query
    val own: String? = service?.toString()

    private var answer: VariableList? = null
    private var references: References? = null
    var failure by mutableStateOf<String?>(null)
        private set
    /** Who may only look around may not read these. */
    var refused by mutableStateOf(false)
        private set
    /** Something runs with these, so that a change waits for a deploy. */
    private var deployed = false
    /** What runs can give a value back. */
    private var restorable by mutableStateOf(false)

    private class Flying(val edit: VariableList.Edit) { var taken = false }
    private val flying = ArrayList<Flying>()
    private var asked = 0
    private var heard = 0
    /** What is sent for a name waits for what was sent for it before, or two edits could arrive the wrong way round. */
    private val turns = HashMap<String, Job>()
    /** Being given back by the server. */
    private val returning = HashSet<String>()
    /** The rows of names that were renamed: a variable keeps its row under a new name. */
    private val ids = HashMap<String, String>()
    private var made = 0
    /** Nobody looks at it any more: what goes wrong is said wherever they are now. */
    private var left = false

    /** Marked for a moment: rows that are new, or were just saved. */
    var fresh by mutableStateOf(emptySet<String>())
        private set
    var saved by mutableStateOf(emptySet<String>())
        private set
    /** What a value was before it was edited here, where the server cannot give it back. */
    private val before = mutableStateMapOf<String, String>()

    // What is open

    var shown by mutableStateOf(false)
    var find by mutableStateOf("")
    var cell by mutableStateOf<OpenCell?>(null)
        private set
    var adding by mutableStateOf<Adding?>(null)
        private set
    private var added: String? = null
    var question by mutableStateOf<Question?>(null)
    var text by mutableStateOf<ListAsText?>(null)

    // The list

    /** The list as it stands, with what is on its way. */
    var list by mutableStateOf<VariableList?>(null)
        private set
    var refs by mutableStateOf<References?>(null)
        private set
    var rows by mutableStateOf(emptyList<VariableList.Row>())
        private set
    var problems by mutableStateOf(emptyMap<String, VariableProblem>())
        private set
    /** What the server says about none of them in particular. */
    var further by mutableStateOf(emptyList<String>())
        private set
    var busy by mutableStateOf(emptySet<String>())
        private set
    /** The project's services that were deleted and can still be put back. */
    var deleted: List<VariableProblem.Gone> = emptyList()
        set(now) {
            if (now == field) return
            field = now
            gone = now + (gone - now.toSet())
            settle()
        }
    /** The same, with one that is back until the list knows it again: meanwhile no other service is offered in its place. */
    private var gone: List<VariableProblem.Gone> = emptyList()

    private fun settle() {
        val answer = answer ?: return
        val now = flying.fold(answer) { list, it -> list.with(it.edit, deployed) }
        list = now
        rows = now.rows(restorable, ids)
        busy = flying.filter { !it.taken }.flatMapTo(HashSet()) { it.edit.patch.touched - it.edit.patch.remove.orEmpty().toSet() } + returning
        val refs = references?.with(now.variables.map { it.key }, own)
        this.refs = refs
        if (refs != null) {
            problems = VariableProblem.of(now, refs, own, gone).rows
            // Said by the server alone, so as of its last answer.
            further = VariableProblem.of(answer, refs, own, gone).rest
        }
        cell?.typed?.let { if (!it.isName) it.references = refs }
        adding?.value?.references = refs
        text?.typed?.references = refs
        counts[count] = rows.size
    }

    private val count = "${service ?: project.id}.$environment"
    val lastCount: Int get() = counts[count] ?: 3

    // Reading

    suspend fun run(): Nothing { while (true) { load(); home.live.wait(10, project.id) } }

    suspend fun load() {
        val turn = ++asked
        val deleted = deleted
        try {
            val (led, read) = coroutineScope {
                val led = async { attempt { client.get<References>("/projects/${project.id}/references", query) } }
                val read = if (service == null) shared() else owned(service)
                led.await() to read
            }
            if (turn <= heard) return
            heard = turn
            if (led != null) references = led
            answer = read.list
            gone = deleted
            deployed = read.deployed
            restorable = read.restorable
            failure = null
            refused = false
            settle()
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (answer != null) return
            refused = (e as? APIError)?.status == 403
            failure = Unread.why(e)
        }
    }

    private class Read(val list: VariableList, val deployed: Boolean = false, val restorable: Boolean = false)

    @Serializable
    private class Held(
        val variables: List<ListedVariable> = emptyList(), val resolved: Map<String, String> = emptyMap(), val sealed: List<String> = emptyList(),
        val warnings: List<String> = emptyList(), val provided: List<String> = emptyList(), val public: List<String> = emptyList(),
    )
    @Serializable private class Waiting(val deploymentId: Id? = null, val variables: List<VariableChange> = emptyList(), val variablesRestorable: Boolean = false)
    @Serializable private class SharedWaiting(val services: List<Entry> = emptyList()) {
        @Serializable class Entry(val changes: Of = Of())
        @Serializable class Of(val shared: List<VariableChange> = emptyList())
    }

    private suspend fun owned(service: UUID): Read = coroutineScope {
        val waiting = async { attempt { client.get<Waiting>("/services/$service/changes", query) } }
        val held: Held = client.get("/services/$service/variables", query)
        val changes = waiting.await()
        val unreadable = held.sealed.toSet()
        Read(
            VariableList(
                held.variables, held.resolved, unreadable, held.provided, VariableList.shared(held.variables, held.resolved, unreadable, held.provided), held.warnings,
                held.public.toSet(), changes?.variables.orEmpty().associateBy { it.key },
            ),
            changes?.deploymentId != null, changes?.variablesRestorable == true,
        )
    }

    private suspend fun shared(): Read = coroutineScope {
        // What waits is known per service: each has its own deployment to compare with.
        val waiting = async { attempt { client.get<SharedWaiting>("/projects/${project.id}/changes", query) } }
        val held: Held = client.get("/projects/${project.id}/shared-variables", query)
        val changes = waiting.await()?.services.orEmpty().flatMap { it.changes.shared }.distinctBy { it.key }
        Read(VariableList(held.variables, changes = changes.associateBy { it.key }))
    }

    // Changing

    private suspend fun edit(patch: VariablePatch) {
        val list = list ?: return
        val mine = Flying(list.edit(patch, deployed))
        flying += mine
        settle()
        try {
            inTurn(patch.touched) { client.send("PATCH", if (service != null) "/services/$service/variables" else "/projects/${project.id}/shared-variables", patch, query) }
        } catch (e: Exception) {
            flying -= mine
            settle()
            throw e
        }
        mine.taken = true
        settle()
        home.scope.launch {
            load()
            flying -= mine
            settle()
            told()
        }
    }

    /** The map and what waits for a deploy hear of it. */
    private suspend fun told() {
        if (service != null) project.edited += service
        project.loadServices()
    }

    /** Goes on when the page is left meanwhile. */
    private suspend fun inTurn(names: Set<String>, send: suspend () -> Unit) {
        val before = names.mapNotNull(turns::get)
        val mine = home.scope.async { Saving.hold { before.joinAll(); send() } }
        for (name in names) turns[name] = mine
        mine.await()
    }

    private fun markFresh(names: Set<String>) {
        fresh += names
        home.scope.launch { delay(1800); fresh -= names }
    }
    private fun markSaved(name: String) {
        saved += name
        home.scope.launch { delay(1600); saved -= name }
    }

    private fun tries(work: suspend () -> Unit) { home.does(work) }

    /** A refusal is said where it was typed, with what was typed; or in a toast, once someone types elsewhere or has left. */
    private fun notSaved(what: String, why: String, there: () -> Unit, again: () -> Unit) {
        val typing = cell != null || adding?.let { it.name.text.isNotEmpty() || it.value.text.isNotEmpty() } == true
        if (!left && !typing) there() else home.toasts.show("$what: $why", Tone.Danger, action = "Try Again", perform = again)
    }

    /** What runs still has it, so the server can give it back; deleted, it stays in the list until the next deploy. */
    private fun stays(key: String) = deployed && restorable && list?.changes?.get(key)?.change != VariableChange.Kind.Added

    /** Nobody can read its value and no deployment has it: once it is gone, it is gone. */
    fun irreplaceable(v: ListedVariable): Boolean = v.isSealed && !stays(v.key)

    /** Saves a patch and says what it did, with the way back. */
    private suspend fun commit(patch: VariablePatch, unread: List<Dotenv.Refusal> = emptyList()) {
        val list = list ?: return
        val back = list.inverse(patch)
        val words = listOfNotNull(list.counts(patch).said, VariableList.leftOut(unread)).joinToString(". ")
        markFresh(patch.set.orEmpty().keys)
        edit(patch)
        say(words, back)
    }

    private fun say(words: String, back: VariablePatch?) {
        if (back == null) home.toasts.show(words) else home.toasts.show(words, action = "Put Back") { tries { edit(back) } }
    }

    /** Text that was pasted anywhere on the page; false when it is not a .env file. */
    fun paste(text: String): Boolean {
        if (list == null) return false
        paste(Dotenv.pasted(text) ?: return false)
        return true
    }

    fun paste(env: Dotenv.Parsed) {
        val list = list ?: return
        val set = list.news(env.values)
        if (set.isEmpty()) {
            home.toasts.show(env.values.keys.singleOrNull()?.let { "$it has that value already" } ?: "They are all here already", Tone.Neutral)
            return
        }
        find = ""
        val lost = list.variables.filter { it.key in set && irreplaceable(it) }.map { it.key }
        if (lost.isEmpty()) return tries { commit(VariablePatch(set), env.errors) }
        question = Question(
            "Replace ${lost.singleOrNull() ?: "${lost.size} Sealed Values"}?",
            if (lost.size == 1) "It is sealed, so nobody has its value to put back." else "Nobody has their values to put back.", "Replace", danger = true,
        ) { commit(VariablePatch(set), env.errors) }
    }

    /** Throws what the server refused, for the sheet it was typed in. */
    suspend fun set(key: String, value: String) {
        val old = list?.get(key)
        edit(VariablePatch(mapOf(key to value)))
        markSaved(key)
        if (!restorable && old != null && !old.isSealed && key !in before) before[key] = old.value
    }

    suspend fun rename(from: String, to: String, value: String? = null) {
        val patch = (list ?: return).renamed(from, to, refs, own).let { if (value == null) it else it.copy(set = it.set.orEmpty() + (to to value)) }
        // What a deployment has stays in the list as deleted, beside a new row.
        val moves = !stays(from)
        fun move(a: String, b: String) {
            ids[b] = ids[a] ?: a
            ids[a] = "$a ${++made}"
        }
        if (moves) move(from, to)
        markFresh(setOf(to))
        try { edit(patch) } catch (e: Exception) {
            if (moves) { move(to, from); settle() }
            throw e
        }
    }

    /** Deletes one, with a question first where nobody could put it back. */
    fun delete(v: ListedVariable) { if (irreplaceable(v)) question = deleting(v) else tries { drop(v.key) } }

    fun deleting(v: ListedVariable) = Question("Delete ${v.key}?", "It is sealed, so nobody has its value to put back.", "Delete", danger = true) { drop(v.key) }

    private suspend fun drop(key: String) {
        val patch = VariablePatch(remove = listOf(key))
        val back = (list ?: return).inverse(patch)
        val leaves = !stays(key)
        edit(patch)
        if (leaves) say("$key deleted", back)
    }

    fun sealing(v: ListedVariable) = Question("Seal ${v.key}?", "Nobody can read it again. Deployments still get it.", "Seal") { edit(VariablePatch(seal = listOf(v.key))) }

    fun canPutBack(key: String): Boolean = if (restorable) list?.changes?.get(key)?.change == VariableChange.Kind.Edited else key in before

    @Serializable private class Keys(val keys: List<String>)

    /** Gives it the value that runs, or the one it had before it was edited here. */
    suspend fun putBack(key: String) {
        if (!restorable) {
            edit(VariablePatch(mapOf(key to (before.remove(key) ?: return))))
        } else if (service != null) {
            returning += key
            settle()
            try {
                inTurn(setOf(key)) { client.send("POST", "/services/$service/changes/discard", Keys(listOf(key)), query) }
                load()
                told()
            } finally { returning -= key; settle() }
        }
        markSaved(key)
    }

    /** Takes back that everybody may read it. */
    fun noLongerPublic(key: String) {
        if (service == null) return
        tries {
            project.setPublic(listOf(key), false, service)
            load()
            home.toasts.show("$key is not meant to be public any more", Tone.Neutral, action = "Put Back") { tries { project.setPublic(listOf(key), true, service); load() } }
        }
    }

    // Copying

    fun copy(v: ListedVariable) {
        Clipboard.copy(context, list?.copied(v) ?: return, secret = true)
        home.toasts.show("${v.key} copied")
    }

    fun copyAll() {
        val (text, count, left) = list?.toCopy ?: return
        if (count == 0) {
            home.toasts.show(if (left == 1) "It is sealed, so nobody can copy it" else "They are all sealed, so nobody can copy them", Tone.Neutral)
            return
        }
        Clipboard.copy(context, text, secret = true)
        home.toasts.show("${Format.plural(count, "variable")} copied" + if (left > 0) ", $left sealed ${if (left == 1) "one is" else "ones are"} left out" else "")
    }

    // In a row

    /** Opens a row's value or its name, and first ends what was open: it is saved, as whatever is left. */
    fun open(key: String, part: OpenCell.Part = OpenCell.Part.Value, draft: String? = null, error: String? = null, replacing: IntRange? = null) {
        leave()
        sayUnsaved()
        val v = list?.get(key) ?: return
        val name = part == OpenCell.Part.Name
        val start = replacing?.let(TypedText.Start::At) ?: if (draft == null) TypedText.Start.All else TypedText.Start.End
        val next = OpenCell(key, part, TypedText(draft ?: if (name) key else v.value, name, start, if (name) null else refs, own, key))
        next.error = error
        next.typed.apply {
            onEnter = { finish(next) }
            onTab = { finish(next); true }
            onReplaced = { finish(next) }
            onBlur = { finish(next, leaving = true) }
            onEscape = { cell = null }
            onChange = { next.error = null }
        }
        cell = next
    }

    /** Whatever is typed somewhere is done. */
    private fun leave() {
        cell?.let { finish(it, leaving = true) }
        adding?.let(::left)
    }

    private fun finish(open: OpenCell, leaving: Boolean = false) {
        val list = list ?: return
        val v = list[open.key]
        if (cell !== open || v == null) return
        val text = open.typed.text
        if (open.part == OpenCell.Part.Value) {
            open.error = VariableList.refusal(open.key, text)
            if (open.error != null) return
            cell = null
            // A sealed value left empty was not replaced.
            if (if (v.isSealed) text.isNotEmpty() else text != v.value) save(open.key, text)
        } else {
            if (text == open.key || leaving && text.isEmpty()) { cell = null; return }
            open.error = VariableList.refusal(text, "") ?: if (list[text] != null) "$text exists already" else null
            if (open.error != null) return
            cell = null
            renameTyped(open.key, text)
        }
    }

    private fun save(key: String, value: String) {
        home.scope.launch {
            try { set(key, value) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                notSaved("$key was not saved", e.said, there = { open(key, draft = value, error = e.said) }, again = { save(key, value) })
            }
        }
    }

    private fun renameTyped(key: String, name: String) {
        home.scope.launch {
            try { rename(key, name) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                notSaved("$key was not renamed", e.said, there = { open(key, OpenCell.Part.Name, name, e.said) }, again = { renameTyped(key, name) })
            }
        }
    }

    /** What was typed and cannot be saved is not lost without a word when something else is opened, or the page is left. */
    private fun sayUnsaved() {
        val old = cell ?: return
        val why = old.error ?: return
        cell = null
        val what = "${old.key} was not ${if (old.part == OpenCell.Part.Name) "renamed" else "saved"}: $why"
        if (left) home.toasts.show(what, Tone.Danger)
        else home.toasts.show(what, Tone.Danger, action = "Try Again") { open(old.key, old.part, old.typed.text, why) }
    }

    // Coming and going

    fun came() { left = false }

    /** The page is left with what is typed: that is done, as any field that is left. */
    fun went() {
        left = true
        leave()
        sayUnsaved()
        adding?.takeIf { it.value.text.isNotEmpty() }?.let {
            home.toasts.show("${it.name.text.ifEmpty { "The new variable" }} was not added: ${refusal(it) ?: "It has no name"}", Tone.Danger)
        }
        adding = null
    }

    /** Takes what a problem offers to mend it. */
    fun mend(key: String, value: String) {
        leave()
        save(key, value)
    }

    // A new one

    fun add(name: String = "", value: String = "", error: String? = null) {
        leave()
        sayUnsaved()
        val next = Adding(
            TypedText(name, true, if (name.isEmpty()) TypedText.Start.End else null),
            TypedText(value, false, if (name.isEmpty()) null else TypedText.Start.End, refs, own, name),
        )
        next.error = error
        next.asked = error != null
        next.name.onChange = {
            next.error = null
            next.asked = false
            splitTyped(next.name, next.value)
        }
        next.value.onChange = { next.error = null }
        next.name.onPaste = { text ->
            val env = Dotenv.pasted(text)
            if (env != null) { if (env.values.size == 1 && next.name.text.isEmpty()) fill(env, next.name, next.value) else { next.taken = true; paste(env); adding = null } }
            env != null
        }
        // A whole file in the value, with nothing else typed, is no value either.
        next.value.onPaste = { text ->
            val env = if (next.name.text.isEmpty() && next.value.text.isEmpty()) Dotenv.pasted(text)?.takeIf { it.values.size > 1 } else null
            if (env != null) { next.taken = true; paste(env); adding = null }
            env != null
        }
        next.name.onEnter = {
            next.asked = true
            if (Dotenv.isName(next.name.text) && list?.get(next.name.text) == null) next.value.focus()
        }
        next.name.onTab = { next.value.focus(); true }
        next.value.onTab = { next.name.focus(); true }
        next.value.onEnter = ::addTyped
        for (typed in listOf(next.name, next.value)) {
            typed.onEscape = { adding = null }
            typed.onBlur = { if (!next.name.focused && !next.value.focused) left(next) }
        }
        adding = next
    }

    /** Why what is typed cannot be added yet. */
    fun refusal(adding: Adding): String? {
        val name = adding.name.text
        return if (name.isEmpty()) null else if (list?.get(name) != null) "$name exists already" else VariableList.refusal(name, adding.value.text)
    }

    /** Adds what is typed, and goes on to the next one. */
    fun addTyped() {
        val adding = adding ?: return
        adding.asked = true
        val name = adding.name.text
        val value = adding.value.text
        if (name.isEmpty()) return adding.name.focus()
        if (refusal(adding) != null) return
        adding.name.set("")
        adding.value.set("")
        adding.value.name = ""
        adding.asked = false
        adding.name.focus()
        send(name, value)
    }

    /** Throws what the server refused, for the sheet it was typed in. */
    suspend fun addNow(name: String, value: String) {
        if (!VariableList.named(name, find)) find = ""
        markFresh(setOf(name))
        added = name
        edit(VariablePatch(mapOf(name to value)))
    }

    /** The new row is not where anyone looks. */
    fun unseen(key: String) {
        if (added != key) return
        added = null
        home.toasts.show("$key added")
    }

    private fun send(name: String, value: String) {
        home.scope.launch {
            try { addNow(name, value) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                notSaved("$name was not saved", e.said, there = { add(name, value, e.said) }, again = { send(name, value) })
            }
        }
    }

    private fun left(old: Adding) {
        if (adding !== old || old.taken) return
        val name = old.name.text
        val value = old.value.text
        if (name.isEmpty() && value.isEmpty()) adding = null
        else if (name.isNotEmpty() && value.isNotEmpty() && refusal(old) == null) {
            // Left with a name and a value it is done, as any field that is left.
            adding = null
            send(name, value)
        } else old.asked = true
    }

    fun stopAdding() { adding = null }

    // As text

    fun editAsText() {
        leave()
        text = ListAsText(list ?: return, refs, own)
    }

    suspend fun save(text: ListAsText) = commit(text.edit.first)

    /** Closed with something typed: it can be put back. */
    fun closed(old: ListAsText) {
        text = null
        if (old.differs && !old.done) home.toasts.show("The text was not saved", Tone.Neutral, action = "Put Back") { text = old.again() }
    }

    /** Nothing stays in the open while nobody looks. */
    fun hide() {
        shown = false
        if (text?.differs == false) text = null
        cell?.let { if (it.part == OpenCell.Part.Value && it.typed.text == list?.get(it.key)?.value) cell = null }
    }

    companion object {
        /** How many rows a list had when it was last shown, so that waiting for it has the same height. */
        private val counts = HashMap<String, Int>()

        /** KEY=value, typed or pasted in one go, is both. */
        internal fun splitTyped(name: TypedText, value: TypedText) {
            val typed = name.text
            val equals = typed.indexOf('=')
            if (equals > 0) {
                val rest = typed.substring(equals + 1)
                name.set(VariableList.asName(typed.substring(0, equals).trim()))
                if (rest.isNotEmpty()) value.set(rest)
                value.focus()
            }
            value.name = name.text
        }

        /** One variable fills the two fields. */
        internal fun fill(env: Dotenv.Parsed, name: TypedText, value: TypedText) {
            val (key, held) = env.values.entries.first()
            name.set(key)
            value.name = key
            value.set(held)
            value.focus()
        }
    }
}

/** A row's value or name while it is typed. */
@Stable
class OpenCell(val key: String, val part: Part, val typed: TypedText) {
    enum class Part { Value, Name }
    var error by mutableStateOf<String?>(null)
}

/** A new variable while it is typed. */
@Stable
class Adding(val name: TypedText, val value: TypedText) {
    /** What is wrong is said when someone goes on, not while they type. */
    var asked by mutableStateOf(false)
    /** Why the server did not take it. */
    var error by mutableStateOf<String?>(null)
    /** A whole file was pasted: what was typed in is done. */
    internal var taken = false
}

/** The whole list as the text of a .env file. */
@Stable
class ListAsText(
    /** The list as it was when the text was made: what someone else adds meanwhile is not a line that is gone. */
    private val from: VariableList, refs: References?, private val service: String?, text: String = from.asText,
) {
    val typed = TypedText(text, start = TypedText.Start.End, references = refs, service = service)
    var error by mutableStateOf<String?>(null)
    /** Saved, or given up on purpose. */
    internal var done = false
    init { typed.onChange = { error = null } }

    val edit: Pair<VariablePatch, List<Dotenv.Refusal>> by derivedStateOf { from.fromText(typed.text) }
    val differs: Boolean get() = edit.let { (patch, errors) -> errors.isNotEmpty() || ahead(patch).isNotEmpty() }
    fun ahead(patch: VariablePatch): String = from.counts(patch).ahead
    fun again() = ListAsText(from, typed.references, service, typed.text)
}

/** Asked before what nobody can take back. */
class Question(val title: String, val text: String, val action: String, val danger: Boolean = false, val yes: suspend () -> Unit)
