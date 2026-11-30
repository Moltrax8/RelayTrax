# Telegram setup

RelayTrax sends notices to a Telegram **bot** that you own, in a **private chat** you approve.
Nothing is sent until you turn a feature on yourself.

## Create the bot

1. In Telegram, open `@BotFather` and send `/newbot`. Pick a name and a username.
2. Copy the token it gives you. It looks like `123456789:AA…`. Treat it like a password.
3. Do **not** set a webhook on the bot. Pairing reads the bot's waiting messages with
   `getUpdates`, which Telegram does not allow while a webhook is set. RelayTrax detects a
   webhook, reports a conflict and never deletes it.

## Add the token

Open **Telegram bot and recipients** in the app and paste the token. It is checked with
Telegram (`getMe`) and only then stored, encrypted with a key held in the Android Keystore.
The token is never shown again, never logged and never part of a backup.

A wrong or rejected token never replaces a working one.

## Pair a chat

1. Tap **Pair a Telegram chat**.
2. In Telegram, open a private chat with your bot and send `/start`.
3. The chat appears in the app within a couple of seconds. Tap **Approve** to confirm it
   on this device. Nothing is approved until you do.

Rules: the session lasts five minutes, lists at most five chats, and accepts only private
chats started by a person. Groups, channels and other bots are ignored. You can keep up to
20 approved recipients, and each can be revoked on its own.

**Do not pair on two devices at once.** Pairing reads the bot's waiting messages and marks them
read, so two devices polling the same bot can take each other's messages. RelayTrax stops with
a clear message if Telegram reports another reader, but it cannot detect every case. Pair one
device at a time.

## Test

**Send test message** sends one fixed fictional notice, "Synthetic test - not a real message".
It never contains real SMS or call data. A timeout is reported as "may or may not have
arrived", because Telegram might have received the message.

## Rotating the token

Replacing the token needs a confirmation. After it, anything approved under the old token
must be approved again, and queued work for the old token is dropped. **Other devices are not
updated automatically**; if you use the same bot on several phones, change the token on each one.

## Revoking

Revoking a recipient takes effect locally and immediately. It is not synchronized to other
devices, and it does not remove the chat from Telegram itself.
