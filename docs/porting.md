# How the app talks to an installation

What this app and the [iPhone app](https://github.com/servera-build/ios) agree on with a server. The iPhone app is the
reference: where this page is silent, do what it does. Paths like `Servera/API/…` are in its repository, `docs/adr/…` in
[servera-build/servera](https://github.com/servera-build/servera). [parity.md](parity.md) says where each of its files
is here.

## Pairing

The dashboard shows a QR code (**Settings → You → Connect iPhone or Mac**) that holds a link:

```
servera://pair?url=https%3A%2F%2Fservera.example.com&id=<installation id>&code=<code>
```

1. Show the address in `url` and ask before connecting. The code works once, for two minutes.
2. `POST {url}/api/v1/devices/pair` with `{"code", "name", "model"}`: the phone's name, and what it is
   (`Pixel 9`), as the dashboard lists it.
3. The answer is `{"token", "deviceId", "installationId", "version"}`. Refuse it when `installationId` is
   not the `id` of the link.
4. Keep the token encrypted with a key from the Android Keystore, out of backups. It is shown only once.

An app can be paired with several installations and switches between them. The **id** tells them apart, not
the address, which can change. A `401` means that the token was revoked or has expired: ask to pair
again. In the app: `Servera/Model/PairingLink.swift`, `Servera/Model/AppModel.swift`.

## The API

- Everything is under `/api/v1`, with `Authorization: Bearer <token>`. Each installation describes its own
  version in `/api/v1/openapi.json`; the newest is
  [docs/api/openapi.json](https://github.com/servera-build/servera/blob/main/docs/api/openapi.json).
- An error is `{"error": "…", "code": "…"}`, `code` only sometimes. Show `error` in its own words, with a
  capital first letter: it is written for the person. An answer without one, such as a proxy's 502, needs
  a sentence of yours (`APIError` in `Servera/API/APIClient.swift`).
- **Installations are older and newer than the app.** In answers, ignore fields you do not know and do
  without those that are missing. In requests it is the other way round: a field the installation does not
  know is refused with `422`, so send only what is needed.
- One tap sends one request: a double tap must not deploy twice (`Servera/API/OnePress.swift`).
- `403` with the code `confirm_identity`: the setting asks for the password first. Send
  `{"password", "code"}` to `POST /me/confirm`, `code` when the account has two-step sign-in, then ask
  again: it counts for ten minutes. A `409` means that the account has no password, and that this can only
  be done in the dashboard (`Servera/Pages/Settings/Proof.swift`,
  [ADR 0079](https://github.com/servera-build/servera/blob/main/docs/adr/0079-paired-apps-confirm-the-password.md)).
- A service's settings are stored whole. `GET /services/{id}/config` answers with the header
  `X-Servera-Settings`; send it back with the `PUT`. A `412` means that somebody else saved in between: read
  again and make the same change to that. Change the JSON as it came, never a model of your own: a field
  that is missing from the `PUT` is lost (`changeConfig` in `Servera/API/APIClient.swift`).

### What is not in the OpenAPI document

| Path | What it is |
|---|---|
| `GET /changes` | Server-sent events: what changed, as ids |
| `GET /deployments/{id}/logs` | Server-sent events: a deploy's lines and state |
| `GET /services/{id}/logs?environment=<id>&tail=200` | Server-sent events: a service's lines as they are written |
| `GET /services/{id}/exec?environment=<id>&mode=shell&tty=1&cols=<n>&rows=<n>` | A WebSocket: the terminal (`Servera/Pages/Service/TerminalConnection.swift`) |

**Changes.** Each `change` is `{"project", "kind", "action", "target"}`. `project` and `target` may be
missing: then it concerns the whole installation. Load what it touches again, and everything on screen after each
connection, since nothing that was missed is sent later. Keep a slow poll beside it, and the normal one where
there is no stream (`Servera/Model/LiveChanges.swift`). A comment comes every 15 seconds; two missed mean that
the connection is gone. Follow it only while the app is on screen.

**A deploy.** `logs` is an array of `{"seq", "ts", "stream", "level", "line"}`, `deployment` the deployment as it is
now, and `end` says that it is over. Every connection starts from the first line: after a reconnect, skip the
`seq` you already have (`Servera/Pages/Service/DeploymentPage.swift`).

**A service's lines.** `logs` is an array of `{"ts", "stream", "level", "line", "source",
"deploymentId"}`. The first one holds the last lines, and they come again after a reconnect. The
iPhone's log pages do without this stream: they page through `GET /projects/{id}/logs`, which has a
cursor and a search (`Servera/Pages/Logs/LogFeed.swift`).

## Links

Every place has an address, which a notification or a widget opens:

```
servera://open?installation=<id>&project=<id>&environment=<id>&service=<id>&tab=deployments&deployment=<id>
```

Everything after `installation` is optional. A place without a name here is `at=` with its path in the
dashboard, such as `at=/settings/backups` (`Servera/Model/Destination.swift`).

## Notifications

The app does not ask the server from the background to make notifications of its own: many phones stop that to save
power. The installation seals one for this phone and hands it to the [relay](https://github.com/servera-build/push),
which speaks to Apple only so far. [push.md](push.md) has what is missing and how a message is opened.

## Widget

One request, `GET /needs`: whether everything is fine, or what needs the person. It claims nothing that is older than
two hours. WorkManager asks no more often than every 15 minutes, and being late does no harm: it also looks again when
the app is opened.

## How it looks and what it says

- [experience.md](https://github.com/servera-build/servera/blob/main/docs/design/experience.md) says what each
  screen is for and which words it uses.
  [design.md](https://github.com/servera-build/ios/blob/main/docs/design.md) says how the apps are built from it.
- The app wears the dashboard's look, not Material's: its colours, shapes and layouts, in light and dark, from
  `shared/design-tokens.json`. What belongs to the system stays Android's: the back gesture, permissions,
  sharing, the keyboard, text size.
- Words for states, and how times, sizes and counts are written, come from `shared/words.json`, with the cases the tests
  try.
- Icons are [Lucide](https://lucide.dev). A template's mark comes from the installation:
  `GET /api/v1/stacks/<key>/icon.svg`.
- Less is better: a screen that explains itself needs no sentence about it.

## Names

The app's id is `build.servera.app`, as on the iPhone. The signing key and the Play Store page are the
project's: a pull request needs neither.
