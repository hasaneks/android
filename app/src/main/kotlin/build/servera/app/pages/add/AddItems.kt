package build.servera.app.pages.add

import build.servera.core.add.AddChoice
import build.servera.core.add.AddDatabase
import build.servera.core.add.AddProvider
import build.servera.core.add.AddTemplate
import build.servera.design.Icons

/** A row: what it is, and what pressing it does. */
class AddItem(
    val id: String, val mark: Mark? = null,
    /** What the keyboard's Go does, said before the name: "Deploy", "Create". */
    val verb: String? = null,
    val name: String,
    /** Before the name and quieter: whose repository it is. */
    val of: String? = null,
    /** After the name and quieter. */
    val hint: String? = null,
    /** The hint where nothing stands beside the list. */
    val small: String? = null,
    val end: End? = null,
    /** What is wrong with it, on a line of its own. */
    val problem: String? = null,
    /** Said above the row, when a new kind begins. */
    val heading: String? = null,
    /** It leads out of the app, though it works first. */
    val leaves: Boolean = false,
    /** Asks whether it should go: for what the workspace made itself. */
    val delete: (() -> Unit)? = null,
    /** Reads ahead what pressing it will need. */
    val ahead: (() -> Unit)? = null,
    val act: Act,
) {
    sealed interface Mark {
        data class Drawn(val icon: Icons) : Mark
        data object Done : Mark
        data class Choice(val choice: AddChoice) : Mark
        data class Provider(val provider: AddProvider) : Mark
        data class Database(val database: AddDatabase) : Mark
        data class Template(val icon: String?) : Mark
        data class Image(val image: String) : Mark
    }
    sealed interface End {
        data class Said(val text: String) : End
        data class Logos(val choice: AddChoice) : End
    }
    /** What pressing it does: at once here, somewhere else for a while, or a page in the browser. */
    sealed interface Act {
        class Now(val act: () -> Unit) : Act
        class Work(val work: suspend () -> Unit) : Act
        class Open(val address: String) : Act
    }
}

/** What a step shows under the field. */
class AddView(
    /** What the field asks for. */
    val ask: String, items: List<AddItem> = emptyList(),
    /** The answer is on its way: the shapes of rows. */
    val waiting: Boolean = false,
    /** Why there is nothing, or what went wrong. */
    val note: Note? = null,
    /** What is typed is not shown. */
    val secret: Boolean = false,
    /** The templates of the rows: on a wide surface the one in view stands beside the list. */
    val templates: List<AddTemplate>? = null,
    /** Work for an agent. */
    val agent: Boolean = false,
    /** A URL is asked for: how it is called stands at the field's end. */
    val call: Boolean = false,
) {
    data class Note(val text: String, val bad: Boolean = false)

    /** Two readings of one text can be the same thing: it is there once. */
    val items = items.distinctBy { it.id }
    fun noted(note: Note) = AddView(ask, items, waiting, note, secret, templates, agent, call)
}
