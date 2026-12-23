package build.servera.core.map

import build.servera.core.CanvasService
import build.servera.core.DeploymentStatus
import build.servera.core.Words
import java.util.UUID

/**
 * A deploy as its card shows it: while it is at work, and for a moment after, so its end is seen. `lasts`:
 * how long an end stays, in milliseconds: the words and the check of a good one, the light of one that
 * failed or was held back, and its way out.
 */
enum class RingPhase(val lasts: Long) { Work(Long.MAX_VALUE), Live(6000), Held(4800), Failed(4800), Gone(320) }

/** Where the deploy of one service has come to. */
data class DeployMoment(val deployment: UUID, val phase: RingPhase) {
    /** What follows once it has been seen long enough. */
    val after: DeployMoment? get() = if (phase == RingPhase.Live) copy(phase = RingPhase.Gone) else null

    companion object {
        /** From one reading of the server to the next. `seen`: an end that comes while nobody looks waits until somebody does. */
        fun next(was: DeployMoment?, item: CanvasService, seen: Boolean): DeployMoment? {
            atWork(item)?.let { return DeployMoment(it, RingPhase.Work) }
            if (was == null) return null
            if (was.phase == RingPhase.Work && seen) return was.copy(phase = outcome(item, was.deployment))
            // It went live and broke at once: that is what there is to say.
            if (was.phase == RingPhase.Live && CardFace.line(item)?.tone == CardFace.Line.Tone.Danger) return was.copy(phase = RingPhase.Gone)
            return was
        }

        /** The deployment that is being worked on. One that waits for the checks stands still, so it is none. */
        private fun atWork(item: CanvasService): UUID? = item.condition.doing?.takeIf { it != "waiting" }?.let { (item.next ?: item.deployment)?.id }

        /** What a deploy came to; gone when it was cancelled, or another took its place. */
        private fun outcome(item: CanvasService, deployment: UUID): RingPhase {
            item.failed?.takeIf { it.id == deployment }?.let { return if (Words.held(it.statusDetail) == null) RingPhase.Failed else RingPhase.Held }
            return when (item.deployment?.takeIf { it.id == deployment }?.status) {
                DeploymentStatus.Active -> RingPhase.Live
                DeploymentStatus.Failed, DeploymentStatus.Crashed -> RingPhase.Failed
                else -> RingPhase.Gone
            }
        }
    }
}
