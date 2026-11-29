# P07 — History, statistics, retention and settings

Depends on P06. Owns complete local activity/history and settings screens. No remote queries or settings export/import.

## Files

`app/.../feature/history/{HistoryScreen,HistoryViewModel,HistoryDetailScreen,HistoryFilter}.kt`, `app/.../feature/settings/{SettingsScreen,SettingsViewModel}.kt`, `core/data/.../repository/RoomHistoryStore.kt`, `core/delivery/.../RetentionWorker.kt`, `core/domain/.../policy/RetentionPolicy.kt`.

## Ordered steps

1. Define a paginated local history projection with delivery state, feature, safe timestamp, device label and sanitized error. Do not expose token, chat ID, phone number or message bodies. Filter by feature/state/date. Text search is limited to safe metadata (feature/state/device label); v1 does not search encrypted notice payloads. Pagination is stable by `(occurred_at, id)` with an opaque cursor.
2. Implement dashboard statistics using database queries: `sent` means acknowledged, `ambiguous` is distinct, `pending`/`retrying`/`failed`/`cancelled`/`expired` are separate. Do not present pending as sent or global statistics from local data.
3. Implement retry review and cancellation/deletion confirmations. Retry only `FAILED` or `AMBIGUOUS` records when current authorization permits and the delivery is not expired/revoked. An ambiguous retry requires explicit duplicate-risk confirmation. Retry is a new attempt with audit, not a rewrite of sent evidence. Clearing history does not quietly delete pending or ambiguous work; show explicit choices and effects.
4. Implement retention 7/30/90/180 days, default 30; expire pending deliveries at 7 days with a visible result. Remove orphaned events transactionally; never purge an event with an active lease or unresolved delivery. Audit retention is 30 days; update history is 30 days. Explain that deletion is local only and does not recall delivered Telegram messages.
5. Complete settings: theme, device label, phone region, optional app lock, startup toggle default off, retention, privacy/license, diagnostics and updater entry. Disable unavailable features with a reason. No export/import.
6. Apply the lock route matrix: history, settings and destination changes are guarded when enabled; emergency stop remains reachable. Lock state fails closed after process recreation.

## Function contracts

| Symbol | Contract |
|---|---|
| `HistoryStore.page(filter: HistoryFilter, cursor: Cursor?, limit: Int): Page<HistoryItem>` | bounded stable order by time/id, safe projection, opaque cursor |
| `HistoryStore.observeStats(): Flow<LocalStats>` | counts by state, ambiguity tracked, local scope |
| `HistoryViewModel.requestRetry(id)` | explicit confirmation and authorization check; no retry of sent/cancelled/expired/revoked |
| `HistoryViewModel.cancel(id)` | safe local cancellation of pending/retrying work; report in-flight uncertainty |
| `HistoryStore.clearTerminal(before): Outcome<Int>` | transactional terminal-only deletion; preserve pending and ambiguous |
| `RetentionPolicy.evaluate(row: RetentionCandidate, now, settings): RetentionDecision` | distinguish expiry from deletion; no active-lease purge |
| `RetentionWorker.runOnce(): Outcome<RetentionReport>` | transactional bounded cleanup, safe counts |
| `SettingsViewModel.setRetention(days)` | validate allowed values, schedule cleanup |
| `SettingsViewModel.setAutostart(enabled)` | local preference only; no immediate activation side effect |

## Tests and exit

P07-01 stable pagination/filter/empty state; P07-02 correct stats including ambiguity; P07-03 clear history preserves pending and ambiguous; P07-04 retention boundaries and orphan cleanup; P07-05 retry denied after revocation and lock access rules; P07-06 settings persistence/theme/accessibility. All pass.
