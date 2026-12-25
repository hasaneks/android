package build.servera.core.add

/** What a repository is picked for. */
sealed interface AddUse {
    data object App : AddUse
    data object Cron : AddUse
    data class Function(val runtime: AddRuntime) : AddUse
}

/** What a schedule is asked for. */
sealed interface AddJob {
    data class Repo(val code: AddRepoRef) : AddJob
    data class Image(val image: String, val command: String?) : AddJob
    data class Function(val runtime: AddRuntime) : AddJob
    /** Nothing runs: a URL is called (ADR 0118). */
    data class Request(val url: String, val method: String) : AddJob
}

enum class AddGitServer(val label: String) { Gitlab("GitLab"), Gitea("Gitea or Forgejo") }

/** One question, and what was answered before it. */
sealed interface AddStep {
    data object Start : AddStep
    data class Git(val use: AddUse) : AddStep
    data class Apps(val code: AddRepoRef, val apps: List<String>, val use: AddUse) : AddStep
    data class Folder(val code: AddRepoRef, val folders: List<String>, val runtime: AddRuntime) : AddStep
    data class Unread(val code: AddRepoRef, val use: AddUse) : AddStep
    data object Connect : AddStep
    data class Server(val kind: AddGitServer) : AddStep
    data class Token(val kind: AddGitServer, val address: String) : AddStep
    data object Database : AddStep
    data object Template : AddStep
    data object Image : AddStep
    data class Language(val schedule: Boolean) : AddStep
    data class Starter(val runtime: AddRuntime) : AddStep
    data object Cron : AddStep
    data object Url : AddStep
    data class Command(val image: String) : AddStep
    data class When(val job: AddJob) : AddStep
    data object Compose : AddStep
    data object Prompt : AddStep

    /** It begins with writing: on a phone the keyboard comes with it. */
    val isWritten: Boolean get() = this is Token || this is Command || this == Url || this == Prompt
    /** It is about repositories, which can change while someone is away on GitHub. */
    val isGit: Boolean get() = this is Git || this == Cron || this is Unread || this == Connect
}
