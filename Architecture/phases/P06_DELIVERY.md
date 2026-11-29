# P06 — Durable delivery, retries and cancellation

Depends on P05. Owns generic delivery orchestration for approved minimized notices and synthetic test events. No new platform collection. Transport accepts only typed safe notices, never raw SMS.

## Files

`core/delivery/.../{DeliveryCoordinator,DeliveryWorker,RetryPolicy,DeliveryAuthorization,QueueScheduler,DeliveryStateMachine,DeliveryEvent}.kt`, `core/domain/.../ports/{AuthorityProvider,JitterSource}.kt`, `core/data/.../repository/RoomDeliveryRepository.kt`, `core/delivery/src/test/`.

## Modules and ports

`:core:delivery` depends on `:core:domain` and `:core:data`, not `:core:telegram`. It consumes the `NotificationTransport` port introduced in P03; `:app` injects `TelegramTransport`. Formatting is the domain `NoticeFormatter`; there is no separate Telegram formatter.

## Ordered steps

1. Define the state transition table: `PENDING`/`RETRYING` -> `SENDING` -> `SENT`/`RETRYING`/`FAILED`/`AMBIGUOUS`/`CANCELLED`; `PENDING`/`RETRYING` -> `CANCELLED`/`EXPIRED`; `FAILED` -> `PENDING` on a confirmed manual retry; `AMBIGUOUS` -> `FAILED`/`CANCELLED` or `PENDING` on an explicit duplicate-risk-acknowledged manual retry. `SENT`/`CANCELLED`/`EXPIRED` never become pending. A stale lease becomes `AMBIGUOUS` if an external request might have occurred. Manual retry is `DeliveryCoordinator.retryManually`, increments `manualRetryCount` (max 3), resets `attempt` to 0, keeps the original `expiresAt`, and writes an audit entry. Single cancellation is `DeliveryCoordinator.cancel`; a `SENDING` row becomes `AMBIGUOUS`.
2. Implement all-or-nothing fan-out in `DeliveryRepository.enqueueAll(notice, authorities, now)`: validate every destination and the queue cap, insert the event if absent and all destination rows in one Room transaction, and return per-recipient results. Never partially fan out. An identical `(event_id, approval_id)` is idempotent and returns the existing row; a different payload for the same event ID is `CONFLICT` and rejects the whole fan-out. Enforce unique `(event_id, approval_id)` and a 1,000 outstanding-delivery cap (`PENDING`, `SENDING`, `RETRYING`, `AMBIGUOUS`). A full queue returns `QUEUE_FULL`; never silently drop.
3. Implement transactional claim leases (2-minute lease, batch of 20) and compare-and-set completion. One active claim per row. `recoverStale(now)` marks an expired lease `AMBIGUOUS` when an external request might have occurred and clears the lease; it never resends automatically. Do not claim exactly-once delivery.
4. Implement the authorization guard at dequeue and immediately before dispatch using `AuthorityProvider.snapshot(feature, approvalId)`. Validate current consent generation, approval generation, token generation, policy version, monitoring state and capability snapshot. Obtain fan-out recipients only from `AuthorityProvider.authorities(feature)`. The `ApprovedDestination` passed to transport carries `expectedTokenGeneration`; transport refuses to send if the current token generation differs. Local stop/revoke cancels future sends; document that an in-flight accepted request may be irreversible.
5. Implement WorkManager network-constrained scheduling with unique work, bounded retry, server-directed wait, injected `JitterSource` and the 8-attempt/7-day budget. Avoid busy loops. Work input contains IDs, not payloads or tokens. Classify transient, permanent, ambiguous and cancelled outcomes. Ambiguous defaults to explicit user review rather than silent retry.
6. Add queue counters and structured safe diagnostics. Test synthetic multi-destination, restart, offline, concurrency, cancellation races and queue-full behavior with fake clock and mock transport.
7. Reconcile token generation at startup through `TokenAuthority.currentGeneration()`: any delivery whose `token_generation` differs from the current vault record is cancelled or marked for explicit review, never sent with the new token. The same reconciliation runs after `AuthorityChange.TokenReplaced`.

## Function contracts

| Symbol | Contract |
|---|---|
| `DeliveryCoordinator.enqueue(notice, recipients: List<DeliveryAuthority>): Outcome<FanoutResult>` | one transaction through `DeliveryRepository.enqueueAll`, authorities obtained from `AuthorityProvider.authorities(feature)`, current policy only, capacity check, no duplicate event/destination; all-or-nothing with per-recipient results |
| `DeliveryRepository.enqueueAll(notice, authorities, now): Outcome<FanoutResult>` | Room transaction: event insert-if-absent, capacity check, all delivery rows; identical `(eventId, approvalId)` is idempotent; a different payload for the same event ID is `CONFLICT`; no partial fan-out |
| `DeliveryRepository.get(id): Outcome<DeliveryRecord>` | current row or `NOT_FOUND`; never fabricates state |
| `DeliveryRepository.claimDue(now, leaseId, leaseDuration, limit): List<DeliveryRecord>` | atomic claim; expired/terminal rows not silently sent |
| `DeliveryRepository.recoverStale(now): Outcome<Int>` | expired lease becomes `AMBIGUOUS` and is never auto-resent |
| `DeliveryRepository.cancelInvalidated(change, now): Outcome<Int>` | transactional cancellation by the explicit `AuthorityChange` mapping in `ARCHITECTURE.md`; `SENDING` becomes `AMBIGUOUS` |
| `DeliveryRepository.countOutstanding(): Int` | counts `PENDING`, `SENDING`, `RETRYING`, `AMBIGUOUS` inside the enqueue transaction |
| `DeliveryRepository.save(record, expectedUpdatedAt): Outcome<Unit>` | optimistic compare-and-set; rejects a stale edit |
| `AuthorityProvider.snapshot(feature, approvalId): Outcome<AuthoritySnapshot>` | current consent, approval, token generation, monitoring status, capability and policy version; deny unknown |
| `AuthorityProvider.authorities(feature): Outcome<List<DeliveryAuthority>>` | current approved recipients only; empty is a valid result; deny unknown feature |
| `DeliveryAuthorization.check(record, current: AuthoritySnapshot): AuthorizationDecision` | matching authority tuple, feature enabled, permission, monitoring state and policy version; deny unknown |
| `DeliveryStateMachine.transition(current, event: DeliveryEvent): Outcome<DeliveryRecord>` | allowed transition only; stale lease completion rejected; manual retry enforces the 3-retry budget and duplicate-risk acknowledgement |
| `DeliveryRepository.complete(id, leaseId, outcome: SendOutcome): Outcome<Unit>` | compare-and-set against active claim; persist outcome |
| `RetryPolicy.next(record, now, serverDelay): RetryDecision` | bounded exponential delay, injected `JitterSource`, honor server wait; no retry beyond expiry/budget |
| `NotificationTransport.send(notice, destination: ApprovedDestination): SendOutcome` | typed `SafeNotice` only; formats through `NoticeFormatter`; refuses a mismatched `expectedTokenGeneration`; formatting overflow is permanent `VERIFICATION`; success requires valid acknowledgement |
| `DeliveryCoordinator.retryManually(id, duplicateRiskAcknowledged): Outcome<DeliveryRecord>` | explicit user action; loads, validates, transitions and saves with the expected `updatedAt`; never resends a sent row |
| `DeliveryCoordinator.cancel(id): Outcome<Unit>` | pending/retrying becomes `CANCELLED`; sending becomes `AMBIGUOUS`; reports in-flight uncertainty |
| `DeliveryCoordinator.cancelInvalidated(change: AuthorityChange): Outcome<Int>` | consumes `AuthorityChangeBus`; delegates the explicit mapping to the repository; exposes any in-flight ambiguity |
| `DeliveryWorker.doWork(): Result` | bounded batch, cancellation propagated, no plaintext secrets in worker inputs |
| `QueueScheduler.scheduleAt(nextDueAt)` | idempotent unique work named `relaytrax-delivery`; no independent competing loops |

## Tests and exit

P06-01 transactional enqueue/idempotency/conflicting payload/full cap; P06-02 simultaneous claims and stale lease rejection; P06-03 offline/reconnect, process death and expired claim; P06-04 revoke/stop/token rotation, single cancel and race before dispatch; P06-05 429/transient/permanent/ambiguity, expiry, attempt budget, manual retry budget and duplicate-risk acknowledgement; P06-06 independent recipient outcomes and no raw secret payload/log; P06-07 multi-recipient fan-out all-or-nothing with per-recipient results and transactional queue cap. All pass. Record external delivery ambiguity explicitly.
