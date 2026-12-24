package build.servera.core.push


import build.servera.core.Word
import build.servera.core.Words

/** How a phase of a deploy reads: the words of the toast, the card and the notification. */
data class DeployPhase(val name: String) {
    /** The installation stopped it before it went live (ADR 0105); no status of its own. */
    val held: Boolean get() = name == "held"
    val word: Word get() = if (held) Words.lastHeld else Words.deployment(name)
    val working: Boolean get() = word.busy
    val live: Boolean get() = name == "active"
    val failed: Boolean get() = name == "failed" || name == "crashed"

    /** "api is deploying", "api is live", "api failed", "api was held back". */
    fun sentence(service: String) = "$service $said"

    /** What the sentence says of the service: "is deploying". */
    val said: String
        get() = when {
            working -> "is deploying"
            live -> "is live"
            name == "failed" -> "failed"
            held -> "was held back"
            name == "crashed" -> "is down"
            name == "removed" -> "is stopped"
            else -> "was not deployed"
        }

    /** The word under the sentence, while it says something the sentence does not. */
    val note: String? get() = if (live || failed || held || name == "deploying" || name == "removed") null else word.label

    /** How much of the way is done. One that did not make it stops short. */
    val share: Double
        get() = when (name) {
            "waiting", "queued", "moving" -> 0.08
            "building" -> 0.4
            "deploying", "held" -> 0.8
            "active" -> 1.0
            else -> 0.6
        }
}
