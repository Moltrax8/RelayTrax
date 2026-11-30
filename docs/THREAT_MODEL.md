# Threat model

Scope: the RelayTrax Android app (SMS and call-summary notices to the owner's own private Telegram chats,
no backend). Specification: [Architecture/ARCHITECTURE.md](../Architecture/ARCHITECTURE.md). Status of every
claim below is in [ACCEPTANCE_EVIDENCE.md](ACCEPTANCE_EVIDENCE.md); nothing here is a device-verified guarantee
unless its evidence file says so.

## Assets

1. The Telegram bot token (can send as the bot).
2. The fact and timing of SMS and calls, sender labels and approved recipients.
3. The integrity of what is sent: only to approved private chats, never message content.
4. The integrity of the installed app and its updates.

## Trust boundaries

Phone OS (trusted, not rooted) | the app's private storage | Telegram Bot API over HTTPS | GitHub Releases over HTTPS.
The user is trusted; anyone holding the unlocked phone is not (hence the app lock).

## Threats and controls

| Threat | Control | Evidence |
|---|---|---|
| A notice goes to a chat nobody approved | Destinations come only from approved private-chat records; each send re-checks consent, approval generation, token generation and capability; revoking cancels queued items | P03, P06, P10 scenarios |
| Raw SMS text or a one-time code leaves the phone | The notice type has no body field; the formatter prints "Message content: withheld"; the platform reader never calls a body accessor (tested at source level) | P04, P08 |
| Old messages are sent when monitoring starts | Activation boundaries (consent, monitoring start, rule enable time) and a call-log watermark | P04, P05, P08 |
| Token theft from storage or backup | Token kept in an Android Keystore vault; backups and device transfer excluded; no logging | P01, P03, P10 |
| Token or numbers shown in an error | Failures carry only a bounded safe message; `DiagnosticSanitizer` redacts tokens, links, addresses and long numbers before display | P10 |
| Phone left unlocked | App lock (biometric or device credential) with timeout; guarded routes | P01, P07 |
| Queue grows without bound or never drains | 1,000 outstanding deliveries, 7-day expiry, bounded retries, retention cleanup | P06, P07 |
| Duplicate or lost notice after a crash | Idempotent fan-out, leases, an explicit AMBIGUOUS state the user resolves | P06 |
| Malicious or tampered update | HTTPS to four GitHub hosts only, fixed repository, stable releases only, size and hash check, then package, version, `minSdk` and signer-set checks against trust compiled into the build; no downgrade; no trust on first use; the system installer asks the user | P09 |
| Update file read by another app | Stored in app-private storage; FileProvider exposes only `files/updates/` | P09 |
| Exported component abused | One exported receiver, protected by the system-only `BROADCAST_SMS` permission; everything else not exported | P08, P10 |
| Compromised CI or release | Least-privilege workflows, secrets only in the protected `release` environment, signer hash required, artifact re-verified | P10, P11 |

## Known limits and residual risk

- Telegram can read what is sent to it; the app only limits *what* is sent (labels and times, not content).
- The notice reveals that a message from a configured sender arrived, and when.
- A lost signing key means uninstalling and reinstalling (data loss); rotation is not supported in v1.
- MIUI may kill background work regardless of what the app does; see [MIUI_GUIDE.md](MIUI_GUIDE.md).
- `AndroidSmsEnvelopeReader`, the foreground service, boot receiver, installer hand-off and MIUI behaviour have
  not run on a device. Hardware gates are tracked as BLOCKED, not passed.
- Anyone who can unlock the phone and pass the app lock can change rules and recipients.

## Review log (P10)

Reviewed: exported components, FileProvider scope, logging, backup rules, network sinks, queue bounds, update
trust, secret handling. No logging calls exist in app or core sources. Network sinks exist only in `:core:telegram`
and `:core:update`, enforced by `ArchitectureBoundaryTest`. Defect found and fixed during P10: none beyond the
items listed in the phase evidence files. A time-of-check/time-of-use gap between update verification and install
exists in principle (the file could be swapped between the two); the file is in private storage and only this app
can write it, so it was accepted and is documented here.
