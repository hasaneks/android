# Servera for Android

The companion app for [Servera](https://github.com/servera-build/servera), the self-hosted platform
for apps and databases. Pair it with your installation from a QR code and see how your projects are
doing.

**In the making:** a port of the [iPhone app](https://github.com/servera-build/ios). There is nothing
to install yet.

## Building it

- [Porting guide](docs/porting.md): how an app talks to an installation, what the iPhone app does and
  where it does it, and what is different on Android.
- [Contributing](CONTRIBUTING.md): how a change gets in.

`shared/` holds what every Servera app has in common. Do not edit it by hand:
`scripts/sync.py` copies it from the other repositories.

| File | Holds |
|---|---|
| `words.json` | The words for every state, their tones, and how times, sizes and counts are written, with cases to test against |
| `design-tokens.json` | The dashboard's colours, shadows, corners, type scale and motion |
| `demo.json` | Answers of a sample installation, for a demo and for tests |
| `logo.svg`, `icon-1024.png` | The mark and the app icon |

## License

Apache 2.0, as Servera itself.
