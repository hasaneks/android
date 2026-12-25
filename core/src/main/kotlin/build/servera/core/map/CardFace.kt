package build.servera.core.map

import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.Format
import build.servera.core.Word
import build.servera.core.Words
import build.servera.core.primary
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** What a service's card shows, and nothing else: a card whose face stays the same is not drawn again. */
data class CardFace(
    val id: UUID, val name: String, val mark: Mark, val word: Word, val line: Line?,
    /** Nothing runs: it steps back. */
    val off: Boolean,
    val disk: Disk?, val phase: RingPhase?,
    /** The requests it answered in each minute of the last hour. */
    val pulse: List<Double>?,
) {
    data class Line(
        val text: String, val tone: Tone,
        /** The time runs beside it, from this moment on. */
        val since: Instant? = null,
    ) {
        enum class Tone { Work, Done, Danger, Warning, Change, Quiet }
    }

    data class Mark(val kind: String, val template: String?, val icon: String?, val source: String?, val repo: String?, val image: String?)
    data class Disk(val id: UUID, val name: String)

    val trouble: Boolean get() = line?.tone == Line.Tone.Danger || line?.tone == Line.Tone.Warning
    val spoken: String get() = listOfNotNull(name, word.label, line?.text?.takeIf { it != word.label }).joinToString(", ")

    companion object {
        fun of(item: CanvasService, phase: RingPhase?, pulse: List<Double>?): CardFace {
            val state = item.condition
            val source = item.config?.source
            return CardFace(
                id = item.id, name = item.service.name,
                mark = Mark(item.service.kind, item.service.template, item.service.icon, source?.type, source?.repo, source?.image),
                word = state.word,
                line = if (phase == RingPhase.Live) live(item.deployment) else line(item),
                off = !state.word.busy && state.now in setOf("none", "stopped"),
                disk = item.volumes?.firstOrNull()?.let { v -> v.id?.let { Disk(it, v.name ?: "Volume") } },
                phase = phase,
                pulse = if (state.serves) pulse else null,
            )
        }

        /**
         * What the service is doing, what is wrong with it, what a person should see to, what waits for a
         * deploy, how it is reached: the first of these there is. A healthy one without an address says nothing.
         */
        fun line(item: CanvasService): Line? {
            val state = item.condition
            val word = state.word
            if (word.busy) {
                val d = item.next ?: item.deployment
                // "Waiting for Postgres": what holds it up says more than that something does.
                val said = d?.statusDetail
                if (state.doing != "waiting" && said?.startsWith("Waiting for ") == true) return Line(said, Line.Tone.Work)
                // A deploy that waits for its turn or for the checks has nothing to time yet.
                return Line(word.label, Line.Tone.Work, if (state.doing in setOf("building", "deploying", "moving")) d?.let(::began) else null)
            }
            if (state.now == "down") {
                val memory = item.replicas.orEmpty().any { it.oomKilled == true }
                return Line(if (memory) "It ran out of memory" else reason(item.deployment?.statusDetail) ?: word.label, Line.Tone.Danger)
            }
            // The tables are gone whatever became of the last deployment, and whether the server answers or not.
            item.attention?.firstOrNull { it.broken == true }?.let { return Line(it.title, Line.Tone.Danger) }
            if (state.lastFailed == true)
                return Line(reason(item.failed?.statusDetail) ?: upper(Words.lastFailed.label), if (state.lastHeld == true) Line.Tone.Warning else Line.Tone.Danger)
            // Nobody can say whether the rest is still so.
            if (state.now == "unknown") return Line(word.label, Line.Tone.Quiet)
            item.attention?.firstOrNull { it.idea != true }?.let { return Line(it.title, Line.Tone.Warning) }
            if (item.pending > 0) return Line(Format.plural(item.pending, "change"), Line.Tone.Change)
            // One that rests answers, but says why it takes a moment.
            if (!state.serves || state.now == "asleep" || state.now == "idle") return Line(word.label, Line.Tone.Quiet)
            val domains = item.domains.orEmpty()
            return (domains.primary ?: domains.firstOrNull())?.let { Line(it.hostname, Line.Tone.Quiet) }
        }

        /** "Live · 1 min 12 s": said for a moment after a deploy went well. */
        private fun live(deployment: Deployment?): Line {
            val took = deployment?.liveAt?.let { Duration.between(began(deployment), it).toMillis() / 1000.0 } ?: 0.0
            return Line(if (took > 0) "Live · ${Format.duration(took)}" else "Live", Line.Tone.Done)
        }

        /** When the work on a deployment began: with its build, or, where nothing is built, when it was asked for. */
        private fun began(d: Deployment): Instant = d.buildStartedAt ?: d.createdAt

        /** What a failed deployment ends with, as the server puts it, in the words of its page. */
        private val meanings = listOf(
            "^.*\\bout of memory$" to "It ran out of memory",
            "^the (?:request|header \\S+) .*" to "The request cannot be sent",
            "^the disk of the build server (\\S+) is full.*" to "The disk of $1 is full",
            "^(.+?) adds no build server: .*" to "$1 adds no build server",
            "^(.+) did not add a build server within .*" to "$1 did not add a build server",
            "^the build server of (.+) did not connect within .*" to "The build server of $1 did not connect",
            "^there is no build server\\b.*" to "There is no build server",
            "^no build server is online\\b.*" to "No build server is online",
            "^no build server has the processor of (\\S+) .*" to "No build server fits $1",
            "^\\S+ needs an update before it can build.*" to "The build server needs an update first",
            "^(\\S+ does not reach \\S+): .*" to "$1",
            "^copy the image from (\\S+): .*" to "The image could not be copied from $1",
            "^(\\S+): (?:the server is offline|the agent restarted|agent disconnected)$" to "$1 does not answer",
            "^build failed\\b.*" to "The build failed",
            "^railpack could not determine .*" to "Servera cannot tell how to build this app",
            "^railpack\\b.*" to "The build could not be planned",
            "^root directory \"(.+)\" does not exist.*" to "There is no folder $1 in the repository",
            "^the directory to serve, \"(.+)\", does not exist.*" to "There is no folder $1 to serve",
            "^dockerfile \"(.+)\" not found.*" to "There is no $1 in the repository",
            "^cannot access .*" to "The repository cannot be read",
            "^cannot build .*" to "The repository cannot be built",
            "^branch, tag or commit \"(.+)\" not found.*" to "There is no branch, tag or commit $1",
            "^(.+) is now at \\S+, not the commit .*" to "$1 has moved on",
            "^pull image: the registry refused the saved credentials for ([^\\s/,:]+\\.[^\\s/,]+)[/,].*" to "$1 refused the saved password",
            "^pull image: the registry refused the saved credentials\\b.*" to "The registry refused the saved password",
            "^pull image: \\S+ has no build for .*" to "The image does not run on this server's processor",
            "^pull image: there is no image (?:\\S*/)?([^\\s/]+?):?(?:\\s.*)?$" to "There is no $1",
            "^pull image: (.+?) limits how often .*" to "$1 lets no more be pulled for now",
            "^pull image: .*" to "The image cannot be pulled",
            "^pre-deploy command .*" to "The pre-deploy command failed",
            "^resolve variables: .*" to "A variable cannot be resolved",
            "^the service has no source\\b.*" to "There is nothing to deploy yet",
            "^the function has no files yet\\b.*" to "The function has no code yet",
            "^preparing the function failed\\b.*" to "The function could not be prepared",
            "^this server's agent is older than .*" to "Its server needs an update first",
            "^the previous deployment did not stop\\b.*" to "The previous deployment did not stop",
            "^server offline: the (?:server|node) holding this service's volume .*" to "The server its volume is on does not answer",
            "^server offline: .*" to "No server could take it",
            "^container exited with code 0$" to "It finished at once",
            "^container exited .*" to "It stopped while starting",
            "^the container could not start\\b.*" to "The container could not start",
            "^the container crashed .*" to "It keeps stopping while it starts",
            "^(?:not healthy before timeout: )?port (\\d+) .*" to "Nothing answers on port $1",
            "^not healthy before timeout: health check .*:(\\d+): connect: connection refused.*" to "Nothing answers on port $1",
            "^not healthy before timeout: health check (\\S+): .*" to "Nothing answered at $1",
            "^not healthy before timeout: health .*" to "It never passed its health check",
            "^(?:not healthy before timeout|deployment did not become healthy)\\b.*" to "It was not ready in time",
            "^exited with code .*" to "It stopped by itself",
            "^not responding\\b.*" to "It stopped answering its health check",
        ).map { (server, says) -> Regex(server) to says }

        /** Every command is given to a shell, and an image may have none. */
        private val noShell = Regex("""exec:? "?(?:/bin/)?sh"?(?: failed)?: .*(?:no such file|not found)""", RegexOption.IGNORE_CASE)

        /**
         * Why a deployment failed, short enough for a card: the app's own last words, else what happened
         * (web/src/features/project/cardLine.ts).
         */
        fun reason(statusDetail: String?): String? {
            Words.held(statusDetail)?.let { return "Held back: ${it.replaceFirst(" on the new version", "")}" }
            var detail = statusDetail.orEmpty().trim().removePrefix("deployment failed: ")
            val printed = detail.indexOf(PRINTED)
            if (printed >= 0) {
                val what = detail.substring(0, printed)
                val last = detail.substring(printed + PRINTED.length)
                if (noShell.containsMatchIn(last)) return "This image has no shell, so it cannot run a ${if (what.startsWith("pre-deploy")) "pre-deploy" else "start"} command"
                // One that kept running and was never ready did not say why: its last line may be "Listening on :80".
                val words = if (what.startsWith("not healthy") || what.endsWith(" code 0")) "" else firstSentence(last)
                if (words.isNotEmpty()) return words
                detail = what
            }
            if (noShell.containsMatchIn(detail)) return "This image has no shell, so it cannot run a start command"
            val said = firstSentence(detail)
            for ((server, says) in meanings) if (server.containsMatchIn(said)) return server.replace(said, says)
            return said.takeIf { it.isNotEmpty() }?.let(::upper)
        }

        private const val PRINTED = "; it last printed: "
        private fun upper(text: String) = text.replaceFirstChar { it.uppercase() }
        /** Up to the first full stop, as the server cuts it. */
        private fun firstSentence(text: String) = text.trim().substringBefore("\n").substringBefore(". ").trim().removeSuffix(".")
    }
}
