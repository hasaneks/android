package build.servera.core.database

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import build.servera.core.backups.BackupReason
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/** What the server says, with its full stop. */
private val String.whole: String get() = if (isEmpty() || last() in ".!?…") this else "$this."

/** Tables whose rows disappeared from a database (GET /projects/{id}/losses, ADR 0107 and 0126). */
@Serializable
data class DataLoss(
    val id: Id, val serviceId: Id,
    /** The database's name. */
    val service: String = "",
    /** open, copied or dismissed. */
    val state: String = "",
    /** A deploy dropped them, or it is known to happen: a line in the activity, no alarm. */
    val quiet: Boolean? = null,
    val title: String = "", val detail: String = "", val happenedAt: Time,
    /** The time is read from the database's own log; otherwise it is the minute they were first missing. */
    val exact: Boolean = false,
    /** Why they cannot be opened again right now. */
    val problem: String? = null,
    val copy: Copy? = null, val bringBack: Back? = null, val endedWhy: String? = null,
) {
    /**
     * The database beside the live one in which they are open again. `state`: preparing, ready or failed;
     * `serviceId` is missing until it is made, and after it is deleted.
     */
    @Serializable data class Copy(val state: String = "", val serviceId: Id? = null, val detail: String? = null)
    /** Their way back into the live database: running, done or failed. */
    @Serializable data class Back(val state: String = "", val detail: String? = null)

    /** It is about a single table or database: "Open It Again". */
    val one: Boolean get() = title.startsWith("The ")
    val them: String get() = if (one) "It" else "Them"
    val busy: Boolean get() = copy?.state == "preparing" || bringBack?.state == "running"
    /** "The lost tables are back in postgres" */
    val backIn: String get() = "The lost ${if (title.startsWith("The database ")) "database is" else if (one) "table is" else "tables are"} back in $service"
}

/** What bringing them back would do, read from both databases (GET /losses/{id}/bring-back). */
@Serializable
data class BackPlan(
    val tables: List<Table> = emptyList(), val others: List<Other> = emptyList(),
    /** Why it cannot be done now. */
    val problem: String? = null,
) {
    /** `action`: create, fill or skip. */
    @Serializable data class Table(val database: String, val schema: String = "", val name: String, val action: String, val why: String? = null)
    @Serializable data class Other(val kind: String)

    /** "users", "audit.entries"; with the database's name where there is more than one. */
    fun name(t: Table): String {
        val name = if (t.schema == "public" || t.schema.isEmpty()) t.name else "${t.schema}.${t.name}"
        return if (tables.distinctBy { it.database }.size > 1) "${t.database}: $name" else name
    }

    /** What would happen, in a sentence or two (web/src/features/database/losses.ts). */
    fun words(service: String): String {
        if (!problem.isNullOrEmpty()) return BackupReason.sentence(problem.whole)
        val made = tables.count { it.action == "create" }
        val filled = tables.count { it.action == "fill" }
        val one = made + filled == 1
        val all = listOfNotNull(
            if (made > 0) "${Format.plural(made, "table")} ${if (made == 1) "is" else "are"} created again" else null,
            if (filled > 0) "${if (made > 0) Format.count(filled) else Format.plural(filled, "empty table")} ${if (filled == 1) "is" else "are"} filled" else null,
        ).joinToString(" and ")
        // A key to or from a table that stayed is checked against its rows, which must not change meanwhile.
        val keys = others.any { it.kind == "foreign key" }
        // MySQL, which has no schemas, cannot take the making of a table back: they come first, at once, and the rows after.
        val inTwo = made > 0 && filled > 0 && tables.any { it.schema.isEmpty() }
        val how = if (inTwo) "Those that are gone come back first, all or none, and the empty ones are filled right after" else "It is all or nothing"
        return listOfNotNull(
            "${all.ifEmpty { "What belongs to them is made again" }}, with everything ${if (one) "it" else "they"} held then. $how${if (keys) "" else ", and nothing else in $service changes"}.",
            if (keys) "${if (one) "Its" else "Their"} foreign keys to and from other tables come back too, and writes to those wait until it is done." else null,
            if (filled > 0) "Writes to ${if (filled == 1) "the table that is" else "the tables that are"} filled wait until it is done." else null,
        ).joinToString(" ")
    }
}

/** One loss as it is now, and the one thing to do next. */
data class LossWords(
    val title: String, val note: String = "",
    /** The last try went wrong. */
    val failed: Boolean = false,
    /** Why nothing can be done now. */
    val problem: String? = null,
    /** What its button does next; none where nothing can be done. */
    val step: Step? = null,
    /** That is being done. */
    val busy: Boolean = false,
) {
    enum class Step { Reopen, Back }

    companion object {
        /** On the database's own page its name is said already; `elsewhere` is the copy's. */
        fun of(l: DataLoss, now: Instant = Instant.now(), elsewhere: Boolean = false): LossWords {
            val end = " from ${l.service}"
            val own = if (l.title.endsWith(end)) l.title.removeSuffix(end) else l.title.replace(" in ${l.service} ", " ")
            val title = "${if (elsewhere) l.title else own} ${Format.at(l.happenedAt, now, !l.exact)}"
            val they = if (l.one) "It" else "They"
            val theyAre = if (l.one) "It is" else "They are"
            fun because(detail: String?) = detail.orEmpty().whole
            return when {
                l.bringBack?.state == "running" -> LossWords(title, "$theyAre being brought back.", step = Step.Back, busy = true)
                l.copy?.state == "preparing" -> LossWords(title, "$theyAre being opened again in a copy beside this database.", step = Step.Reopen, busy = true)
                l.copy?.state == "ready" -> {
                    val failed = l.bringBack?.state == "failed"
                    val note = if (failed) "$they could not be brought back: ${because(l.bringBack.detail)}"
                    else listOf("$theyAre open again in a copy beside this database.", because(l.copy.detail)).filter { it.isNotEmpty() }.joinToString(" ")
                    LossWords(title, note, failed, step = Step.Back)
                }
                // Why it cannot be done at all says more than why it did not work the last time.
                !l.problem.isNullOrEmpty() -> LossWords(title, l.detail, problem = l.problem.whole)
                l.copy?.state == "failed" -> LossWords(title, "The copy could not be made: ${because(l.copy.detail)}", failed = true, step = Step.Reopen)
                else -> LossWords(title, l.detail, step = Step.Reopen)
            }
        }
    }
}

/** What needs somebody on a database's own page: what is open there, and was no deploy's doing. */
fun List<DataLoss>.openIn(service: UUID): List<DataLoss> = filter { it.serviceId == service && it.state == "open" && it.quiet != true }

/** What a copy still has that its database misses, whoever looked at it meanwhile. */
fun List<DataLoss>.missing(besides: UUID): DataLoss? = firstOrNull { it.copy?.serviceId == besides && it.copy.state == "ready" && it.endedWhy != "back" }

/** The one that was brought back from a copy, which has done its work with it. */
fun List<DataLoss>.broughtBack(from: UUID): DataLoss? = firstOrNull { it.copy?.serviceId == from && it.endedWhy == "back" }
