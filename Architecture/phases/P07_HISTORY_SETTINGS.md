# P07 — History, statistics, retention and settings

Depends on P06. Owns complete local activity/history and settings screens. No remote queries or settings export/import.

## Files

`app/.../feature/history/{HistoryScreen,HistoryViewModel,HistoryDetailScreen}.kt`, `app/.../feature/settings/{SettingsScreen,SettingsViewModel}.kt` (the domain `HistoryFilter` is introduced in P01), `core/data/.../repository/{RoomHistoryStore,RoomRetentionStore}.kt`, `core/delivery/.../RetentionWorker.kt`, `core/domain/.../policy/RetentionPolicy.kt`.

## Ordered steps

1. Define a paginated local history projection with delivery state, feature, safe timestamp, device label, decrypted recipient display label and sanitized error. Do not expose token, chat ID, phone number or message bodies. Filter by feature/state/date. Text search is limited to safe metadata (feature/state/device label); v1 does not search encrypted notice payloads. Pagination is stable by `(occurred_at, delivery_id)` with an opaque cursor; the cursor is not a raw ID. `HistoryItem.canRetry` is a UI hint derived from state, expiry and `manualRetryCount`; the retry action must revalidate authorization through `DeliveryCoordinator`.
2. Implement dashboard statistics using database queries: `sent` means acknowledged, `ambiguous` is distinct, and `pending`/`sending`/`retrying`/`failed`/`cancelled`/`expired` are separate. `total` equals the sum. Do not present pending as sent or global statistics from local data.
3. Implement retry review and cancellation/deletion confirmations. Retry only `FAILED` or `AMBIGUOUS` records when current authorization permits, the delivery is not expired/revoked, and `manualRetryCount < 3`. An ambiguous retry requires explicit duplicate-risk confirmation. Retry calls `DeliveryCoordinator.retryManually`; cancellation calls `DeliveryCoordinator.cancel`. An `AMBIGUOUS` row can also be resolved as failed or cancelled through `DeliveryCoordinator.resolveAmbiguous`; the UI must require explicit confirmation and must not offer resolution for any other state. Retry is a new audited attempt that resets the automatic attempt count, not a rewrite of sent evidence. Clearing history does not quietly delete pending or ambiguous work; show explicit choices and effects.
4. Implement retention 7/30/90/180 days, default 30; expire pending deliveries at 7 days with a visible result. Apply the retention table in `ARCHITECTURE.md`: terminal rows age out, ambiguous rows stay until resolved, unreferenced events age out after `retentionDays`, and an active lease is never purged; a `SENDING` row is never expired or deleted. `RetentionWorker` uses `RetentionStore.nextBatch`/`apply`; audit retention is 30 days; update history is 30 days. Explain that deletion is local only and does not recall delivered Telegram messages.
5. Complete settings: theme, device label, phone region, optional app lock and lock timeout, startup toggle default off, retention, privacy/license and consent review, diagnostics and updater entry. Disable unavailable features with a reason. No export/import.
6. Apply the lock route matrix in `ARCHITECTURE.md`: history, settings, rules, call settings, destinations and updates are guarded when enabled; the dashboard and emergency stop remain reachable. Lock state fails closed after process recreation and deep links cannot bypass it.

## Function contracts

| Symbol | Contract |
|---|---|
| `HistoryStore.page(filter: HistoryFilter, cursor: Cursor?, limit: Int): Page<HistoryItem>` (suspend) | bounded stable order by `(occurredAt, deliveryId)`, safe projection including recipient label, opaque cursor |
| `HistoryStore.observeStats(): Flow<LocalStats>` | counts by every state including `SENDING`, ambiguity tracked, total equals the sum |
| `HistoryViewModel.requestRetry(id)` | explicit confirmation, authorization check, `manualRetryCount < 3`, not expired/revoked; calls `DeliveryCoordinator.retryManually`; no retry of sent/cancelled/expired |
| `HistoryViewModel.resolveAmbiguous(id, resolution)` | explicit confirmation; only `AMBIGUOUS` rows; calls `DeliveryCoordinator.resolveAmbiguous`; no send |
| `HistoryViewModel.cancel(id)` | calls `DeliveryCoordinator.cancel`; safe local cancellation of pending/retrying work; reports in-flight uncertainty |
| `HistoryStore.clearTerminal(before): Outcome<Int>` (suspend) | transactional terminal-only deletion; preserve pending, sending, retrying and ambiguous |
| `RetentionPolicy.evaluate(row: RetentionCandidate, now, settings): RetentionDecision` | one decision per `recordId`; terminal deliveries age from `updatedAt`, events from `createdAt`, audit/update rows supply `occurredAt` as `updatedAt`; no active-lease purge; ambiguous rows never auto-delete |
| `RetentionWorker.runOnce(): Outcome<RetentionReport>` (suspend) | pulls bounded batches from `RetentionStore.nextBatch`, applies `RetentionStore.apply`, reports safe counts |
| `SettingsViewModel.setTheme(mode)` | persist a validated `ThemeMode`; no restart required |
| `SettingsViewModel.setDeviceLabel(label)` | normalize and validate 1-64 characters; no hardware identifier |
| `SettingsViewModel.setPhoneRegion(region)` | validate ISO 3166-1 alpha-2 or null; changing it does not rewrite existing rules |
| `SettingsViewModel.setRetention(days)` | validate allowed values, persist, and reschedule `RetentionWorker` |
| `SettingsViewModel.setAutostart(enabled)` | local preference only; no immediate activation side effect |
| `SettingsViewModel.setAppLock(enabled, method: LockMethod?)` | delegates the local validated change to `AppLockController`; `method` is required when enabling and must be null when disabling; the controller persists settings and clears the lock session on disable; no insecure fallback |
| `SettingsViewModel.setLockTimeout(timeout)` | persist a validated `LockTimeout` through `SettingsStore`; `AppLockController` reads it on the next `onBackground()`; default `IMMEDIATE` |

## Tests and exit

P07-01 stable pagination/filter/empty state; P07-02 correct stats including ambiguity; P07-03 clear history preserves pending and ambiguous; P07-04 retention boundaries, `recordId` batching, active-lease protection and orphan cleanup; P07-05 retry denied after revocation, manual-retry budget, ambiguous resolution, single cancel and lock access rules; P07-06 settings persistence/theme/device label/phone region/app lock/lock timeout/accessibility. All pass.
