# P03 — Telegram configuration, private pairing and test transport

Depends on P02. Owns transport and local recipient approval. Only synthetic test message delivery in this phase; no raw private communications.

## Files

`core/domain/.../ports/{NotificationTransport,TokenAuthority}.kt`, `core/domain/.../format/NoticeFormatter.kt`, `core/domain/.../model/{WebhookInfo,PairingSession,BotIdentity,PairingCandidate,PairingState}.kt` (`TokenRecord` is introduced in P01), `core/telegram/.../{BotApiClient,TelegramResponse,TelegramTransport,PairingCoordinator,DestinationPolicy,TokenManager,SyntheticTestUseCase}.kt`, `app/.../feature/telegram/{TelegramScreen,TelegramViewModel}.kt`, `app/src/main/AndroidManifest.xml`, `core/data/.../repository/RoomRecipientStore.kt`, `docs/TELEGRAM_SETUP.md`.

## Modules introduced

`:core:telegram`, depending only on `:core:domain`. The `NotificationTransport` port is introduced here in `:core:domain`; P06 consumes it. `:app` injects `TelegramTransport`. `SafeNotice`, `ApprovedDestination`, `SendOutcome`, `AmbiguityReason` and `AuthorityChange` are introduced in P01; this phase defines the transport that consumes them. `RecipientStore` is the P01 port; this phase implements `RoomRecipientStore`. `NoticeFormatter` is also introduced here in `:core:domain` as a pure object; it is the canonical formatter used by the synthetic test and by the P04/P05 previews, so no second formatter may be added.

## Ordered steps

1. Define the API client using the fixed official HTTPS origin `https://api.telegram.org`, bounded timeouts and response size (64 KiB), no unsafe redirects, no HTTP debug logging and no token in errors. Declare only `INTERNET` and `ACCESS_NETWORK_STATE` for this transport. Validate bot identity with `getMe`; persist `botId` and `botUsername` as nonsecret `Settings` metadata after successful validation and keep the token in the vault only.
2. Create the local token configuration UI (masked), bot identity preview, test status and rotation confirmation. Failed validation must not silently replace working settings. Token replacement writes the versioned `TokenRecord` envelope and its new generation as one vault value, then emits `AuthorityChange.TokenReplaced` and invalidates stale queue authority. Generation starts at 1; a first write passes `TokenGeneration(0)`, the only no-token sentinel. Other devices are not synchronized; document that rotating the bot token globally requires updating each device.
3. Implement an explicitly initiated local pairing session with a 5-minute lifetime, at most 5 candidates, local confirmation, cancel and timeout. The session is in-memory only; process death cancels it and an expired or reused session is denied. Reject groups, channels, bots and unapproved candidates. Never authorize the first sender automatically. No background command listener.
4. Pairing protocol: before opening, call `getWebhookInfo`; `configured = true` is a conflict and must not be deleted. At session start, call `getUpdates` with `offset=-1`, `limit=1` to obtain the latest update ID, store it as `startUpdateId` (0 when no updates), and poll every 2 seconds with `offset=startUpdateId+1`, `limit=100`, `timeout=0`, `allowed_updates=["message"]`. Accept only `message.chat.type == "private"`, `message.from.is_bot == false`, `message.date >= session.startedAt` at second precision, and an explicit `/start`. Collect at most 5 candidates; do not confirm. A `409` from `getUpdates` is a shared-bot conflict: cancel the session, show `FailureKind.CONFLICT` and do not retry. On confirm or cancel, acknowledge consumed updates with `offset=maxSeenUpdateId+1`. Document that the session consumes bot-wide updates and that sequential pairing is a user procedure, not a technically enforced lock; concurrent polling by another device cannot be reliably detected.
5. Multiple recipients: list, approve, revoke independently; cap 20. Approval is persisted through `RecipientStore.upsertApproval(draft)`; the store resolves the identity, reuses a matching row (including a revoked one), allocates the generation and clears `revokedAt`. Revocation marks the row revoked, increments generation and emits `AuthorityChange.ApprovalRevoked` on the `AuthorityChangeBus`; P06's `DeliveryCoordinator.cancelInvalidated` consumes that change to cancel pending deliveries. In P03 there is no production queue yet, so the change is recorded and tested with a fake consumer. Re-approval requires a new local confirmation and increments generation again. Do not claim cross-device synchronization or global revocation.
6. Implement plain-text synthetic test transport: fixed fictional payload, gated by an approved private recipient, current token generation and local capability. Parse success, 429 `retry_after`, 403, 400, malformed responses and ambiguous I/O. No live network in CI.
7. Map failures safely: 401 invalid token, 403 blocked/forbidden, 400 invalid chat/request, 409 shared-bot conflict, 429 rate limit, 5xx transient, timeout/unknown acknowledgement ambiguous. Never log the token, chat ID or request URL path.

## Function contracts

| Symbol | Contract |
|---|---|
| `BotApiClient.validateIdentity(secret): Outcome<BotIdentity>` (suspend) | validated bot ID/username/display name only, safe failures |
| `BotApiClient.getWebhookInfo(secret): Outcome<WebhookInfo>` (suspend) | report only `configured`; never expose or delete the webhook URL |
| `BotApiClient.getUpdates(secret, offset, limit, timeout, allowedUpdates): Outcome<List<TelegramUpdate>>` (suspend) | bounded update read; typed 409 conflict; no token/chat logging |
| `TokenManager.replaceAfterValidation(secret, expectedGeneration: TokenGeneration): Outcome<TokenGeneration>` (suspend) | validate, then commit the token record plus new generation atomically or fail closed; old token remains on failure; `TokenGeneration(0)` expects no token; emits `AuthorityChange.TokenReplaced` on success |
| `TokenManager.current(): Outcome<TokenRecord>` (suspend) | scoped, closable record; token not printable; caller must close |
| `TokenAuthority.currentGeneration(): Outcome<TokenGeneration>` (suspend) | generation only; no token exposure; returns `TokenGeneration(0)` when no token exists; used by delivery authorization |
| `PairingCoordinator.begin(): Outcome<PairingSession>` (suspend) | explicit local action, one in-memory bounded session; webhook conflict checked; no auto approval |
| `PairingCoordinator.poll(session): Outcome<PairingSession>` (suspend) | bounded `getUpdates` every 2 s; private `/start` candidates only; 409/timeout surfaced |
| `PairingCoordinator.confirmLocally(session, candidate): Outcome<RecipientApproval>` (suspend) | verified local confirmation persisted through `RecipientStore.upsertApproval`; the store allocates the generation; recipient cap enforced; no group/channel |
| `PairingCoordinator.cancel(session)` (suspend) | invalidate pending candidate, acknowledge consumed updates, close session |
| `RecipientStore.revokeLocally(id): Outcome<AuthorityChange.ApprovalRevoked>` (suspend) | mark revoked, increment generation, emit the change on `AuthorityChangeBus`; P06 cancels pending deliveries; no later authorized delivery |
| `DestinationPolicy.check(approval, expectedGeneration): Outcome<Unit>` | deny missing, revoked or stale destination; pairing admits only private chats and stores them as `PrivateChatId`, so a non-private approval cannot be persisted |
| `NotificationTransport.send(notice, destination): SendOutcome` (suspend) | typed `SafeNotice` only; formats through the domain `NoticeFormatter`; verify `destination.expectedTokenGeneration` matches the current token before sending; bound text; success requires a valid acknowledgement; a formatting overflow is permanent `VERIFICATION`; no token in diagnostics |
| `SyntheticTestUseCase.run(destination): SendOutcome` (suspend) | fixed fictional `SafeNotice` only; uses `NotificationTransport.send`; no real communications |

`TelegramUpdate` and related JSON DTOs stay inside `:core:telegram`; only `PairingCandidate`, `PairingSession`, `BotIdentity` and `WebhookInfo` cross into the domain.

## Tests and exit

P03-01 mock API valid/invalid token and redacted errors; P03-02 group/channel/unknown candidate denied; P03-03 explicit local confirmation, expired/reused session denied; P03-04 multi-recipient independent revocation; P03-05 configured-webhook conflict, shared-bot `getUpdates` 409 and timeout; P03-06 mock synthetic send success, 429, 403, malformed and ambiguity; P03-07 token replacement atomic with generation, failed validation preserves old token, stale deliveries cancelled or made ambiguous. Pass software tests; optional owner-approved synthetic live test recorded separately.
