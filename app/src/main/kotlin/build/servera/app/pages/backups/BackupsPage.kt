package build.servera.app.pages.backups

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.pages.service.FirstFit
import build.servera.app.pages.service.MoreButton
import build.servera.app.pages.service.begin
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.backups.BackupFact
import build.servera.core.backups.BackupHeadline
import build.servera.core.backups.BackupReason
import build.servera.core.backups.BackupSchedule
import build.servera.core.backups.BackupStep
import build.servera.core.backups.BackupTime
import build.servera.core.backups.BackupTrouble
import build.servera.core.backups.KeptBackup
import build.servera.core.backups.Protection
import build.servera.core.backups.moment
import build.servera.core.backups.scheduled
import build.servera.core.service.Schedule
import build.servera.core.service.aside
import build.servera.core.service.reach
import build.servera.core.service.reason
import build.servera.core.service.schedule
import build.servera.core.service.title
import build.servera.core.words
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Dot
import build.servera.design.Groups
import build.servera.design.Hairline
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.Page
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.RowMenu
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.now
import build.servera.design.type
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Backups of a database: whether the data can be brought back and from when, the backups, and how they are made. */
@Composable
fun BackupsPage(project: ProjectModel, item: CanvasService) = BackupsOf(BackupSubject(project, item))

/** What a page of backups asks over itself. */
sealed interface BackupAsk {
    /** Which backup to go back to. */
    data class Backup(val first: KeptBackup) : BackupAsk
    /** Which moment to go back to: the last before a change, or that of a backup picked in the list. */
    data class Moment(val first: KeptBackup? = null) : BackupAsk
    data class Delete(val backup: KeptBackup) : BackupAsk
    data object Tests : BackupAsk
    data object Load : BackupAsk
    data object Schedule : BackupAsk
    data object RecoveryOff : BackupAsk
}

/** Backups, of a database or of a volume (docs/design/experience.md in the main repository). Trouble says itself first. */
@Composable
fun BackupsOf(shown: BackupSubject) {
    val home = LocalHome.current
    val project = shown.project
    val key = "${shown.item.id} ${shown.volume?.id} ${project.environmentID}"
    val keeper = remember(key) { project.keep("backups $key") { BackupKeeper(shown, home) } }
    val saving = remember(key) { BackupSaving(home) }
    var asking by remember(key) { mutableStateOf<BackupAsk?>(null) }
    val latest by rememberUpdatedState(shown)
    WhileSeen(keeper, keeper.pace) { keeper.run { latest } }
    LaunchedEffect(keeper, shown.item.condition.now) { keeper.loadServer(shown) }
    DisposableEffect(keeper) { keeper.here = true; onDispose { keeper.here = false } }

    val subject = keeper.seen(shown)
    val admin = home.session.administers(project)
    val member = home.session.deploys(project)
    val state = keeper.protection(subject)
    val can = state.reach
    val from = can.from
    val good = can.good
    val says = if (keeper.known) state.headline(keeper.now) else null
    // It can go back to any second, into a new database.
    val beside = from != null && subject.goesToMoments
    val idle = keeper.doing == null
    val restore: (() -> Unit)? = when {
        !admin -> null
        beside -> { { asking = BackupAsk.Moment() } }
        subject.restoresInPlace && good != null -> { { asking = BackupAsk.Backup(good) } }
        else -> null
    }
    // One from before the first moment can only go back over what is there.
    fun reached(b: KeptBackup) = beside && b.createdAt >= from
    val lead = if (says == null || says.busy || !member) null else Protection.firstStep(says.trouble?.id, can, state.rules.scheduled, home.session.isAdmin, restore != null)
    // Known before Restore is pressed: the moments then stand there at once.
    LaunchedEffect(keeper, beside && admin) { if (beside && admin) keeper.loadDeployed() }

    val failure = keeper.failure
    Page {
        if (keeper.list == null && failure != null) PageError(BackupReason.sentence(failure), "The backups could not be read") { keeper.load() }
        else Groups {
            BackupHead(says, if (subject.isVolume) 1 else 2, tests = { asking = BackupAsk.Tests }, lead = lead?.let { { LeadButton(it, subject, keeper, saving, idle, restore) } }, more = if (says == null || !member) null else { {
                MoreButton("backups-menu") {
                    if (restore != null && lead != BackupStep.Restore) MenuItem("Restore…", note = subject.whyNot.takeIf { subject.away != null }, enabled = idle && subject.away == null, onClick = restore)
                    if (lead != BackupStep.Backup) MenuItem("Back Up Now", note = subject.whyNot, enabled = subject.running && !keeper.backingUp && idle) { home.scope.launch { keeper.take() } }
                    if (!subject.isVolume) MenuItem("Test Restores…") { asking = BackupAsk.Tests }
                    if (admin && subject.service.database?.importFromUrl == true) MenuItem("Import Data…", note = subject.whyNot, enabled = subject.running && idle) { asking = BackupAsk.Load }
                }
            } })
            if (!says?.more.isNullOrEmpty()) OtherTroubles(says.more, keeper.now) { asking = BackupAsk.Tests }
            if (keeper.list == null) SkeletonRows(5)
            else BackupList(
                subject, keeper, state, leading = says?.trouble?.id == BackupTrouble.Kind.Backup, admin = admin, busy = !idle || keeper.backingUp,
                restore = { asking = if (reached(it)) BackupAsk.Moment(it) else BackupAsk.Backup(it) },
                whyNot = { if (subject.away == null && (subject.isVolume || reached(it))) null else subject.whyNot },
                delete = { asking = BackupAsk.Delete(it) },
            )
            BackupKeeping(subject, saving, keeper, member) { asking = it }
        }
    }
    Dialog(asking, { asking = null }, when (asking) { is BackupAsk.Moment -> DialogSize.Large; is BackupAsk.Delete, BackupAsk.RecoveryOff -> DialogSize.Small; else -> DialogSize.Medium }) { ask ->
        when (ask) {
            BackupAsk.Tests -> RestoreTestsDialog(keeper, subject.engine, member, possible = state.list.any { it.own && it.good })
            BackupAsk.Load -> ImportDataDialog(subject) { keeper.import(it, subject) }
            is BackupAsk.Backup -> RestoreFromList(subject, state.list, ask.first) { keeper.restore(it, subject) }
            is BackupAsk.Moment -> MomentDialog(subject, can, state.list, ask.first, keeper, beside = { keeper.restore(it, subject) }, over = { keeper.restore(it, subject) })
            is BackupAsk.Delete -> DeleteBackupQuestion(ask.backup, subject, keeper)
            BackupAsk.Schedule -> ScheduleDialog(saving.rules(subject).schedule.orEmpty()) { cron -> home.scope.launch { saving.save(BackupSaving.Field.Schedule, subject) { it.copy(schedule = cron) } } }
            BackupAsk.RecoveryOff -> {
                val dismiss = LocalDismiss.current
                val size = keeper.recovery?.walShipping?.archiveBytes?.takeIf { it > 0 }?.let { " (${Format.bytes(it)})" }.orEmpty()
                QuestionFrame("Turn Off Point-in-Time Recovery?", "Turn Off", "${subject.name} can then only go back to its backups. With the next deploy it restarts, and its log$size is deleted.") {
                    dismiss()
                    saving.save(BackupSaving.Field.Pitr, subject) { it.copy(pitr = false) }
                    keeper.load()
                }
            }
        }
    }
}

/** The one thing to do first. */
@Composable
private fun LeadButton(lead: BackupStep, subject: BackupSubject, keeper: BackupKeeper, saving: BackupSaving, idle: Boolean, restore: (() -> Unit)?) {
    val route = LocalHome.current.route
    when (lead) {
        BackupStep.Daily -> WorkButton("Back Up Every Day", Kind.Primary, enabled = subject.running) {
            val done = saving.save(BackupSaving.Field.Schedule, subject) { it.copy(schedule = BackupSchedule.Daily.cron, retentionDays = if (subject.isVolume) 7 else it.retentionDays) }
            if (done) keeper.take()
        }
        BackupStep.Backup -> WorkButton("Back Up Now", Kind.Primary, enabled = subject.running && !keeper.backingUp && idle) { keeper.take() }
        BackupStep.Base -> WorkButton("Try Again", Kind.Primary, enabled = subject.running && idle) { keeper.take(base = true) }
        BackupStep.Test -> WorkButton(if (keeper.testing) "Testing…" else "Test Again", Kind.Primary, enabled = !keeper.testing) { keeper.test() }
        BackupStep.Copy -> Button("Backup Settings", Kind.Primary) { route.openSettings(SettingsPane.Backups) }
        // Nothing has to be done here, so nothing stands out.
        BackupStep.Restore -> Button("Restore…", enabled = idle && subject.away == null, modifier = Modifier.testTag("restore")) { restore?.invoke() }
    }
}

// What it says first

/**
 * From when the data can be brought back, or what stands in the way of it, with the one thing to do about it;
 * then, in a line, what else is known. On a phone the button comes after the words. `lines`: as many as it most
 * likely says, while it is not known. `trouble`: what is wrong, said beside the title.
 */
@Composable
fun BackupHead(
    says: BackupHeadline?, lines: Int = 2, trouble: Pair<String, Tone>? = null, tests: () -> Unit = {}, lead: (@Composable () -> Unit)? = null, more: (@Composable () -> Unit)? = null,
) {
    val wide = LocalWide.current
    // The menu alone stands beside the words on a phone too.
    val beside = wide || lead == null || more == null
    @Composable fun buttons() = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { lead?.invoke(); more?.invoke() }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { if (says != null) HeadTitle(says, trouble) else Skeleton(if (wide) 320.dp else 240.dp, 20.dp, modifier = Modifier.padding(vertical = 7.dp)) }
            if (beside) buttons()
        }
        if (says != null) HeadDetails(says, tests) else if (lines > 1) Skeleton(176.dp, modifier = Modifier.padding(start = 26.dp, top = 5.dp, bottom = 5.dp))
        if (!beside) Box(Modifier.padding(top = 8.dp)) { buttons() }
    }
}

/** Text so large that a day and its time no longer fit on one line of a phone. */
@Composable
private fun loose(words: String): String = if (largeType) words.replace('\u00a0', ' ') else words

@Composable
private fun HeadTitle(says: BackupHeadline, trouble: Pair<String, Tone>?) = Row(
    Modifier.semantics(mergeDescendants = true) { heading() }.testTag("backups-state"), Arrangement.spacedBy(14.dp),
) {
    Box(Modifier.height(34.dp), Alignment.Center) { Dot(says.tone, says.busy, 12.dp) }
    val aside = (trouble?.first ?: says.aside)?.let { loose(it.replace(' ', '\u00a0')) }
    val beside = type(Step.Lead).toSpanStyle().copy(color = (trouble?.second?.ink ?: Inks.FgMuted).color)
    Text(buildAnnotatedString {
        append(loose(says.title))
        if (aside != null) withStyle(beside) { append("  $aside") }
    }, Step.Heading, Semibold, Inks.Fg, tabular = true)
}

@Composable
private fun HeadDetails(says: BackupHeadline, tests: () -> Unit) {
    if (says.trouble == null && says.facts.isEmpty()) return
    @Composable fun line(fact: BackupFact, lines: Int = Int.MAX_VALUE) = Text(
        loose(fact.text), Step.Body, ink = Inks.FgMuted, lines = lines, modifier = if (fact.id == BackupFact.Kind.Test) Modifier.clickable(null, null, role = Role.Button, onClick = tests) else Modifier,
    )
    @Composable fun stack() = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { for (fact in says.facts) line(fact) }
    Column(Modifier.padding(start = 26.dp), Arrangement.spacedBy(8.dp)) {
        says.trouble?.reason?.let { SelectionContainer { Text(it, Step.Body, ink = Inks.Danger) } }
        if (says.facts.isEmpty()) return@Column
        if (LocalWide.current) FirstFit(Modifier, {
            Row { says.facts.forEachIndexed { i, fact -> if (i > 0) Text(" · ", Step.Body, ink = Inks.FgSubtle, modifier = Modifier.padding(horizontal = 3.dp)); line(fact, 1) } }
        }, { stack() }) else stack()
    }
}

/** Everything else that is wrong, a line each. */
@Composable
private fun OtherTroubles(list: List<BackupTrouble>, now: Instant, tests: () -> Unit) {
    val wide = LocalWide.current
    Pane {
        for (t in list) PaneRow(t.words, lead = { Dot(Tone.Danger) }, note = t.reason.ifEmpty { null }, tone = Tone.Danger, value = if (wide) t.time(now) else null, onClick = if (t.id == BackupTrouble.Kind.Test) tests else null)
    }
}

// The backups

/**
 * The backups, newest first: when, and how big. One that is not simply there says why. `leading`: the top of
 * the page tells the newest one's failure already. `busy`: something else is going on, which the page says
 * itself. `whyNot`: what keeps a backup from being put back now.
 */
@Composable
private fun BackupList(
    subject: BackupSubject, keeper: BackupKeeper, state: Protection, leading: Boolean, admin: Boolean, busy: Boolean,
    restore: (KeptBackup) -> Unit, whyNot: (KeptBackup) -> String?, delete: (KeptBackup) -> Unit,
) {
    val home = LocalHome.current
    val context = LocalContext.current
    val saver = remember(subject.project) { subject.project.keep("backup file") { BackupSaver(subject.project, home) } }
    val place = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { saver.save(it, context) }
    var shown by remember(keeper) { mutableIntStateOf(5) }
    val own = state.list.filter { it.own }
    val newest = own.firstOrNull { !it.running }
    // Told apart only where some of them have a copy elsewhere.
    val copied = own.any { it.offsiteStatus == "uploaded" || it.offsiteStatus == "failed" }
    val menus = admin && own.any { !it.running }
    val early = keeper.early
    if (own.isEmpty() && early == null) return
    Pane {
        if (early != null) BackupLine(early, keeper.now, "Backing up…", tone = Tone.Warning, keepsEnd = menus)
        own.take(shown).forEachIndexed { i, b -> key(b.id) {
            // Its reason is told once: at the top of the page, or by a row above that failed for the same.
            val told = leading && b == newest || b.failed && own.take(i).any { it.failed && BackupReason.of(it.statusDetail) == BackupReason.of(b.statusDetail) }
            val (note, tone) = noteOf(b, copied, told)
            BackupLine(
                b.createdAt, keeper.now, if (b.running) "Backing up…" else if (b.failed) "Failed" else saver.words(b.id) ?: Format.bytes(b.sizeBytes), word = b.triggerWord, note = note, noteTone = tone,
                tone = if (b.running) Tone.Warning else if (b.failed) Tone.Danger else null, keepsEnd = menus && b.running,
                trail = if (!admin || b.running) null else { {
                    RowMenu("More for the backup from ${BackupTime.inSentence(b.createdAt, keeper.now)}") {
                        if (!b.failed) {
                            if (subject.restoresInPlace) whyNot(b).let { why -> MenuItem("Restore…", note = why, enabled = !busy && why == null) { restore(b) } }
                            MenuItem("Download", enabled = !saver.busy) { saver.begin(b) { place.launch(it) } }
                            Hairline(Modifier.padding(vertical = 4.dp))
                        }
                        MenuItem("Delete…", danger = true) { delete(b) }
                    }
                } },
            )
        } }
        if (own.size > shown) ActionRow("Show ${minOf(own.size - shown, 20)} More", Icons.ChevronDown) { shown += 20 }
    }
}

/** What is worth a second line: why it failed, what was not copied whole, and that it is only here. */
private fun noteOf(b: KeptBackup, copied: Boolean, told: Boolean): Pair<String?, Tone?> = when {
    b.failed -> if (told) null to null else BackupReason.of(b.statusDetail) to Tone.Danger
    !b.good -> null to null
    !b.statusDetail.isNullOrEmpty() -> b.statusDetail to Tone.Warning
    copied && (b.offsiteStatus == "none" || b.offsiteStatus == "failed") -> "On this server only" to null
    else -> null to null
}

/** A backup, or a test restore, on one line: when, why it was made if not by itself, and what came of it. `keepsEnd`: its value stands in the column of the others', which end in a menu. */
@Composable
fun BackupLine(
    at: Instant, now: Instant, value: String, word: String? = null, note: String? = null, noteTone: Tone? = null, tone: Tone? = null, keepsEnd: Boolean = false, trail: (@Composable () -> Unit)? = null,
) {
    val large = largeType
    @Composable fun says() = Text(value, Step.Body, ink = tone?.ink ?: Inks.FgMuted, tabular = true, lines = 1)
    @Composable fun moment() = Text(BackupTime.moment(at, now), Step.Body, Medium, Inks.Fg, tabular = true, lines = if (large) 2 else 1)
    Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(start = 20.dp, end = if (trail != null || keepsEnd) 10.dp else 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp), Arrangement.spacedBy(2.dp)) {
            if (word == null) moment() else FirstFit(Modifier, {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { moment(); Text(word, Step.Body, ink = Inks.FgMuted, lines = 1) }
            }, { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { moment(); Text(word, Step.Caption, ink = Inks.FgMuted) } })
            if (large) says()
            if (note != null) SelectionContainer { Text(note, Step.Caption, ink = noteTone?.ink ?: Inks.FgMuted) }
        }
        if (!large) says()
        if (trail != null) trail() else if (keepsEnd) Spacer(Modifier.width(Size.Target))
    }
}

@Composable
private fun DeleteBackupQuestion(backup: KeptBackup, subject: BackupSubject, keeper: BackupKeeper) {
    val dismiss = LocalDismiss.current
    // Where it goes from; the storage of a copy may not be set any more.
    val whence = when {
        backup.offsiteStatus != "uploaded" -> "It cannot be put back."
        keeper.recovery?.offsite == false -> "It goes from this server and cannot be put back. Its copy stays in the storage that was removed."
        else -> "It goes from this server and from the storage elsewhere, and cannot be put back."
    }
    val text = if (backup.failed) "It holds nothing: only its failure is forgotten." else listOfNotNull(whence, losesWith(backup, subject, keeper)).joinToString(" ")
    QuestionFrame("Delete the Backup from ${BackupTime.inSentence(backup.createdAt)}?", "Delete", text) { keeper.delete(backup); dismiss() }
}

/** What is lost with it, beyond the backup itself. */
private fun losesWith(backup: KeptBackup, subject: BackupSubject, keeper: BackupKeeper): String? {
    val rest = keeper.list.orEmpty().filter { it.own && it.good && it.id != backup.id }
    if (rest.isEmpty()) return "No other backup of ${subject.name} is good."
    // MySQL's log is replayed on a backup: without the oldest one, it starts at the next.
    fun ended(b: KeptBackup) = b.finishedAt ?: b.createdAt
    val earliest = keeper.recovery?.takeIf { it.binlog?.enabled == true }?.earliest ?: return null
    if (ended(backup) != earliest) return null
    val next = rest.lastOrNull { ended(it) > earliest } ?: return null
    return "You can then go back to ${BackupTime.inSentence(BackupTime.start(ended(next)))} at the earliest."
}
