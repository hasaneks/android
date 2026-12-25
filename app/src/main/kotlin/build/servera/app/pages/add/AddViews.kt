package build.servera.app.pages.add

import build.servera.app.pages.add.AddItem.Act
import build.servera.app.pages.add.AddItem.End
import build.servera.app.pages.add.AddItem.Mark
import build.servera.core.Format
import build.servera.core.SettingsPane
import build.servera.core.add.AddChoice
import build.servera.core.add.AddComposeFile
import build.servera.core.add.AddFind
import build.servera.core.add.AddFound
import build.servera.core.add.AddGit
import build.servera.core.add.AddGitServer
import build.servera.core.add.AddJob
import build.servera.core.add.AddMaker
import build.servera.core.add.AddMeaning
import build.servera.core.add.AddProvider
import build.servera.core.add.AddRepo
import build.servera.core.add.AddRepoRef
import build.servera.core.add.AddRequest
import build.servera.core.add.AddRuntime
import build.servera.core.add.AddSchedule
import build.servera.core.add.AddStep
import build.servera.core.add.AddTemplate
import build.servera.core.add.AddUnderstand
import build.servera.core.add.AddUse
import build.servera.core.add.SavedTemplate
import build.servera.design.Icons
import java.text.Collator

// What each step shows under the field, worded as the dashboard words it (web/src/features/add/views).

private val AddModel.typed: String get() = said.trim()

internal fun AddModel.shown(): AddView {
    val view = when (val step = frame.step) {
        AddStep.Start -> start()
        is AddStep.Git -> git(step.use)
        is AddStep.Apps -> apps(step.code, step.apps, step.use)
        is AddStep.Folder -> folder(step.code, step.folders, step.runtime)
        is AddStep.Unread -> unread(step.code, step.use)
        AddStep.Connect -> AddView("Which account?", if (shelf.github.pending) emptyList() else accounts(), waiting = shelf.github.pending)
        is AddStep.Server -> server(step.kind)
        is AddStep.Token -> token(step.kind, step.address)
        AddStep.Database -> database()
        AddStep.Template -> template()
        AddStep.Image -> image()
        is AddStep.Language -> language(step.schedule)
        is AddStep.Starter -> starter(step.runtime)
        AddStep.Cron -> cron()
        AddStep.Url -> url()
        is AddStep.Command -> command(step.image)
        is AddStep.When -> schedule(step.job)
        AddStep.Compose -> composeView()
        AddStep.Prompt -> promptView()
    }
    return if (view.items.isEmpty() && !view.waiting && view.note == null && typed.isNotEmpty()) view.noted(AddView.Note("Nothing here is called “$typed”")) else view
}

// The first question

private fun AddModel.start(): AddView {
    val ask = "Paste a link, or say what you need"
    if (typed.isEmpty()) return AddView(ask, AddChoice.entries.filter(::offers).flatMap { choices(it, logos = true) })
    val found = if (ready) find(said) else emptyList()
    val certain = AddFind.isCertain(said, found.firstOrNull())
    if (!ready || repos.pending && patient && !certain) return AddView(ask, waiting = true)
    val items = found.take(30).flatMap(::items)
    val problem = this.problem
    if (problem != null && !certain) return AddView(ask, listOf(again { readAll() }) + items, note = AddView.Note(problem, bad = true))
    return AddView(ask, items)
}

/** An older installation plans no folder and moves nothing from Dokploy, which only its administrator does. */
private fun AddModel.offers(choice: AddChoice) = when (choice) {
    AddChoice.Folder -> home.model.plansFolders == true
    AddChoice.Dokploy -> admin && home.model.movesDokploy == true
    else -> true
}

/** The phone chooses a folder and a file each in its own way, so what is one file has a row of its own. */
private fun AddModel.choices(choice: AddChoice, logos: Boolean = false, hint: String? = null): List<AddItem> =
    if (choice != AddChoice.Folder) listOf(choice(choice, logos, hint))
    else listOf(choice(choice, false, null), AddItem("archive", Mark.Drawn(Icons.Archive), name = "Archive", hint = ".zip, .tar.gz or a page’s .html", act = Act.Now { choosing = AddModel.Choosing.Archive }))

private fun AddModel.choice(choice: AddChoice, logos: Boolean, hint: String?): AddItem {
    val act = when (choice) {
        AddChoice.Git -> Act.Now { go(AddStep.Git(AddUse.App)) }
        AddChoice.Folder -> Act.Now { choosing = AddModel.Choosing.Folder }
        AddChoice.Database -> Act.Now { go(AddStep.Database) }
        AddChoice.Template -> Act.Now { go(AddStep.Template) }
        AddChoice.Image -> Act.Now { go(AddStep.Image) }
        AddChoice.Function -> Act.Now { go(AddStep.Language(schedule = false)) }
        AddChoice.Cron -> Act.Now { go(AddStep.Cron) }
        AddChoice.Bucket -> Act.Work { make { bucket() } }
        AddChoice.Compose -> Act.Now { go(AddStep.Compose) }
        AddChoice.Railway -> Act.Now { railway() }
        // The dashboard has its steps.
        AddChoice.Dokploy -> Act.Open(home.installation.dashboardURL.trimEnd('/') + "/import/dokploy")
        AddChoice.Empty -> if (atHome) Act.Now { naming = true } else Act.Work { make { empty() } }
        AddChoice.Prompt -> Act.Now { go(AddStep.Prompt) }
    }
    return AddItem(
        choice.raw, Mark.Choice(choice), name = choice.name(atHome), hint = hint ?: if (choice == AddChoice.Prompt) "Claude Code, Cursor, Codex…" else null,
        end = if (logos) End.Logos(choice) else null, act = act,
    )
}

private fun AddModel.items(found: AddFound): List<AddItem> = when (found) {
    is AddFound.Choice -> if (!offers(found.choice)) emptyList()
        else choices(found.choice, hint = if (found.choice == AddChoice.Cron) AddSchedule.read(said)?.let { if (it.utc) "${it.name} UTC" else it.name } else null)
    is AddFound.Repo -> listOf(AddItem(
        "repo:${found.ref.repo}", Mark.Provider(found.known?.host ?: AddGit.provider(found.ref.repo)), "Deploy", AddGit.label(found.ref.repo), hint = within(found.ref),
        end = found.known?.pushedAt?.let { End.Said(Format.ago(it)) }, ahead = { peek(found.ref, found.known) }, act = Act.Work { pick(found.ref, found.known, AddUse.App) },
    ))
    is AddFound.Image -> listOf(AddItem("image:${found.image}", Mark.Image(found.image), "Run", found.image, act = Act.Work { make { image(found.image) } }))
    is AddFound.Compose -> composed(AddComposeFile(found.content, found.url, project?.id), found.image)
    is AddFound.Database -> listOf(AddItem(
        "database:${found.database.key}:${found.version.orEmpty()}", Mark.Database(found.database), "Create", listOfNotNull(found.database.name, found.version).joinToString(" "),
        act = Act.Work { make { database(found.database, found.version) } },
    ))
    is AddFound.Template -> listOf(AddItem(
        "template:${found.template.key}", Mark.Template(found.template.icon), "Deploy", found.template.name, hint = inShort(found.template), delete = deletes(found.template), act = use(found.template),
    ))
    is AddFound.Function -> listOf(AddItem("function:${found.runtime.key}", Mark.Choice(AddChoice.Function), "Write a", "${found.runtime.name} Function", act = Act.Now { go(AddStep.Starter(found.runtime)) }))
    AddFound.Prompt -> listOf(prompt())
}

/** The folder and the branch an address names. */
private fun within(ref: AddRepoRef): String? = listOfNotNull(ref.rootDir, ref.branch).joinToString(", ").ifEmpty { null }

// Repositories

private fun AddModel.git(use: AddUse): AddView {
    val list = repos.data.orEmpty()
    val ask = if (list.isNotEmpty() || repos.pending) "Search, or paste a link" else "Paste a repository’s link"
    val linked = links(use)
    if (linked.isNotEmpty()) return AddView(ask, linked)
    if (repos.pending) return AddView(ask, waiting = true)
    repos.error?.let { return AddView(ask, listOf(again { readRepos() }), note = AddView.Note(it, bad = true)) }

    val ways = if (typed.isEmpty()) accounts() else emptyList()
    if (list.isEmpty()) {
        if (typed.isNotEmpty()) return AddView(ask, note = AddView.Note("This is no link to a repository"))
        if (admin && shelf.github.pending) return AddView(ask, waiting = true)
        return AddView(ask, ways, note = if (ways.isEmpty()) AddView.Note("No Git account is connected yet. An administrator connects one in Settings.") else null)
    }
    val found = AddFind.repos(list, said)
    val more = AddItem("connect", Mark.Drawn(Icons.Link2), name = "Connect Another Account…", act = Act.Now { go(AddStep.Connect) })
    return AddView(ask, found.map { item(it, use) } + if (ways.isEmpty()) emptyList() else listOf(more), note = if (found.isEmpty()) AddView.Note("None of your repositories is called “$typed”") else null)
}

private fun again(read: suspend () -> Unit) = AddItem("again", name = "Try Again", act = Act.Work(read))

private fun AddModel.item(r: AddRepo, use: AddUse): AddItem {
    val ref = AddRepoRef(r.source)
    val slash = r.fullName.lastIndexOf('/') + 1
    return AddItem(
        "repo:${r.source}", Mark.Provider(r.host), name = r.fullName.drop(slash), of = r.fullName.take(slash), end = r.pushedAt?.let { End.Said(Format.ago(it)) },
        ahead = { peek(ref, r) }, act = Act.Work { pick(ref, r, use) },
    )
}

/** The repositories an address or owner/name can mean: what is typed as "acme/shop" may also be the beginning of a name. */
private fun AddModel.links(use: AddUse): List<AddItem> {
    val list = repos.data.orEmpty()
    return AddUnderstand.read(said).filterIsInstance<AddMeaning.Repo>().mapNotNull { (ref) ->
        val known = AddFind.known(list, ref.repo)
        if (":" !in said && known == null && AddFind.repos(list, said).isNotEmpty()) null
        else AddItem(
            "repo:${ref.repo}", Mark.Provider(AddGit.provider(ref.repo)), if (use == AddUse.App) "Deploy" else null, AddGit.label(ref.repo), hint = within(ref),
            ahead = { peek(ref, known) }, act = Act.Work { pick(ref, known, use) },
        )
    }
}

private const val WHOLE = "The Whole Repository"

private fun AddModel.apps(repo: AddRepoRef, apps: List<String>, use: AddUse): AddView {
    val label = AddGit.label(repo.repo)
    val typed = typed.trim('/')
    val shown = apps.filter { typed.isEmpty() || it.ifEmpty { label }.contains(typed, ignoreCase = true) }
    fun one(folder: String) = AddItem("app:$folder", name = folder.ifEmpty { WHOLE }, act = Act.Work { begin(repo.copy(rootDir = folder.ifEmpty { null }), use) })
    return AddView("Which app of $label?", buildList {
        if (typed.isEmpty() && use == AddUse.App) add(AddItem("all", name = "All ${apps.size} Apps", act = Act.Work { make { apps(repo, apps) } }))
        shown.mapTo(this, ::one)
        if (typed.isEmpty()) { if ("" !in apps) add(one("")) } else if (shown.isEmpty()) add(one(typed))
    })
}

private fun AddModel.folder(repo: AddRepoRef, folders: List<String>, runtime: AddRuntime): AddView {
    val typed = typed.trim('/')
    val shown = folders.filter { typed.isEmpty() || it.contains(typed, ignoreCase = true) }
    return AddView("Which folder has ${runtime.entry ?: "the code"}?", (if (shown.isEmpty() && typed.isNotEmpty()) listOf(typed) else shown).map { folder ->
        AddItem("folder:$folder", name = folder.ifEmpty { WHOLE }, act = Act.Work { make { function(runtime, repo.copy(rootDir = folder.ifEmpty { null })) } })
    })
}

/** A repository nobody here can read: it is another account's, or it is not there. */
private fun AddModel.unread(repo: AddRepoRef, use: AddUse): AddView {
    if (typed.isNotEmpty()) return git(use)
    val provider = AddGit.provider(repo.repo)
    return AddView("Paste another link", listOfNotNull(
        if (admin) AddItem("connect", Mark.Provider(provider), name = if (provider == AddProvider.Git) "Connect Its Account…" else "Connect ${provider.label}…", act = Act.Now { go(AddStep.Connect) }) else null,
        AddItem("anyway", Mark.Drawn(Icons.Link2), name = "Deploy It Anyway", act = Act.Work { begin(repo, use) }),
    ), note = AddView.Note("${AddGit.label(repo.repo)} is private, or it does not exist"))
}

// Connecting an account

/** The ways to a repository that is not public, for who may connect them: accounts are the installation's. */
private fun AddModel.accounts(): List<AddItem> = if (!admin) emptyList() else listOfNotNull(
    github(),
    AddItem("gitlab", Mark.Provider(AddProvider.Gitlab), "Connect", "GitLab…", act = Act.Now { go(AddStep.Server(AddGitServer.Gitlab)) }),
    AddItem("gitea", Mark.Provider(AddProvider.Gitea), "Connect", "Gitea or Forgejo…", act = Act.Now { go(AddStep.Server(AddGitServer.Gitea)) }),
)

private fun AddModel.github(): AddItem? {
    val mark = Mark.Provider(AddProvider.Github)
    val github = shelf.github.data
    if (github?.configured != true) return AddItem("github", mark, "Connect", "GitHub", leaves = true, act = Act.Now { connectGitHub() })
    val app = github.app ?: return null
    val install = Act.Work { installGitHub() }
    if (github.installations.isNullOrEmpty()) return AddItem("install", mark, name = "Choose Repositories on GitHub", leaves = true, act = install)
    val mine = github.workspaces?.firstOrNull { it.id == workspace?.id }
    if (mine != null && mine.accounts.isNullOrEmpty())
        return AddItem("sources", Mark.Drawn(Icons.Settings2), name = "Choose the Accounts of ${workspace?.name ?: "This Workspace"}…", act = Act.Now { leave(SettingsPane.Sources) })
    // GitHub installs a private app only on the account that owns it.
    val url = app.advancedUrl
    if (app.public != true && url != null) return AddItem("install", mark, "Connect", "Another GitHub Account", hint = "Make the app public on GitHub first", act = Act.Open(url))
    return AddItem("install", mark, "Connect", "Another GitHub Account", leaves = true, act = install)
}

private val anAddress = Regex("""^https?://[\w.-]+(?::\d+)?(?:/[\w./-]*)?$""", RegexOption.IGNORE_CASE)
private val scheme = Regex("^https?://", RegexOption.IGNORE_CASE)

private fun AddModel.server(kind: AddGitServer): AddView {
    val gitlab = kind == AddGitServer.Gitlab
    val typed = typed.trimEnd('/')
    val address = if (scheme.containsMatchIn(typed)) typed else "https://" + typed.ifEmpty { if (gitlab) "gitlab.com" else "codeberg.org" }
    val fits = anAddress.matches(address) && ("." in address || "localhost" in address)
    val provider = if (typed.isEmpty()) (if (gitlab) AddProvider.Gitlab else AddProvider.Forgejo) else AddGit.provider("$address/a/b")
    return AddView(
        if (gitlab) "The address of your GitLab" else "The address of your Gitea or Forgejo",
        if (fits) listOf(AddItem(address, Mark.Provider(provider), name = address.replace("https://", ""), act = Act.Now { go(AddStep.Token(kind, address)) })) else emptyList(),
        note = if (fits) null else AddView.Note("This is no address"),
    )
}

private fun AddModel.token(kind: AddGitServer, address: String): AddView {
    val gitlab = kind == AddGitServer.Gitlab
    val host = scheme.replace(address, "")
    val mark = Mark.Provider(if (gitlab) AddProvider.Gitlab else AddGit.provider("$address/a/b"))
    val page = if (gitlab) "/-/user_settings/personal_access_tokens?name=Servera&scopes=api,read_repository" else "/user/settings/applications"
    val token = typed
    val item = if (token.isNotEmpty()) AddItem("connect", mark, "Connect", host, act = Act.Work { connect(kind, address, token) })
        // GitLab's page opens with what the token must allow filled in; the others' is said.
        else AddItem("token", mark, name = "Make One on $host", hint = if (gitlab) null else "repository: read and write, user: read", act = Act.Open(address + page))
    return AddView(
        "An access token of $host", listOf(item),
        note = if (address.startsWith("http:")) AddView.Note("Without HTTPS the token travels unprotected: only for a server on your own network") else null, secret = true,
    )
}

// Databases, templates, images

/** The rows of something the server lists; when it could not be read, or none fits, why. */
private fun AddModel.listed(ask: String, items: List<AddItem>, templates: List<AddTemplate>? = null): AddView {
    if (items.isNotEmpty()) return AddView(ask, items, templates = templates)
    if (!ready) return AddView(ask, waiting = true, templates = templates)
    problem?.let { return AddView(ask, listOf(again { readAll() }), note = AddView.Note(it, bad = true)) }
    return AddView(ask, note = AddView.Note("Nothing here is called “$typed”"), templates = templates)
}

private val tag = Regex(""":(\d[\d.]*)""")

private fun AddModel.database(): AddView {
    val named = typed.isNotEmpty()
    return listed("Which database?", AddFind.databases(shelf.databases.data.orEmpty(), said).map { (database, version) ->
        val newest = version ?: tag.find(database.image.orEmpty())?.groupValues?.get(1)
        AddItem(
            "database:${database.key}:${version.orEmpty()}", Mark.Database(database), name = if (named) listOfNotNull(database.name, version).joinToString(" ") else database.name,
            // Licences that ask something of who runs the database for others.
            hint = database.license?.takeIf { it.startsWith("AGPL") || it.startsWith("SSPL") },
            end = if (named) null else newest?.let { End.Said(it) }, act = Act.Work { make { database(database, version) } },
        )
    })
}

/** What the most people look for comes first; a new category stands at the end until it is given a place. */
private val categories = listOf(SavedTemplate.CATEGORY, "Publishing", "Automation", "Analytics", "Communication", "Productivity", "AI", "Content", "Developer tools", "Monitoring", "Security", "Business", "Marketing", "Design", "Finance", "Media")
private val byCategory = compareBy<AddTemplate> { t -> categories.indexOf(t.category).let { if (it < 0) Int.MAX_VALUE else it } }.thenBy { it.category }.thenBy(Collator.getInstance()) { it.name }

private fun AddModel.template(): AddView {
    val ask = "Which app?"
    val all = shelf.templates(workspace?.id)
    // What the workspace saved stands first: nothing is offered in its place while it is on its way.
    if (!ready) return AddView(ask, waiting = true, templates = all)
    val named = typed.isNotEmpty()
    val found = if (named) AddFind.templates(all, said) else all.sortedWith(byCategory)
    val items = found.mapIndexed { i, t ->
        AddItem(
            t.key, Mark.Template(t.icon), name = t.name, small = inShort(t), heading = if (!named && (i == 0 || found[i - 1].category != t.category)) t.category else null,
            delete = deletes(t), act = use(t),
        )
    }
    // Some of them may have been read, and the workspace's own not. Go still takes what was looked for.
    val problem = this.problem
    if (problem != null && items.isNotEmpty()) {
        val again = listOf(again { readAll() })
        return AddView(ask, if (named) items + again else again + items, note = AddView.Note(problem, bad = true), templates = found)
    }
    return listed(ask, items, templates = found)
}

private fun inShort(t: AddTemplate) = t.saved?.about ?: AddFind.inShort(t)
private fun AddModel.deletes(t: AddTemplate): (() -> Unit)? = t.saved?.takeIf { keepsTemplates }?.let { { deleting = it } }

/** One the workspace saved asks first for the values it was saved without. */
private fun AddModel.use(t: AddTemplate): Act {
    val saved = t.saved ?: return Act.Work { make { template(t) } }
    return if (saved.asks.isEmpty()) Act.Work { make(saved.name) { saved(saved) } } else Act.Now { asking = saved }
}

private fun AddModel.image(): AddView {
    val ask = "An image’s name, such as nginx:1.27"
    fun run(image: String, hint: String? = null, verb: String? = null) = AddItem("image:$image", Mark.Image(image), verb, image, hint = hint, act = Act.Work { make { image(image) } })
    // Images that run without a setting: for a first try, and to show what is asked for.
    if (typed.isEmpty()) return AddView(ask, listOf(run("nginx", "Web server"), run("rabbitmq", "Message queue"), run("memcached", "Cache"), run("adminer", "Database browser")))
    val command = AddUnderstand.read(said).firstOrNull() as? AddMeaning.Compose
    if (command?.image != null) return AddView(ask, composed(AddComposeFile(command.content, command.url, project?.id), command.image))
    val image = AddUnderstand.readImage(said) ?: return AddView(ask, note = AddView.Note("This is no name of an image"))
    return AddView(ask, listOf(run(image, verb = "Run")))
}

// Functions and schedules

private val typescript = setOf("bun", "node", "deno")

private fun AddModel.language(schedule: Boolean): AddView {
    val sought = typed.lowercase()
    val fitting = shelf.runtimes.data.orEmpty().filter { sought.isEmpty() || sought in "${it.name} ${if (it.key in typescript) "typescript javascript" else ""}".lowercase() }
    return listed("Which language?", fitting.map { runtime ->
        AddItem(
            runtime.key, name = runtime.name, hint = if (runtime.key in typescript) "TypeScript" else null, end = runtime.version?.let { End.Said(it.substringBefore('-')) },
            act = Act.Now { go(if (schedule) AddStep.When(AddJob.Function(runtime)) else AddStep.Starter(runtime)) },
        )
    })
}

private fun AddModel.starter(runtime: AddRuntime): AddView = AddView("What should it do?", listOf(
    AddItem("http", Mark.Drawn(Icons.Globe), name = "HTTP API", act = Act.Work { make { function(runtime, AddMaker.Starter.Http) } }),
    AddItem("webhook", Mark.Drawn(Icons.Webhook), name = "Webhook Receiver", act = Act.Work { make { function(runtime, AddMaker.Starter.Webhook) } }),
    AddItem("cron", Mark.Drawn(Icons.Clock), name = "Cron Job…", act = Act.Now { go(AddStep.When(AddJob.Function(runtime))) }),
    AddItem("repo", Mark.Drawn(Icons.GitBranch), name = "From a Repository…", act = Act.Now { go(AddStep.Git(AddUse.Function(runtime))) }),
).filter { typed.isEmpty() || it.name.contains(typed, ignoreCase = true) })

private fun AddModel.cron(): AddView {
    val list = repos.data.orEmpty()
    val found = AddFind.repos(list, said)
    // Any address of two words could be a repository's; one on a known host is.
    val links = links(AddUse.Cron)
    val call = if (AddRequest.saysItself(said)) AddRequest.read(said) else null
    val known = AddGit.provider(typed) != AddProvider.Git
    return AddView("What should run? Repository, image or URL", buildList {
        if (typed.isEmpty()) add(AddItem("function", Mark.Choice(AddChoice.Function), name = "A New Function…", act = Act.Now { go(AddStep.Language(schedule = true)) }))
        if (typed.isEmpty()) add(AddItem("url", Mark.Drawn(Icons.Globe), name = "A Request to a URL…", act = Act.Now { go(AddStep.Url) }))
        if (known) addAll(links)
        if (call != null) add(request(call))
        if (!known) addAll(links)
        // One word is a repository before it is an image.
        val image = AddUnderstand.readImage(said)
        if (image != null && (AddUnderstand.isImage(image) || found.isEmpty() && !repos.pending)) add(AddItem("image:$image", Mark.Image(image), name = image, act = Act.Now { go(AddStep.Command(image)) }))
        found.mapTo(this) { item(it, AddUse.Cron) }
        if (typed.isEmpty() && !repos.pending && list.isEmpty()) add(AddItem("git", Mark.Choice(AddChoice.Git), name = "A Git Repository…", act = Act.Now { go(AddStep.Git(AddUse.Cron)) }))
    }, waiting = repos.pending, call = call != null)
}

private fun AddModel.url(): AddView {
    val url = AddRequest.read(said)
    val note = if (url != null || typed.isEmpty()) null else AddView.Note("Write a whole address: https://api.example.com/jobs")
    return AddView("Which URL?", listOfNotNull(url?.let { request(it) }), note = note, call = true)
}

private fun AddModel.request(url: String) = AddItem("request", Mark.Drawn(Icons.Globe), "Call", url, act = Act.Now { go(AddStep.When(AddJob.Request(url, method))) })

/** An image that does one thing has it as its own command; most need to be told. */
private fun AddModel.command(image: String): AddView {
    val command = typed.ifEmpty { null }
    return AddView("Which command?", listOf(
        AddItem("command", Mark.Image(image), if (command == null) null else "Run", command ?: "The Image’s Own Command", act = Act.Now { go(AddStep.When(AddJob.Image(image, command))) }),
    ))
}

/**
 * What is said in words is meant by the person's own clock; what is written for cron is UTC, as the server runs
 * it. A schedule that was said at the very beginning is offered first.
 */
private fun AddModel.schedule(job: AddJob): AddView {
    val read = AddSchedule.read(if (typed.isEmpty()) trail[0].text else said)
    val schedules = listOfNotNull(read) + if (typed.isEmpty()) AddSchedule.presets().filter { it.cron != read?.cron } else emptyList()
    return AddView(
        "When? For example, weekdays at 8", schedules.map { s -> AddItem(s.cron, name = s.name, hint = s.hint(), act = Act.Work { make { job(job, s.cron) } }) },
        note = if (schedules.isEmpty()) AddView.Note("Say it as “every 10 minutes”, “mondays at 9” or in cron’s own five fields") else null,
    )
}

// Compose

private fun AddModel.composeView(): AddView {
    val ask = "Paste the file, or its link"
    if (typed.isEmpty()) return AddView(ask, listOf(
        AddItem("choose", Mark.Drawn(Icons.FileUp), name = "Choose a File…", act = Act.Now { choosing = AddModel.Choosing.ComposeFile }),
        AddItem("write", Mark.Drawn(Icons.FilePen), name = "Write One…", act = Act.Now { openCompose() }),
    ))
    val meant = AddUnderstand.read(said).firstNotNullOfOrNull { it as? AddMeaning.Compose } ?: return AddView(ask, note = AddView.Note("This is no Compose file, and no link to one"))
    return AddView(ask, composed(AddComposeFile(meant.content, meant.url, project?.id), meant.image))
}

/** What a file makes, or the command that `runs` an image, and the way to look it over first. */
private fun AddModel.composed(file: AddComposeFile, image: String?): List<AddItem> {
    val mark = image?.let { Mark.Image(it) } ?: Mark.Choice(AddChoice.Compose)
    val read = compose?.takeIf { it.first == file }?.second
    val content = file.content
    if (read?.error != null) return listOf(
        if (!read.unanswered && content != null) AddItem("compose", mark, name = "Correct the Compose File…", problem = read.error, act = Act.Now { openCompose(content) })
        else AddItem("compose", mark, name = "Try Again", problem = read.error, act = Act.Now { readCompose(again = true) }),
    )
    val plan = read?.data?.plan
    val looks = plan?.needsALook == true
    val what = image ?: plan?.let { "${it.services.size} ${if (it.services.size == 1) "Service" else "Services"}" } ?: "a Compose File"
    val whole = AddItem(
        "compose", mark, if (image == null) "Import" else "Run", what + if (looks) "…" else "", hint = if (image == null) plan?.services?.joinToString(", ") { it.name } else null,
        act = Act.Work { importCompose(file) },
    )
    val known = read?.data?.content ?: content
    return if (known == null || looks) listOf(whole) else listOf(whole, AddItem("look", Mark.Drawn(Icons.File), name = "Look It Over First…", act = Act.Now { openCompose(known) }))
}

// An agent

private fun AddModel.promptView() = AddView("What should your agent build?", listOf(
    prompt(if (typed.isEmpty()) "Copy a Prompt for Existing Code" else null),
    AddItem("agents", Mark.Drawn(Icons.ArrowRight), name = "Set Up an Agent", act = Act.Now { leave(SettingsPane.Agents) }),
), agent = true)

/** The one row that hands the work over; once it was pressed it says what to do with it. */
private fun AddModel.prompt(name: String? = null): AddItem {
    val wish = said
    return AddItem(
        "prompt", if (copied) Mark.Done else Mark.Drawn(Icons.Bot), name = if (copied) "Copied" else name ?: "Copy a Prompt for Your Agent", hint = if (copied) "Paste it into your agent" else null,
        act = Act.Now { copyPrompt(wish) },
    )
}
