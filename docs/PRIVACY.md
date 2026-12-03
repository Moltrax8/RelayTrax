# Privacy

RelayTrax has no server and no account. Everything it keeps stays on the phone, and the only things that
leave it are the notices you approved and, if you ask, a check of GitHub for a new version.

## What is sent, and where

| To | What | When |
|---|---|---|
| Your approved Telegram chats (through the Telegram Bot API) | A short notice: the rule label you chose, the device label, the time, optionally the SIM label; for calls only the fields you enabled. It always says "Message content: withheld". | When an approved sender's SMS arrives, or an enabled call category happens |
| GitHub (`github.com` hosts only) | An anonymous request for the public release list and files | When the app opens (at most every fifteen minutes, no identifying data) to look for a newer release, and when you choose to download; nothing downloads or installs without your tap |

Not sent anywhere: SMS text, one-time codes, contacts (unless you enable that call field), your bot token,
analytics, crash reports. There are none.

## What is stored on the phone

- Settings, consent records and rules; approved recipients; the delivery queue and history of notices.
- Sensitive fields are encrypted with an Android Keystore key; sender lookups use a keyed hash.
- The bot token lives in a Keystore-backed vault.
- History is kept for the period you choose (default 30 days) and then deleted.
- Nothing is backed up: cloud backup and device transfer are excluded.

You can revoke a recipient, stop monitoring, turn consent off, or reset all local data from the app.

## Permissions

SMS receive, call log and phone state (for call summaries and SIM labels), contacts (optional, call names),
notifications (the visible monitoring indicator), foreground service, boot completed (optional startup),
internet (Telegram and updates), and install packages (only to open the system installer for an update you chose).

## Limits

Telegram sees what you send it. The notice reveals that a message from a configured sender arrived. See
[THREAT_MODEL.md](THREAT_MODEL.md) for risks and [SECURITY.md](../SECURITY.md) for reporting problems.
