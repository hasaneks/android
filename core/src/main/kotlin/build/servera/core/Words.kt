package build.servera.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// How Servera says things, the same in the dashboard, the apps, the command line and the server's own
// sentences: shared/words.json is a copy of the server's internal/words/words.json, and a test fails when what is
// written here differs from it.

/** How something is, in a colour. */
@Serializable
enum class Tone {
    @SerialName("success") Success,
    @SerialName("warning") Warning,
    @SerialName("danger") Danger,
    @SerialName("neutral") Neutral,
    @SerialName("change") Change,
}

/** A state in one word, with its colour, and whether work is under way. */
@Serializable
data class Word(val label: String, val tone: Tone, val busy: Boolean = false)

object Words {
    @Serializable
    private data class File(
        val service: Map<String, Word>, val lastFailed: Word, val lastHeld: Word, val deployment: Map<String, Word>,
        val needs: Map<String, Word>, val rank: Map<String, Word>,
    )

    private val file: File by lazy {
        Json.api.decodeFromString(File.serializer(), Words::class.java.getResourceAsStream("/words.json")!!.use { it.readBytes().decodeToString() })
    }

    /** A service in one word: "Online", "Down", "Asleep". */
    fun service(state: String): Word = file.service[state] ?: Word(state, Tone.Neutral)
    /** A deployment in one word: "Building", "Live", "Failed". */
    fun deployment(status: String): Word = file.deployment[status] ?: Word(status, Tone.Neutral)
    /** Beside the word when the newest deployment failed and an older one still serves. */
    val lastFailed: Word get() = file.lastFailed
    /** The same, when it did not fail but was held back. */
    val lastHeld: Word get() = file.lastHeld
    /** The heading of a group in the list of what needs a person. */
    fun rank(rank: String): Word = file.rank[rank] ?: Word(rank, Tone.Neutral)

    private val notSwitched = Regex("""Not switched: ([\s\S]+?)\.?(?: Visitors still have the version before\.)?""")
    /**
     * What a deployment was held back for (ADR 0105), from the sentence it ended with: "/checkout answers 500
     * on the new version". None for one that ended in any other way.
     */
    fun held(detail: String?): String? = notSwitched.matchEntire(detail.orEmpty())?.groupValues?.get(1)

    private val stop = Regex("""[.:;](\s|$)""")
    /** Why, where there is room for one line: up to the first stop. */
    fun brief(detail: String): String = stop.find(detail)?.let { detail.substring(0, it.range.first) } ?: detail

    /** The state of the one list: "All fine", "2 need you", "Cannot check". */
    fun needs(state: String, count: Int, broken: Boolean): Word {
        if (state != "needs") return file.needs[state]?.takeIf { state == "fine" || state == "unknown" } ?: Word("Cannot check", Tone.Neutral)
        val word = file.needs.getValue(if (count == 1) "one" else "many")
        return Word(word.label.replace("{n}", count.toString()), if (broken) Tone.Danger else Tone.Warning)
    }
}
