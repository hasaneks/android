# Notifications: what is here, and what the relay has to add

The app is ready to be notified the way the iPhone app is (ADR 0077 in servera-build/servera), except for the
one part that is not ours to add: the relay (servera-build/push) speaks to Apple's push service only. Until
it also speaks to Firebase Cloud Messaging (FCM), this build has no way to be told, `PushRegistry.possible` is
false, and Settings shows no switch it could not keep.

Nothing changes for installations: they seal a notification for a public key and hand it to a relay with a
grant, and do not know what kind of phone is behind it.

## What the relay has to add

1. **A second kind of address in a grant.** `POST /v1/grants` and `PUT /v1/grants` take, for `"app": "android"`,
   a Firebase registration token in place of Apple's:

   ```json
   { "app": "android", "fcmToken": "…" }
   ```

   Answers stay as they are: `201 {"grant": "…"}`, and `410` for a grant that is gone. There is no
   `environment`, as Firebase has one world. Today the relay requires `apnsToken`.

2. **Sending through FCM's HTTP v1 API.** `POST /v1/push` with such a grant goes to
   `https://fcm.googleapis.com/v1/projects/<project>/messages:send` with a service account's token, as a
   **data message**, so that the app opens it before anything is shown:

   ```json
   {
     "message": {
       "token": "<fcmToken>",
       "data": { "e": "<the sealed bytes, base64>", "i": "<the installation's id>" },
       "android": { "priority": "HIGH", "ttl": "86400s", "collapse_key": "<the collapse id>" }
     }
   }
   ```

   What an installation posts stays as it is, and maps so:

   | `POST /v1/push` | FCM |
   |---|---|
   | `ciphertext` | `data.e` |
   | `installation` | `data.i` |
   | `urgent` | `android.priority`: `HIGH` when true, else `NORMAL` |
   | `collapseId` | `android.collapse_key`, or left out (below) |
   | `thread` | not sent: the app groups by the thread inside the sealed text |

   There must be no `notification` in it: Android would show that by itself, without the app opening `e`. A message's data
   may be 4,096 bytes, the same as with Apple. `priority` is `HIGH` for the urgency that is time-sensitive with
   Apple, else `NORMAL`. FCM allows four collapse keys at a time for each phone; leaving the key out is
   better than sharing one between things.

3. **Forgetting a phone that is gone.** FCM's `404 UNREGISTERED` is Apple's `410`: the relay deletes the grant and
   answers the installation `410`. `400 INVALID_ARGUMENT` for the token is the same.

4. **A Firebase project** of the project's own, with an Android app `build.servera.app`: its service account goes to
   the relay, its public values (`google-services.json`) into this repository's build.

`POST /v1/activity` (Live Activities) needs nothing for a first version: this app follows a deploy it started by
asking the installation itself (`DeployFollower`), in a notification the person sees, for up to an hour and less
often the longer it takes.

**A second step, if you like:** let `/v1/activity` take an Android grant too, and send `event` and `state` on as a
data message to the grant's own `fcmToken` (Android has no token for each activity). The app would then stop
asking. It needs a word from both sides on the fields first.

## What the app adds then

- The dependency `com.google.firebase:firebase-messaging`, and a class that implements `PushTransport`: `address()`
  returns `mapOf("app" to "android", "fcmToken" to token)`. `PushTransport.installed` names it.
- A `FirebaseMessagingService`: `onMessageReceived` calls `PushNotices.arrived(message.data)`, `onNewToken` calls
  `PushRegistry.moved(…)`.

Everything behind that exists and is tested: the key for each installation, sealed by the Keystore; opening HPKE
(DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, ChaCha20-Poly1305, info `servera push v1`), against RFC 9180's own
vectors; the grant calls; `PUT /devices/current/notifications` with `answers` and without it for older
installations; the words, the channels, the tap that opens the place, and the questions of agents. A debug
build shows them with `adb shell am start -n build.servera.app/.MainActivity --ez demo true --es show notices`.

**To try on real phones:** Xiaomi, Huawei, Samsung and others may stop an app that was swiped away or that their
battery saver picked. High priority wakes a sleeping phone, but no message reaches an app that was stopped by
force until it is opened again. Try it with the screen off, the battery saver on and the app swiped away. If
messages do not arrive, Settings should lead to the phone's battery page for the app; nothing does so yet.

The status widget asks nothing more because of this: a message that arrives also has it look again.

A phone without Google's services gets none. Another carrier (UnifiedPush, say) would be another `PushTransport` and
another kind of address at the relay.

## Smaller requests to the other repositories

- **servera (dashboard):** Settings say "Connect iPhone or Mac". With this app, "Connect a phone or Mac" is true for
  all. Devices pair as they are: the app sends its name and `Build.MANUFACTURER Build.MODEL` as the model, which the
  server counts as a phone.
