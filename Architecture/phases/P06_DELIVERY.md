# P06 — Durable delivery, retries and cancellation

Depends on P05. Owns generic delivery orchestration for approved minimized notices and synthetic test events. No new platform collection. Transport accepts only typed safe notices, never raw SMS.

## Files

`core/delivery/.../{DeliveryCoordinator,DeliveryWorker,RetryPolicy,DeliveryAuthorization,QueueScheduler,DeliveryStateMachine,DeliveryEvent}.kt`, `core/domain/.../ports/{AuthorityProvider,JitterSource}.kt`, `core/data/.../repository/RoomDeliveryRepository.kt`, `core/delivery/src/test/`.

`AmbiguousResolution` lives in `DeliveryEvent.kt`; `RetryDecision` in `RetryPolicy.kt`; `AuthorizationDecision` in `DeliveryAuthorization.kt`.

## Modules and ports

`:core:delivery` depends on `:core:domain` only, not `:core:data` or `:core:telegram`. It consumes the `NotificationTransport` port introduced in P03 and the repository ports; `:app` injects `TelegramTransport` and the Room implementations. Formatting is the domain `NoticeFormatter`; there is no separate Telegram formatter.

## Ordered steps

1. Define the state transition table: `PENDING`/`RETRYING` -> `SENDING` -> `SENT`/`RETRYING`/`FAILED`/`AMBIGUOUS`; `PENDING`/`RETRYING` -> `CANCELLED`/`EXPIRED`; `SENDING` never becomes `CANCELLED` directly (a cancel becomes `AMBIGUOUS`); `FAILED` -> `PENDING` on a confirmed manual retry; `AMBIGUOUS` -> `FAILED`/`CANCELLED` only through explicit `resolveAmbiguous`, or -> `PENDING` on an explicit duplicate-risk-acknowledged manual retry. `SENT`/`CANCELLED`/`EXPIRED` never become pending. A stale lease becomes `AMBIGUOUS` if an external request might have occurred. Manual retry is `DeliveryCoordinator.retryManually`, increments `manualRetryCount` (max 3), resets `attempt` to 0, keeps the original `expiresAt`, and writes an audit entry. Ambiguous resolution is `DeliveryCoordinator.resolveAmbiguous`, never sends, and writes an audit entry. Single cancellation is `DeliveryCoordinator.cancel`; a `SENDING` row becomes `AMBIGUOUS`.
2. Implement all-or-nothing fan-out in `DeliveryRepository.enqueueAll(notice, authorities, now)`: validate every destination and the queue cap, insert the event if absent and all destination rows in one Room transaction, and return per-recipient results. Never partially fan out. `DeliveryCoordinator.enqueue(notice)` obtains authorities from `AuthorityProvider.authorities(notice.feature)`; an empty list returns `FanoutResult.Rejected` with `FailureKind.NO_RECIPIENT` and inserts nothing. Delegate the event insert to `EventRepository.insertIfAbsent` inside the same transaction; production code must not call it separately. An identical `(event_id, approval_id)` is idempotent and returns the existing row; a different payload for the same event ID is `CONFLICT` and rejects the whole fan-out as `FanoutResult.Rejected` with `FailureKind.CONFLICT`, even though the delegated `insertIfAbsent` reports `Outcome.Failure` with `FailureKind.CONFLICT`. Enforce unique `(event_id, approval_id)` and a 1,000 outstanding-delivery cap (`PENDING`, `SENDING`, `RETRYING`, `AMBIGUOUS`). A full queue returns `FanoutResult.Rejected` with `FailureKind.QUEUE_FULL`; never silently drop.
3. Implement transactional claim leases (2-minute lease, batch of 20) and compare-and-set completion. One active claim per row. `recoverStale(now)` marks an expired lease `AMBIGUOUS` when an external request might have occurred and clears the lease; it never resends automatically. Do not claim exactly-once delivery.
4. Implement the authorization guard at dequeue and immediately before dispatch using `AuthorityProvider.snapshot(feature, approvalId)`. Validate current consent generation, approval generation, token generation, policy version, monitoring state and capability snapshot. Obtain fan-out recipients only from `AuthorityProvider.authorities(feature)`. The `ApprovedDestination` passed to transport carries `expectedTokenGeneration`; transport refuses to send if the current token generation differs. Local stop/revoke cancels future sends; document that an in-flight accepted request may be irreversible.
5. Implement WorkManager network-constrained scheduling with unique work, bounded retry, server-directed wait, injected `JitterSource` and the 8-attempt/7-day budget. Avoid busy loops. Work input contains IDs, not payloads or tokens. Classify transient, permanent, ambiguous and cancelled outcomes. Ambiguous defaults to explicit user review rather than silent retry.
6. Add queue counters and structured safe diagnostics. Test synthetic multi-destination, restart, offline, concurrency, cancellation races and queue-full behavior with fake clock and mock transport.
7. Reconcile token generation at startup through `TokenAuthority.currentGeneration()`: any delivery whose `token_generation` differs from the current vault record is cancelled, and a `SENDING` row becomes `AMBIGUOUS`; it is never sent with the new token. The same reconciliation runs after `AuthorityChange.TokenReplaced`.

## Function contracts

| Symbol | Contract |
|---|---|
| `DeliveryCoordinator.enqueue(notice: SafeNotice): Outcome<FanoutResult>` (suspend) | obtains authorities from `AuthorityProvider.authorities(notice.feature)`, revalidates every entry, then calls `DeliveryRepository.enqueueAll`; an empty list is `FanoutResult.Rejected` with `FailureKind.NO_RECIPIENT`; current policy only, capacity check, no duplicate event/destination; all-or-nothing with per-recipient results |
| `DeliveryRepository.enqueueAll(notice, authorities, now): Outcome<FanoutResult>` (suspend) | Room transaction: event insert-if-absent through `EventRepository.insertIfAbsent`, capacity check, all delivery rows; empty authorities are `FanoutResult.Rejected` with `FailureKind.NO_RECIPIENT`; identical `(eventId, approvalId)` is idempotent; a different payload for the same event ID becomes `FanoutResult.Rejected` with `FailureKind.CONFLICT`; no partial fan-out |
| `DeliveryRepository.get(id): Outcome<DeliveryRecord>` (suspend) | current row or `NOT_FOUND`; never fabricates state |
| `DeliveryRepository.claimDue(now, leaseId, leaseDuration, limit): List<DeliveryRecord>` (suspend) | atomic claim; expired/terminal rows not silently sent |
| `DeliveryRepository.recoverStale(now): Outcome<Int>` (suspend) | expired lease becomes `AMBIGUOUS` and is never auto-resent |
| `DeliveryRepository.cancelInvalidated(change, now): Outcome<Int>` (suspend) | transactional cancellation by the explicit `AuthorityChange` mapping in `ARCHITECTURE.md`; `SENDING` becomes `AMBIGUOUS` |
| `DeliveryRepository.countOutstanding(): Int` (suspend) | counts `PENDING`, `SENDING`, `RETRYING`, `AMBIGUOUS` inside the enqueue transaction |
| `DeliveryRepository.save(record, expectedUpdatedAt): Outcome<Unit>` (suspend) | optimistic compare-and-set; rejects a stale edit |
| `AuthorityProvider.snapshot(feature, approvalId): Outcome<AuthoritySnapshot>` (suspend) | current consent, approval, token generation, monitoring status, capability and policy version; deny unknown |
| `AuthorityProvider.authorities(feature): Outcome<List<DeliveryAuthority>>` (suspend) | current approved recipients only; empty is a valid result; deny unknown feature |
| `DeliveryAuthorization.check(record: DeliveryRecord, current: AuthoritySnapshot): AuthorizationDecision` | `record.feature` matches `current.feature`, matching authority tuple, feature enabled, permission, monitoring state and policy version; `DEGRADED` is allowed only when the feature's own capability is ready; `INACTIVE`, `STARTING`, `STOPPING` and `BLOCKED` deny; deny unknown |
| `DeliveryStateMachine.transition(current, event: DeliveryEvent, now: Instant): Outcome<DeliveryRecord>` | allowed transition only; stale lease completion rejected; manual retry enforces the 3-retry budget and duplicate-risk acknowledgement and clears `ambiguity`; ambiguous resolution accepts only `MARK_FAILED`/`MARK_CANCELLED` and clears `ambiguity`; stamps `updatedAt`/`nextDueAt` from `now` |
| `DeliveryRepository.complete(id, leaseId, outcome: SendOutcome): Outcome<Unit>` (suspend) | compare-and-set against active claim; persist outcome |
| `RetryPolicy.next(record, now, serverDelay): RetryDecision` | bounded exponential delay, injected `JitterSource`, honor server wait; no retry beyond expiry/budget |
| `NotificationTransport.send(notice, destination: ApprovedDestination): SendOutcome` (suspend) | typed `SafeNotice` only; formats through `NoticeFormatter`; refuses a mismatched `expectedTokenGeneration`; formatting overflow is permanent `VERIFICATION`; success requires valid acknowledgement |
| `DeliveryCoordinator.retryManually(id, duplicateRiskAcknowledged): Outcome<DeliveryRecord>` (suspend) | explicit user action; loads, validates, transitions and saves with the expected `updatedAt`; never resends a sent row |
| `DeliveryCoordinator.resolveAmbiguous(id, resolution: AmbiguousResolution): Outcome<DeliveryRecord>` (suspend) | explicit local review; `AMBIGUOUS` only; `MARK_FAILED` -> `FAILED`, `MARK_CANCELLED` -> `CANCELLED`; never sends; writes an audit entry |
| `DeliveryCoordinator.cancel(id): Outcome<Unit>` (suspend) | pending/retrying becomes `CANCELLED`; sending becomes `AMBIGUOUS`; reports in-flight uncertainty |
| `DeliveryCoordinator.cancelInvalidated(change: AuthorityChange): Outcome<Int>` (suspend) | consumes `AuthorityChangeBus`; delegates the explicit mapping to the repository; exposes any in-flight ambiguity |
| `DeliveryWorker.doWork(): Result` (suspend) | bounded batch, cancellation propagated, no plaintext secrets in worker inputs |
| `QueueScheduler.scheduleAt(nextDueAt)` (suspend) | idempotent unique work named `relaytrax-delivery`; no independent competing loops |

## Tests and exit

P06-01 transactional enqueue/idempotency/conflicting payload/full cap/empty recipient set; P06-02 simultaneous claims and stale lease rejection; P06-03 offline/reconnect, process death and expired claim; P06-04 revoke/stop/token rotation, single cancel and race before dispatch; P06-05 429/transient/permanent/ambiguity, expiry, attempt budget, manual retry budget, duplicate-risk acknowledgement and explicit ambiguous resolution; P06-06 independent recipient outcomes and no raw secret payload/log; P06-07 multi-recipient fan-out all-or-nothing with per-recipient results and transactional queue cap. All pass. Record external delivery ambiguity explicitly.
