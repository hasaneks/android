# Servera for Android

The companion app for [Servera](https://github.com/servera-build/servera), the self-hosted platform for apps
and databases, on Android phones, tablets and foldables. It is the
[iPhone and iPad app](https://github.com/servera-build/ios) in Kotlin and Jetpack Compose: the same pages,
words, tokens, cards and canvas, in light and dark, with Android's own back gesture, notifications and
widgets.

## Pairing

On the dashboard, open **Settings → You → Connect iPhone or Mac** and scan the code with the app, or paste its link. The
phone gets a device token of its own, sealed by the Android Keystore; unpair it from the same list or from the
app. See [ADR 0075](https://github.com/servera-build/servera/blob/main/docs/adr/0075-iphone-app-and-push-relay.md).

Every place in the app has an address, the same as on the iPhone:

```
servera://open?installation=<id>&project=<id>&environment=<id>&service=<id>&tab=deployments&deployment=<id>
```

The code reader is Google's ML Kit, which reads on the phone;
the part of it that reports usage to Google is taken out in the manifest, and a test keeps it out.

**Try the Demo** on the first screen opens a sample installation that is answered from inside the app.

## Notifications

A deploy begun on the phone is followed in a notification. The notifications an installation sends need the
project's relay to speak to Firebase, which it does not yet; everything on this side is ready.
[docs/push.md](docs/push.md) says what is needed.

## Building

Android Studio, or a JDK 17 or newer with the Android SDK (platform 37):

```sh
./gradlew :app:assembleDebug          # a debug build
./gradlew :core:test                  # the rules' tests
./gradlew :app:assembleRelease        # a small build, signed with this computer's debug key
```

`minSdk` is 28 (Android 9). A release for a store needs a signing key of its own in `app/build.gradle.kts`.

- [Contributing](CONTRIBUTING.md): how a change gets in.
- [docs/porting.md](docs/porting.md): how the app talks to an installation, and what it shares with the iPhone app.
- [docs/architecture.md](docs/architecture.md): how the app is built, and how to write a page.
- [docs/parity.md](docs/parity.md): every file of the iOS app, and what became of it here.
- `scripts/sync-design.py <a clone of servera-build/ios>` takes over new tokens, icons and marks.
- `scripts/look.sh` puts the app on an emulator and takes pictures of places in the demo.

`shared/` holds what every Servera app has in common; `scripts/sync.py` copies it from the other repositories, so
do not edit it by hand. The app reads the words and the demo from there. The tokens it has as Kotlin, which
`scripts/sync-design.py` writes, and a test fails when they are not those of `shared/design-tokens.json`: run both
scripts then.

## Licence

Apache 2.0, as Servera. The code follows the sources of servera-build/ios; the words (`words.json`), the demo's
answers (`demo.json`), the tokens, icons and marks are taken from there. [ThirdParty](ThirdParty) has what is
others'.
