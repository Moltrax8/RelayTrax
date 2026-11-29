# P03 — Telegram configuration, private pairing and test transport

Depends on P02. Owns transport and local recipient approval. Only synthetic test message delivery in this phase; no raw private communications.

## Files

`core/domain/.../ports/NotificationTransport.kt`, `core/telegram/.../{BotApiClient,TelegramResponse,TelegramTransport,PairingCoordinator,DestinationPolicy,TokenManager,SyntheticTestUseCase}.kt`, `app/.../feature/telegram/{TelegramScreen,TelegramViewModel}.kt`, `core/data/.../repository/RoomRecipientStore.kt`, `docs/TELEGRAM_SETUP.md`.

## Modules introduced

`:core:telegram`, depending only on `:core:domain`. The `NotificationTransport` port is introduced here in `:core:domain`; P06 consumes it. `:app` injects `TelegramTransport`.

## Ordered steps

1. Define the API client using the fixed official HTTPS origin `https://api.telegram.org`, bounded timeouts and response size (64 KiB), no unsafe redirects, no HTTP debug logging and no token in errors. Validate bot identity with `getMe`; keep the token in the vault only.
2. Create the local token configuration UI (masked), bot identity preview, test status and rotation confirmation. Failed validation must not silently replace working settings. Token replacement writes the token and new generation as one vault record, then invalidates stale queue authority. Other devices are not synchronized; document that rotating the bot token globally requires updating each device.
3. Implement an explicitly initiated local pairing session with a 5-minute lifetime, at most 5 candidates, local confirmation, cancel and timeout. Reject groups, channels, bots and unapproved candidates. Never authorize the first sender automatically. No background command listener.
4. Pairing protocol: before opening, call `getWebhookInfo`; a nonblank webhook is a conflict and must not be deleted. At session start, call `getUpdates` with `offset=-1`, `limit=1` to obtain the latest update ID, store it as `startUpdateId`, and poll only with `offset=startUpdateId+1`, `limit=100`, `timeout=0`, `allowed_updates=["message"]`. Accept only `message.chat.type == "private"`, `message.from.is_bot == false`, `message.date >= session.startedAt`, and an explicit `/start`. Collect at most 5 candidates; do not confirm. On confirm or cancel, acknowledge consumed updates with `offset=maxSeenUpdateId+1`. Document that the session consumes bot-wide updates and that sequential pairing is a user procedure, not a technically enforced lock; concurrent polling by another device cannot be reliably detected.
5. Multiple recipients: list, approve, revoke independently; cap 20. Revocation marks the row revoked, increments generation and emits an `AuthorityChange.ApprovalRevoked`; P06's `DeliveryCoordinator.cancelInvalidated` consumes that change to cancel pending deliveries. In P03 there is no production queue yet, so the change is recorded and tested. Re-approval requires a new local confirmation and increments generation again. Do not claim cross-device synchronization or global revocation.
6. Implement plain-text synthetic test transport: fixed fictional payload, gated by an approved private recipient, current token generation and local capability. Parse success, 429 `retry_after`, 403, 400, malformed responses and ambiguous I/O. No live network in CI.
7. Map failures safely: 401 invalid token, 403 blocked/forbidden, 400 invalid chat/request, 429 rate limit, 5xx transient, timeout/unknown acknowledgement ambiguous. Never log the token, chat ID or request URL path.

## Function contracts

| Symbol | Contract |
|---|---|
| `BotApiClient.validateIdentity(secret): Outcome<BotIdentity>` | validated bot ID/username/display name only, safe failures |
| `BotApiClient.getWebhookInfo(secret): Outcome<WebhookInfo>` | detect a nonblank webhook; never delete it |
| `TokenManager.replaceAfterValidation(secret, expectedGeneration): Outcome<TokenGeneration>` | validate, then commit token plus new generation atomically or fail closed; old token remains on failure |
| `TokenManager.current(): Outcome<TokenRecord>` | scoped read; token not printable |
| `PairingCoordinator.begin(): Outcome<PairingSession>` | explicit local action, one bounded session; no auto approval |
| `PairingCoordinator.poll(session): Outcome<PairingSession>` | bounded `getUpdates`; private `/start` candidates only; conflict/timeout surfaced |
| `PairingCoordinator.confirmLocally(session, candidate): Outcome<RecipientApproval>` | verified local confirmation, generation allocated, recipient cap enforced; no group/channel |
| `PairingCoordinator.cancel(session)` | invalidate pending candidate, acknowledge consumed updates, close session |
| `RecipientStore.revokeLocally(id): Outcome<AuthorityChange.ApprovalRevoked>` | mark revoked, increment generation, emit the change; P06 cancels pending deliveries; no later authorized delivery |
| `DestinationPolicy.check(approval, expectedGeneration): Outcome<Unit>` | deny missing, revoked, stale or nonprivate destination |
| `NotificationTransport.send(notice, destination): SendOutcome` | typed `SafeNotice` only; bound text; success requires a valid acknowledgement; no token in diagnostics |
| `SyntheticTestUseCase.run(destination): SendOutcome` | fixed fictional payload only; uses `NotificationTransport.send` |

## Tests and exit

P03-01 mock API valid/invalid token and redacted errors; P03-02 group/channel/unknown candidate denied; P03-03 explicit local confirmation, expired/reused session denied; P03-04 multi-recipient independent revocation; P03-05 shared-bot pairing conflict, webhook 409 and timeout; P03-06 mock synthetic send success, 429, 403, malformed and ambiguity; P03-07 token replacement atomic with generation, failed validation preserves old token, stale deliveries cancelled or reconciled. Pass software tests; optional owner-approved synthetic live test recorded separately.
