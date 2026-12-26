# The iPhone app and this one, file by file

Compared with commit [8366fd0](https://github.com/servera-build/ios/commit/8366fd0) of servera-build/ios, of
25 December 2026. Every file was read on 23 December; what iOS changed after that was followed commit by commit.
Whoever compares again begins with `git log 8366fd0..` there, and puts the new commit and date here.

Every Swift file of the iOS app that could have a counterpart here, and what became of it: what is under
`Servera/`, `Shared/`, and the extensions for widgets and notifications. Both sides were read for each,
except where the table says so. Of 393 files 346 are ported, 40 differ in something a person may notice, 7 are
not on Android and 0 are missing as a whole. What is missing within a file is under "What remains".

Code for the Mac only (`Mac/`, `Host/`, `HostShared/`, This Mac, and whatever a file has under
`#if os(macOS)`) has no place here and is not mentioned again, except where a whole file under `Servera/` is the
Mac's.

## What differs everywhere

- **Glass has no blur.** Bars, pills and menus have a nearly opaque ground in the same colours.
- **The closer-in transition.** A page scales and fades in from the place of its card; on iOS the card itself
  grows into the page.
- **Deploy progress is asked for.** A notification follows a deployment for up to an hour, and the phone asks
  every 4 seconds at first, every 30 after ten minutes; on iOS a Live Activity is told by the installation.
- **Nothing pushes yet.** Everything up to the transport is here; what the relay has to add is in
  [push.md](push.md). Until then Settings does not offer notifications for this device.
- **Where things are kept.** Secrets are sealed with a key in Android's Keystore; everything else that iOS keeps
  in UserDefaults is in SharedPreferences.
- **Android's back** closes what is on top, then leaves the page for the one around it. It takes the place of
  the swipe from the edge.
- **The system's own parts** are Android's: photo and file pickers, the share sheet, text selection, permission
  questions.
- **No tooltips.** What iOS says through `.help` on a pointer is not said here; the names for a screen reader are.

## What remains

Waiting for something outside this app:

- Push notifications, and with them approving a sign-in from a notification (push.md).

With a hardware keyboard:

- Ctrl S and Shift Return on the pills that hold changes; Ctrl V, Ctrl F and Return for the variables page as a
  whole; Ctrl Return in the Railway import, and in Query while the editor is not being written in; Return in a
  dialog where nothing has the focus, and for Show in a log's range; arrow keys in the state list and a log.

Small things on a page:

- Large figures in Health do not shrink to fit.
- The map forgets that a deployment has just ended once it is left.
- A terminal names a proxy that lets no WebSockets through only when that proxy answers 426. iOS asks a second
  time to find out, and here it says "Servera did not answer".
- Marks from the web are fetched again after each start of the app.
- Nothing can be dragged onto the app from another window.
- A screen reader hears a chart's last and highest value, not its points one by one.

The widget:

- On a lock screen that takes widgets (Android 16) it is the one of the home screen, in the size it is given there.
- Where a widget is chosen it is shown filled in from Android 15 on. Before, there is a card with the mark alone.

The comparison is of code, with a look at some pages in the demo. The demo has nothing to show for a long Review
or Sync, or a preview environment in the bar, and refuses every write, so those were read and not seen.

## File by file

A name on the right without a folder in front stands in the folder of the one before it. `core` and `design` are
the modules; everything else is in `app`.

### Servera/API

| Swift | Kotlin | State |
| --- | --- | --- |
| APIClient | core APIClient | ported. Compared by what the pages ask of it, not line by line |
| EventStream | core APIClient | ported |
| ExtensionModels | core/extensions ExtUI, Extensions | ported |
| JSONValue | core JSONValue, Json | ported |
| Models | core Models | ported |
| OnePress | core OnePress | ported |
| ServiceAPI | core Models, Format | ported |

### Servera/App

| Swift | Kotlin | State |
| --- | --- | --- |
| ServeraApp | MainActivity, ServeraApp | ported. Launch arguments for tests are DebugStart, in debug builds only |

### Servera/Design

| Swift | Kotlin | State |
| --- | --- | --- |
| Answers | design Ink, States | ported |
| Buttons | design Buttons, Wants | ported |
| ChartScale | core/charts ChartScale | ported |
| CodeColours | design CodeColours | ported |
| Copying | design Copying | ported |
| Depth | design Ink | differs: glass without blur |
| DialogScroll | design Dialog | ported |
| Echo |  | not on Android: a field here is drawn from what it wrote itself, so no older text comes back into it |
| Fields | design Fields | ported |
| Floating | design Dialog, Toasts | differs: Return with nothing focused does not press a dialog's button |
| HostName | design Type | ported |
| Icon | design Icon | ported |
| Icons.generated | design Icons.generated | ported |
| LogLayout | core/logs LogLayout | ported |
| LogSurface | design LogSurface, LogView | differs: letters are marked with handles, which iOS leaves to the Mac; no arrow or page keys |
| LogView | design LogView, core/logs LogLine | ported |
| Metrics | design Sizes | ported |
| NumberedSteps | design Copying | ported |
| Page | design Page | ported |
| Pane | design Pane, Menu | ported |
| States | design States | ported |
| Syntax | core/code Syntax | ported |
| TimeChart | design TimeChart | differs: a screen reader hears the last and highest value, not every point (Android has no chart descriptor) |
| Trend | design Trend | ported |
| Type | design Type | ported |
| Unread | core Unread | ported |
| Wants | design Wants | ported |

### Servera/Frame

| Swift | Kotlin | State |
| --- | --- | --- |
| AccountMenu | frame/Menus | ported |
| Approach | frame/Cards, Stages, Frames | differs: a page scales and fades in from its card's place; the card itself does not grow |
| Bar | frame/Bar, Fitting | ported |
| ComingBack | core ComingBack, frame/NotHere | differs: Android keeps the place while the app is among the recent ones; swiped away, it begins anew |
| ConnectAnother | frame/FrameQuestions, entrance/ConnectDialog | ported |
| DebugStart | frame/DebugStart | ported |
| FrameQuestions | frame/FrameQuestions | differs: new Workspace does not wait half a second for the accounts it may offer |
| InstallationFrame | frame/Frames, Stages | ported |
| InstallationModel | model/InstallationModel | ported |
| PathMenus | frame/Menus | ported |
| PhoneFrame | frame/Frames, Stages | differs: Android's back, with its preview, in place of the swipe |
| Place | core Place | ported |
| ProjectModel | model/ProjectModel | ported |
| Route | model/Route | differs: no way forward again and no list of places been to, which only the Mac shows |
| Saving | model/Saving | ported |
| StateControl | frame/StateList, Bar | differs: no arrow keys in the list |
| WayBack | core Project, model/InstallationModel | ported |
| WideFrame | frame/Frames, Stages | ported |

### Servera/Model

| Swift | Kotlin | State |
| --- | --- | --- |
| AppModel | model/AppModel, core Installation, Pairing | differs: a pairing that broke off after its code was used goes on with another try, and an installation whose token cannot be opened at a start is kept for the next. Without what concerns This Mac |
| Demo | core Demo | ported |
| DeployActivities | push/DeployFollower | differs: the phone asks (core/push FollowPace) and says it in a notification of its own, for up to an hour; no Live Activity |
| Destination | core Installation | ported |
| LiveChanges | model/LiveChanges | ported |
| MoveProgress | core/servicesettings Scale | ported |
| OwnerCheck | model/OwnerCheck | ported |
| PairingLink | core Installation | differs: also refuses an address with a user name in it |
| PushRegistry | push/PushRegistry, PushTransport, core/push Grants | differs: no transport yet, so it reports that it is not possible |
| ServiceNews |  | not on Android: only the Mac's notifier uses it |
| Session | model/Session | ported |

### Servera/Model/Extensions

| Swift | Kotlin | State |
| --- | --- | --- |
| ExtensionPressing | core/extensions ExtensionPressing | ported |
| ExtensionScreen | pages/settings/extensions/ExtensionScreen | ported. A page is kept for the way back, without what was said on it |

### Servera/Model/Folder

| Swift | Kotlin | State |
| --- | --- | --- |
| FolderAnswers | core/folder FolderAnswers | ported |
| FolderEnv | core/folder FolderEnv | ported |
| FolderPlan | core/folder FolderPlan | ported |
| FolderRules | core/folder FolderRules | ported |
| PackedFolder | core/folder PackedFolder, pages/add/FolderNodes | differs: Android's folder picker tells no permissions: a file that begins with #! is packed as executable |
| TarGz | core/folder TarGz | ported |

### Servera/Pages/Add

| Swift | Kotlin | State |
| --- | --- | --- |
| AddCreate | core/add AddMaker, pages/add/AddModel | ported |
| AddDialog | pages/add/AddLayer | ported |
| AddField | pages/add/AddField | ported |
| AddFind | core/add AddFind | ported |
| AddList | pages/add/AddList | ported |
| AddMarks | pages/add/AddMarks | ported |
| AddModel | pages/add/AddModel | ported |
| AddModels | core/add AddModels | ported |
| AddNames | core/add AddNames | ported |
| AddPattern |  | not on Android: Kotlin's Regex does what it is for |
| AddRun | core/add AddRun | ported |
| AddSchedule | core/add AddSchedule | ported |
| AddShelf | pages/add/AddShelf | ported |
| AddSteps | core/add AddSteps, pages/add/AddItems | ported |
| AddSurface | pages/add/AddSurface | ported |
| AddUnderstand | core/add AddUnderstand | ported |
| AddViews | pages/add/AddViews | differs: a row of its own for an archive, as Android picks folders and files apart |
| AskedValuesDialog | pages/add/SavedTemplates | ported |
| ComposeEditor | pages/code/CodeField, pages/add/ComposeImportPage | ported |
| ComposeImport | pages/add/ComposeImport, core/add ComposePlan | ported |
| ComposeImportPage | pages/add/ComposeImportPage | ported |
| ComposePlan | core/add ComposePlan | ported |
| ComposeProblem | core/add ComposeProblem | ported |
| ComposeValuesPane | pages/add/ComposeValuesPane | ported |
| DeleteTemplateDialog | pages/add/SavedTemplates | ported |
| EmptyProject | pages/project/EmptyProject | ported |
| FirstApp | pages/home/ProjectsPage | ported |
| FolderDrop | model/Route (arrive) | differs: what is shared or picked arrives; nothing can be dragged onto the app |
| FullPageStage | pages/add/FullPageStage | ported |
| ImportParts | pages/add/ImportParts | ported |
| Move | core/add Move | ported |
| MoveCommandDialog | pages/add/MoveCommandDialog | ported |
| MovingPanel | pages/add/MovingPanel, MoveFollow | ported |
| NameProjectDialog | pages/add/NameProjectDialog | ported |
| NewProjectPage | pages/add/FullPageStage | ported |
| PlanMap | pages/add/PlanMap | ported |
| PlannedServiceDialog | pages/add/PlannedServiceDialog | ported |
| RailwayImportPage | pages/add/RailwayImportPage | differs: no Ctrl Return |
| RailwayPlan | core/add RailwayPlan | ported |
| SwitchDialog | pages/add/SwitchDialog | ported |

### Servera/Pages/Add/Folder

| Swift | Kotlin | State |
| --- | --- | --- |
| FolderDialog | pages/add/FolderDialog | ported |
| FolderWork | pages/add/FolderWork | ported |
| PasteLine | pages/add/PasteLine | ported |
| ValueField | pages/add/FolderDialog, PasteLine | ported |

### Servera/Pages/Approve

| Swift | Kotlin | State |
| --- | --- | --- |
| Approval | core/approve Approval | ported |
| ApprovalNotices | core/approve Approval, model/InstallationHome, push/PushNotices | ported. Its words for the Mac's own notices are left out |
| ApprovePage | pages/approve/ApproveDialog | ported |
| ApproveSheet | pages/approve/ApproveDialog | ported |

### Servera/Pages/Entrance

| Swift | Kotlin | State |
| --- | --- | --- |
| AppLinks | frame/Menus, entrance/WelcomePage | ported |
| CameraPage | entrance/CameraPage | ported |
| ConnectSheet | entrance/ConnectDialog | ported |
| EntranceCanvas | entrance/Dots | ported |
| EntrancePicture | entrance/Dots | ported |
| EntranceWords | entrance/WelcomePage | ported |
| MarkTexture | entrance/Dots | ported |
| PhoneStage | entrance/Entrance | ported |
| WelcomeView | entrance/WelcomePage | ported |

### Servera/Pages/Health

| Swift | Kotlin | State |
| --- | --- | --- |
| HealthActivity | core/health Happening, pages/health/HealthActivityList | ported |
| HealthBlock | core/health HealthBlock | ported |
| HealthBlocks | pages/health/HealthBlocks | differs: a large figure does not shrink to fit |
| HealthBoardView | pages/health/HealthBoardView | ported |
| HealthModel | pages/health/HealthModel, core/health HealthReads | ported |

### Servera/Pages/Home

| Swift | Kotlin | State |
| --- | --- | --- |
| ProjectMap | pages/home/ProjectMap | ported |
| ProjectNote | core Project | ported |
| ProjectsPage | pages/home/ProjectsPage | ported |
| RecentlyDeleted | pages/home/RecentlyDeleted | ported |

### Servera/Pages/Logs

| Swift | Kotlin | State |
| --- | --- | --- |
| LogDetail | pages/logs/LogDetail | ported |
| LogDownload | pages/logs/LogDownload, core/logs LogFormat | ported |
| LogFeed | pages/logs/LogFeed, core/logs LogSource | ported |
| LogHistogram | pages/logs/LogHistogram | ported |
| LogQuery | core/logs LogQuery | ported |
| LogRange | pages/logs/LogRange | differs: Return does not press Show |
| LogRecord | core/logs LogRecord, WrittenJSON | ported |
| LogRequests | pages/logs/LogRequests, core/logs RequestEntry | ported |
| LogSearchField | pages/logs/LogSearchField | ported |
| LogSpan | core/logs LogSpan | ported |
| LogStream | pages/logs/LogStream, LogPlaces, LogPlace | ported |

### Servera/Pages/Project

| Swift | Kotlin | State |
| --- | --- | --- |
| Changes | pages/project/ChangesPill, core/project Changes, ChangeWords | differs: no Shift Return |
| DeployRing | pages/project/DeployRing, core/map DeployMoments | differs: the moment a deploy ended is forgotten when the map is left |
| EnvironmentDialogs | pages/project/EnvironmentDialogs | ported |
| MapCards | pages/project/MapCards | ported |
| MapEye | pages/project/MapEye, core/map MapCamera | ported |
| MapHands | pages/project/MapHands | ported |
| MapLayout | core/map MapLayout | ported |
| MapPage | pages/project/MapPage, EmptyProject | ported |
| ProjectHealthPage | pages/health/ProjectHealthPage | ported |
| ProjectLogsPage | pages/logs/ProjectLogsPage | ported |
| ProjectSettingsPage | pages/project/ProjectSettingsPage | ported |
| ReviewChanges | pages/project/ReviewChanges | ported |
| ServiceCard | pages/project/ServiceCard, core/map CardFace | ported |
| ServiceMap | pages/project/ServiceMap, MapWorld | ported |
| SyncDialog | pages/project/SyncDialog, core/project Sync | ported |

### Servera/Pages/Project/Settings

| Swift | Kotlin | State |
| --- | --- | --- |
| EnvironmentsPane | pages/project/settings/EnvironmentsPane | ported |
| LongList | pages/project/settings/SettingsParts | ported |
| PreviewSettingsDialog | pages/project/settings/PreviewSettingsDialog | ported |
| Previews | pages/project/settings/PreviewsModel, core/project Previews | ported |
| PreviewsGroup | pages/project/settings/PreviewsGroup | ported |
| ProjectGeneralPane | pages/project/settings/ProjectGeneralPane | ported |
| ProjectTokens | pages/project/settings/ProjectTokens, core/project Tokens | ported |
| SaveTemplateDialog | pages/project/settings/SaveTemplateDialog | ported |
| SharedVariablesPane | pages/variables/SharedVariablesPane | ported |
| WebhookDialog | pages/project/settings/WebhookDialog | differs: the secret is hidden behind an eye |
| WebhooksPane | pages/project/settings/WebhooksPane, core/project Webhooks | ported |
| TemplateDraft | core/project TemplateDraft | ported |

### Servera/Pages/Search

| Swift | Kotlin | State |
| --- | --- | --- |
| SearchDialog | pages/search/SearchLayer, SearchModel | ported |
| SearchIndex | core/search SearchIndex | ported |
| SearchLine | core/search SearchLine | ported |
| SearchRank | core/search SearchRank | ported |
| SearchSettings | core/search SearchSettings | ported |
| SearchVisits | core/search SearchVisit, pages/search/SearchModel | ported |

### Servera/Pages/Servers

| Swift | Kotlin | State |
| --- | --- | --- |
| Emptying | pages/servers/Emptying, core/servers ServerEmptying | ported |
| HomeMove | pages/servers/HomeMoving, HomePanes, core/servers SystemHome | ported |
| HomeSteps | pages/servers/HomeMoving | ported |
| ServerDay | pages/servers/ServerDay | ported |
| ServerDialogs | pages/servers/ServerDialogs, AddServerDialog | ported |
| ServerNode | core/servers ServerNode, ServerContents, ServerCalls | ported |
| ServerView | pages/servers/ServerView | ported |
| ServersModel | pages/servers/ServersModel, core/servers ServerCalls | ported |
| ServersPage | pages/servers/ServersPage, ServerPage | ported |
| TextRow | pages/servers/TextRow | ported |
| ThisMac |  | not on Android: This Mac |

### Servera/Pages/Service

| Swift | Kotlin | State |
| --- | --- | --- |
| BackupDialogs | pages/backups/BackupDialogs | ported |
| BackupKeeper | pages/backups/BackupKeeper | ported |
| BackupKeeping | pages/backups/BackupKeeping | ported |
| BackupMoments | core/backups BackupMoments | ported |
| BackupReasons | core/backups BackupReasons | ported |
| BackupSaver | pages/backups/BackupKeeper, BackupDownloader, core/backups BackupDownload | differs: goes on while the app is away, in a notification |
| BackupWords | core/backups Backups, Protection, StorageProblem, core/service Schedule | ported |
| BackupsPage | pages/backups/BackupsPage | ported |
| BucketPages | pages/service/BucketPages, core/service Bucket | ported |
| CodePage | pages/service/CodePage | ported |
| CodeTest | pages/service/CodeTest | ported |
| DataPage | pages/data/DataPage | ported |
| DeploymentActions | pages/service/ServiceActing | ported |
| DeploymentPage | pages/service/DeploymentPage, DeploymentStream | ported |
| DeploymentWords | core/service DeploymentWords, DeployProblem, DeploySteps | ported |
| DeploymentsPage | pages/service/DeploymentsPage | ported |
| FunctionCode | core/code FunctionCode, pages/code/FnDesk | ported |
| FunctionEditor | pages/code/FunctionEditor, CodeField | ported |
| FunctionEditorMac |  | not on Android: the Mac's editor |
| FunctionSyntax | core/code CodeGrammar, CodeText | ported |
| KeyRow | pages/code/KeyRow | ported |
| MomentDialog | pages/backups/MomentDialog | ported |
| Restoring | core/backups Restoring | ported |
| ServiceActions | pages/service/ServiceActing, ServiceQuestionDialog, core/service ServiceAction | ported |
| ServiceLogsPage | pages/logs/ServiceLogsPage | ported |
| ServiceOverviewPage | pages/service/ServiceOverviewPage | differs: on a phone a port's note is always under its row |
| ServiceRuns | pages/service/ServiceRuns, Parts, core/service CronRuns | ported |
| ServiceSettingsPage | pages/servicesettings/ServiceSettingsPage | ported |
| ServiceStage | pages/service/ServiceStage | ported |
| StateHead | pages/service/Parts | ported |
| TerminalConnection | core/terminal TermConnection | differs: names a proxy that lets no WebSockets through only when it answers 426; iOS asks a second time to find out |
| TerminalPage | pages/terminal/TerminalPage | ported |
| TerminalScreen | pages/terminal/TerminalScreen | ported |
| TerminalSession | pages/terminal/TerminalSession | ported |
| VariablesPage | pages/variables/VariablesPage | ported |
| VolumePage | pages/service/VolumePage | ported |
| VolumeUsage | pages/service/VolumeUsage, core/charts VolumeHistory | ported |

### Servera/Pages/Service/Data

| Swift | Kotlin | State |
| --- | --- | --- |
| CodeField | pages/code/CodeField, core/code CodeText, CodeGrammar | ported |
| CollectionDesk | pages/data/CollectionDesk | ported |
| ColumnMenu | pages/data/ColumnMenu | ported |
| DataDesk | pages/data/DataDesk, core/data DataCalls, Models | ported |
| DataEdits | core/data Edits | ported |
| DataValues | core/data Values, Refused | ported |
| DocumentBrowse | pages/data/DocumentBrowse | ported |
| DocumentTable | core/data DocumentTable, DBJSON | ported |
| DocumentText | core/data DocumentText | ported |
| DocumentViews | pages/data/DocumentViews | ported |
| Grid | core/data Grid, pages/data/Grid | ported. Several rows at once, column widths and arrow keys are the Mac's |
| GridStage | pages/data/Grid | ported. Writing in a cell and pasting a sheet are the Mac's |
| HealthDesk | pages/data/HealthDesk, core/data HealthFacts | ported |
| HealthPage | pages/data/HealthPage | ported |
| HeldPill | pages/data/HeldPill | differs: no Ctrl S |
| JSONTreeView | pages/data/JSONTree | ported |
| KeyBrowse | pages/data/KeyBrowse | ported |
| KeyParts | pages/data/KeyParts | ported |
| KeysDesk | pages/data/KeysDesk, core/data Keys | ported |
| NamesList | pages/data/NamesList | ported |
| QueryDesk | pages/data/QueryDesk, core/data QueryAnswer | ported |
| QueryPage | pages/data/QueryPage | differs: Ctrl Return runs only while the editor is being written in |
| RowPage | pages/data/RowPage | ported |
| TableBrowse | pages/data/TableBrowse | ported |

### Servera/Pages/Service/Database

| Swift | Kotlin | State |
| --- | --- | --- |
| AvailabilityRows | pages/database/AvailabilityRows, core/database Standby | ported |
| ConnectionRows | pages/database/ConnectionRows, core/database Connecting, Versions | ported |
| DataLoss | core/database DataLoss, pages/database/LostTables | ported |
| DatabaseSettings | pages/database/DatabaseSettings, core/database Versions | ported |
| ExtensionsRow | pages/database/ExtensionsRow | ported |
| LostTables | pages/database/LostTables | ported |
| RestoredFrom | pages/database/RestoredFrom, core/database RestoredUsers | ported |
| VersionRows | pages/database/VersionRows | ported |

### Servera/Pages/Service/Settings

| Swift | Kotlin | State |
| --- | --- | --- |
| AlertSettings | pages/servicesettings/AlertSettings, core/servicesettings Alerts | differs: the dialog's rows are laid out a little differently |
| DatabaseSettingsPage | pages/servicesettings/DatabaseSettingsPage | ported |
| DeploySettings | pages/servicesettings/DeploySettings | ported |
| DomainDetails | pages/servicesettings/DomainDetails | ported |
| GeneralSettings | pages/servicesettings/GeneralSettings | ported |
| ImageSource | pages/servicesettings/ImageSource, core/servicesettings Images | ported |
| NetworkingSettings | pages/servicesettings/NetworkingSettings | ported |
| PublicAccess | pages/servicesettings/PublishHere, ServiceAddresses | ported |
| RepositoryPicker | pages/servicesettings/RepositoryPicker, core/servicesettings Repositories | ported |
| RequestSource | pages/servicesettings/RequestSource | ported |
| ScaleSettings | pages/servicesettings/ScaleSettings, core/servicesettings Scale | ported |
| ServiceDomain | core/servicesettings Domains | ported |
| ServiceSettings | pages/servicesettings/ServiceSettings | ported |
| SettingChecks | core/servicesettings SettingCheck, SettingRules, ScheduleWords | ported |
| SettingRows | pages/servicesettings/SettingRows | ported |
| SourceSettings | pages/servicesettings/SourceSettings | ported |
| VolumeSetting | pages/servicesettings/VolumeSetting | ported |
| WatchPathsSetting | pages/servicesettings/WatchPathsSetting | ported |

### Servera/Pages/Service/Variables

| Swift | Kotlin | State |
| --- | --- | --- |
| Dotenv | core/variables Dotenv | ported |
| Offers | pages/variables/Offers | ported |
| References | core/variables References | ported |
| TypedText | pages/variables/TypedText | ported |
| VariableList | core/variables VariableList, VariableProblem | ported |
| VariableRow | pages/variables/VariableRow | ported |
| VariableSheet | pages/variables/VariableSheet | ported |
| VariableStore | pages/variables/VariableStore | ported |
| VariableValue | pages/variables/VariableValue | ported |
| VariablesEditor | pages/variables/VariablesEditor | differs: no Ctrl V, Ctrl F or Return for the page as a whole |

### Servera/Pages/Settings

| Swift | Kotlin | State |
| --- | --- | --- |
| ActivityPane | pages/settings/activity/ActivityPane | differs: the filter is one flat menu |
| AdministratorsPane | pages/settings/people/AdministratorsPane | ported |
| AgentsPane | pages/settings/agents/AgentsPane | ported |
| BackupCoverage | pages/settings/backups/CoverageDialog | ported |
| BackupStorage | core/settings Storage, pages/settings/backups/StorageMark | ported |
| FormParts | design FormParts, pages/settings/Parts, Proof | ported |
| IdentityGate | pages/settings/Proof | ported |
| InstallationBackupsPane | pages/settings/backups/InstallationBackupsPane, InstallationBackups | ported |
| NamedRow | pages/settings/NamedRow, Parts, frame/Pictures | ported |
| NamePictureDialog | pages/settings/NamePictureDialog | ported |
| OwnBackupsDialog | pages/settings/backups/OwnBackupsDialog | ported |
| PasskeyConfirmation | core/settings PasskeyConfirmation, pages/settings/Proof | ported |
| PeoplePane | pages/settings/people/PeoplePane | ported |
| Proof | pages/settings/Proof, core/settings Account | ported |
| QRCode | core/settings QRCode | ported |
| RecoveryKitDialog | pages/settings/backups/RecoveryKitDialog | ported |
| SettingsPage | pages/settings/SettingsPage | ported |
| SignInPane | pages/settings/signin/SignInPane | differs: the provisioning token is hidden behind an eye |
| StorageDialog | pages/settings/backups/StorageDialog | ported |
| ThisMacPane |  | not on Android: This Mac |
| YouPane | pages/settings/you/YouPane | ported |

### Servera/Pages/Settings/Activity

| Swift | Kotlin | State |
| --- | --- | --- |
| LogWords | core/settings Activity | ported |

### Servera/Pages/Settings/Agents

| Swift | Kotlin | State |
| --- | --- | --- |
| AccountKey | core/settings Agents, pages/settings/TokenDialog | ported |
| Agents | core/settings Agents | ported |
| ApproveSignInDialog | pages/settings/agents/ApproveSignInDialog | ported |
| ByHandDialog | pages/settings/agents/ByHandDialog | ported |
| TokenDialog | pages/settings/TokenDialog | ported |
| TokenRules | core/project Tokens, pages/settings/Marks | ported |

### Servera/Pages/Settings/Domains

| Swift | Kotlin | State |
| --- | --- | --- |
| AddressDialog | pages/settings/domains/AddressDialog | ported |
| CloudflareRow | pages/settings/domains/CloudflareRow | ported |
| DomainsPane | pages/settings/domains/DomainsPane | ported |
| InstallationDomains | core/settings Domains | ported |
| OldAddressesDialog | pages/settings/domains/OldAddressesDialog | ported |
| PublishDialog | pages/settings/domains/PublishDialog | ported |
| Publishing | core/settings Publishing | ported |

### Servera/Pages/Settings/Extensions

| Swift | Kotlin | State |
| --- | --- | --- |
| ExtensionBlocks | pages/settings/extensions/ExtensionBlocks | ported |
| ExtensionButtons | pages/settings/extensions/ExtensionButtons | ported |
| ExtensionPage | pages/settings/extensions/ExtensionPage | ported |
| ExtensionsPane | pages/settings/extensions/ExtensionsPane, Standing | ported |

### Servera/Pages/Settings/Notifications

| Swift | Kotlin | State |
| --- | --- | --- |
| ChannelDialogs | pages/settings/notifications/ChannelDialogs | ported |
| ChannelKind | core/settings Channels | ported |
| DeviceNotifications | pages/settings/notifications/DeviceNotifications | differs: hidden while there is no push transport |
| NotificationsPane | pages/settings/notifications/NotificationsPane | ported |
| TelegramChannel | pages/settings/notifications/TelegramChannel | ported |

### Servera/Pages/Settings/People

| Swift | Kotlin | State |
| --- | --- | --- |
| AddAdministratorDialog | pages/settings/people/AdministratorsPane | ported |
| InviteDialog | pages/settings/people/InviteDialog | ported |
| PeopleRules | core/settings People | ported |
| TemplatesDialog | pages/add/SavedTemplates | ported |

### Servera/Pages/Settings/SignIn

| Swift | Kotlin | State |
| --- | --- | --- |
| GroupsDialog | pages/settings/signin/GroupsDialog | ported |
| ProviderDialog | pages/settings/signin/ProviderDialog | ported |
| Providers | core/settings SignIn | ported |

### Servera/Pages/Settings/Sources

| Swift | Kotlin | State |
| --- | --- | --- |
| AddSourceDialog | pages/settings/sources/AddSourceDialog | ported |
| BrandLogo | pages/settings/Marks | ported |
| CodeSource | core/settings Sources | ported |
| SourcesPane | pages/settings/sources/SourcesPane | ported |

### Servera/Pages/Settings/Updates

| Swift | Kotlin | State |
| --- | --- | --- |
| ReleaseNews | core/settings ReleaseNews, pages/settings/updates/ReleaseNewsPanes | ported |
| UpdateDialogs | pages/settings/updates/UpdateDialogs | ported |
| UpdatesPane | pages/settings/updates/UpdatesPane | ported |
| UpgradeStanding | core/settings Updates | ported |
| Upgrades | pages/settings/updates/Upgrades, core/settings Updates | ported |

### Servera/Pages/Settings/You

| Swift | Kotlin | State |
| --- | --- | --- |
| ConnectAppDialog | pages/settings/you/ConnectAppDialog | ported |
| EmailDialog | pages/settings/you/EmailDialog | ported |
| PasskeyRows | pages/settings/you/PasskeyRows | ported |
| PasswordDialog | pages/settings/you/PasswordDialog | ported |
| SignedIn | core/settings Account | ported |
| SignedInPane | pages/settings/you/SignedInPane | ported |
| TwoStepDialog | pages/settings/you/TwoStepDialog | ported |

### Servera/Views

| Swift | Kotlin | State |
| --- | --- | --- |
| Mark | design Mark | ported |
| MarkPaths | design MarkPaths.generated | ported |
| RemoteMarks | design Marks | differs: kept while the app runs, not on the disk |
| ServiceIcon | design Marks | ported |
| TemplateMark | design Marks | ported |
| TemplateMarks | design TemplateMarks.generated | ported |

### Servera/Views/Home

| Swift | Kotlin | State |
| --- | --- | --- |
| HomeModels | core Project, Installation | ported |

### Servera/Views/Kit

| Swift | Kotlin | State |
| --- | --- | --- |
| ImageFileImporter | pages/settings/PictureMenu | ported |

### Servera/Views/Project

| Swift | Kotlin | State |
| --- | --- | --- |
| ProjAPI | core Project, Models | ported |

### Servera/Views/Service/Database

| Swift | Kotlin | State |
| --- | --- | --- |
| DBJSON | core/data DBJSON | ported |
| DBKit | core APIClient, core/data Models | ported |
| DBModels | core/data Models, core/database Versions, Standby | ported |

### Servera/Views/ServiceConfig

| Swift | Kotlin | State |
| --- | --- | --- |
| SvcKit | core JSONValue | ported |
| SvcModels | core Models, core/servicesettings Images, pages/servicesettings/ServiceAddresses | ported |
| SvcText | core/servicesettings Repositories, Images | ported |

### Servera/Views/Settings

| Swift | Kotlin | State |
| --- | --- | --- |
| SetKit | frame/Pictures, core/settings Kept, pages/settings/NamedRow | ported |
| SetModels | core/settings | ported |

### Shared

| Swift | Kotlin | State |
| --- | --- | --- |
| DesignTokens.generated | design Tokens.generated | ported |
| Each | core Models, core/extensions ExtUI | ported |
| Format | core Format | ported |
| Ink | design Ink | ported |
| Keychain | model/Store | differs: not compared line by line. Sealed with a key in Android's Keystore; what is no secret is in SharedPreferences |
| PushBox | core/push PushBox, PushPayload | ported. Not compared line by line |
| PushWords | core/push PushWords | ported |
| Theme | design Tokens.generated, Sizes | ported |
| UIFonts | design Type | ported |
| Words | core Words | ported |

### Activities

| Swift | Kotlin | State |
| --- | --- | --- |
| DeployAttributes | core/push DeployPhase | ported |

### ServeraWidgets

| Swift | Kotlin | State |
| --- | --- | --- |
| DeployActivityView | push/DeployFollower | differs: a notification, on Android 16 a live update |
| DeployActivityWidget | push/DeployFollower | differs: the same |
| Glance | core/glance Glance, Seen | ported |
| ServeraWidgets | widget/StatusWidget | ported |
| StatusView | widget/StatusWidget | differs: the lock screen has the sizes of the home screen |
| StatusWidget | widget/StatusWidget, core/glance Look | differs: also shows when it last looked, as some phones stop whatever could mark it as old. Asks again before it says that nobody answers, and keeps the last look while the phone has no network |
| WidgetGallery |  | not on Android: for the App Store's pictures only |

### ServeraNotifications

| Swift | Kotlin | State |
| --- | --- | --- |
| NotificationService | push/PushNotices | differs: ready to open a sealed notification, but nothing delivers one yet |
