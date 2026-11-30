# RelayTrax

An Android app that forwards **metadata-only notices** about SMS from senders you choose, and optional call summaries,
to your own private Telegram chats. No backend, no account, no analytics. Message text and one-time codes are never
read into a notice or sent.

The canonical specification is [Architecture/START_HERE.md](Architecture/START_HERE.md) (with
[ARCHITECTURE.md](Architecture/ARCHITECTURE.md), the phase files and the acceptance matrix). Edit it in place; do not
copy it.

## Status

Software phases P00 to P10 are implemented and verified by automated tests. **Nothing beyond the P00 feasibility
checks has been run on a physical phone**, there is no signed release, and hardware gates are tracked as blocked, not
passed. Read [docs/IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md) and
[docs/ACCEPTANCE_EVIDENCE.md](docs/ACCEPTANCE_EVIDENCE.md) before relying on anything.

Target: Redmi Note 9S, Android 10 (API 29), MIUI 12.0.3, not rooted. Native Kotlin, Jetpack Compose, the Telegram Bot
API directly, a manually installed APK and a stable-only GitHub updater. Monitoring and startup after reboot are off by
default.

## Documentation

| | |
|---|---|
| [docs/SETUP.md](docs/SETUP.md) | build, install, first use, limitations |
| [docs/TELEGRAM_SETUP.md](docs/TELEGRAM_SETUP.md) | create the bot and approve a private chat |
| [docs/MIUI_GUIDE.md](docs/MIUI_GUIDE.md) | autostart and battery settings |
| [docs/PRIVACY.md](docs/PRIVACY.md) | what is sent and what is stored |
| [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) | risks, controls, residual risk |
| [docs/UPDATE_FORMAT.md](docs/UPDATE_FORMAT.md) | release manifest, signer trust, rotation |
| [docs/RELEASE_CHECKLIST.md](docs/RELEASE_CHECKLIST.md) | how an authorized release is made |
| [SECURITY.md](SECURITY.md), [CONTRIBUTING.md](CONTRIBUTING.md), [CHANGELOG.md](CHANGELOG.md) | policy and history |

## License

Source-available under the [PolyForm Noncommercial License 1.0.0](LICENSE) (SPDX `PolyForm-Noncommercial-1.0.0`):
free for noncommercial use, **not** open source in the OSI sense. Commercial use needs a separate written agreement; see
[COMMERCIAL_LICENSE.md](COMMERCIAL_LICENSE.md). Copyright and third-party notices are in [NOTICE](NOTICE).
