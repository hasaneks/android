# How the app is built

The Android app is the iPhone app (servera-build/ios) in Kotlin, page for page: the same words, the same
order, the same calls. What a page does is read there; how Android does it is written here.

## Modules

| Module | What | Rule |
| --- | --- | --- |
| `:core` | The API client, models, places, words, demo, and every rule that can be said without a screen | Pure Kotlin/JVM. Everything that decides something lives here and has a test. |
| `:design` | Tokens, icons, marks, buttons, rows, fields, dialogs, charts | Knows no page. `*.generated.kt` come from `scripts/sync-design.py`. |
| `:app` | The frame, the pages, what the phone does | A package to each page: `pages/<name>`. |

`:core` keeps its larger subjects in packages of their own (`build.servera.core.logs`, `.variables`, …).

## State

State holders are plain classes with Compose's snapshot state (`var x by mutableStateOf(…)`), as the iOS app's
`@Observable` classes are; pages read them directly. They run on the main thread. `InstallationHome`
(`LocalHome.current`) holds what all pages of an installation share and outlasts the activity:

- `client: APIClient` – `get<T>(path, query)`, `call<T>(method, path[, body], query)`, `send(method, path[, body])`,
  `post/put/delete(path)`, `raw`, `ask`, `changeConfig(service, query) { config -> … }`, `upload`, `data(address)`, and
  `events(path, query, onOpen): Flow<ServerEvent>`. A path starts after `/api/v1`. Refusals are `APIError(status, message)`;
  `error.words` / `error.said` say one. `attempt { }` gives null instead of throwing.
- `session` – who it is: `user`, `workspace`, `role`, `isAdmin`, `reads/deploys/administers/owns(project)`, `baseDomain`, `door`.
- `model: InstallationModel` – `projects`, `needs`, `version`, `open(id): ProjectModel`, `wayBack()`, `deleting(id) { }`,
  `sayDeleted(…)`, `plansFolders`.
- `live: LiveChanges` – `wait(seconds, project)`: the pause in every reading loop.
- `route: Route` – `go { it.copy(…) }`, `settle { }`, `openProject/openService/openVolume/openDeployment/openSettings/openServer/
  openLogs/openTerminal`, `farther()`, `show(FullPage)`, `add(start)`, `asking`, `dialog`, `names[id] = "…"`, `escape`, `work(name) { }`.
- `toasts` – `show(text, tone, action, perform)`, `fail(error)`.
- `scope` – work that must go on when its page is gone; it ends when another installation shows. `saving` – work that changes
  something: it goes on then too, until the installation is forgotten or paired again. Buttons work in it (`LocalWork`). `keep(name) { }` – a thing kept for the visit.

`ProjectModel` has `project, environments, environment, services, connections, query (the environment, for calls), load(),
item(id), show(started, service), changed, undeployed, edited, moving…` and `keep(name) { }`.

A page reads where it is from `LocalPlace.current`, never `route.place`: on its way out it keeps the place it had. What a
page holds for as long as it shows is a `remember`ed holder; what must live through a turned screen or a visit
elsewhere goes into `project.keep("…") { }`.

Reading loops run with `WhileSeen(key) { while (true) { load(); live.wait(15, project.id) } }`: they stop with the app in the background.
`catch (e: Exception)` is always preceded by `catch (e: CancellationException) { throw e }`.

## Drawing

Material's own components are not used in pages: everything comes from `:design`.

- Words: `Text(text, Step.Body, Medium, Inks.FgMuted, modifier, mono=, tabular=, lines=, header=)`. Steps: Micro, Caption, Body, Lead, Subtitle, Title, Display.
- Inks: `Inks.Fg/FgMuted/FgSubtle/Surface2/Border/Accent/Success/Warning/Danger…`, `.color` in a composable; `Tone.ink`, `Tone.dot`.
- Pages: `Page(PageWidth.Column) { }` scrolls and keeps clear of the bar and the pill; lists that scroll themselves use
  `LazyColumn(contentPadding = pagePadding())`. `Groups { }` stacks panes; `Pane("Title", action = { }) { PaneRow(…) }`.
- Rows: `PaneRow(title, note, tone, value, …, onClick, trail)`, `SwitchRow`, `ActionRow`, `EmptyRow`, `FoldRow`, `NameLine`.
- Buttons: `Button(title, Kind, Scale)`, `WorkButton(title, kind, done = "Saved") { suspend work }`, `IconButton`, `RowMenu { MenuItem(…) }`, `MenuButton`.
- Fields: `Field`, `TextArea`, `FormField(label, wants = …) { Field(…) }`, `Switch`, `Segmented`, `Choice`, `PickerButton`, `TickLine`, `PickLine`.
- Dialogs: `Dialog(onClose, DialogSize) { DialogFrame(title, text, actions = listOf({ CancelButton() }, { WorkButton("Save", Kind.Primary) { …; dismiss() } })) { … } }`,
  `val dismiss = LocalDismiss.current`; `Confirm(title, action, onClose, text, danger, typing) { }`. On a phone a dialog is a sheet.
- States: `Loaded(value, failure, retry) { }`, `EmptyState`, `PageError`, `SkeletonRows`, `now(every)`.
- `LocalWide.current` is a window of 700 dp and more, `LocalTight` one under 1100.
- Before something that changes what runs: `if (!OwnerCheck.confirm("Redeploy api")) return`.
- `context.browse(url)` opens a web page, `Clipboard.copy`, `CopyButton`, `CopyField`, `CodeBlock`.

## Words in the source

Comments say why, in plain English and whole sentences, as the iOS sources do. No abbreviations in names.

## Checking

- `scripts/check.sh` compiles the app and prints only errors; `scripts/check.sh :core:test` runs the rules' tests.
- `scripts/look.sh <folder> name=/address …` puts the app on an emulator and takes pictures of places in the demo.
- The demo (`Demo.kt`, `shared/demo.json`) answers every reading a page makes and refuses changes with 403; a question it has no
  recorded answer for lands in `DemoAnswers.missing`. Changes are tested against a `MockWebServer`.
