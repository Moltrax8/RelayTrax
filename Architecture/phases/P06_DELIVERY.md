# P06 — Durable delivery, retries and cancellation

Depends on P05. Owns generic delivery orchestration for approved minimized notices and synthetic test events. No new platform collection. Transport accepts only typed safe notices, never raw SMS.

## Files

`core/delivery/.../{DeliveryCoordinator,DeliveryWorker,RetryPolicy,DeliveryAuthorization,QueueScheduler,DeliveryStateMachine,DeliveryEvent}.kt`, `core/data/.../repository/RoomDeliveryRepository.kt`, `core/telegram/.../SafeNoticeFormatter.kt`, `core/delivery/src/test/`.

## Modules and ports

`:core:delivery` depends on `:core:domain` and `:core:data`, not `:core:telegram`. It consumes the `NotificationTransport` port introduced in P03; `:app` injects `TelegramTransport`. `SafeNoticeFormatter` stays in `:core:telegram` and is used by that implementation, not by delivery orchestration.

## Ordered steps

1. Define the state transition table: `PENDING`/`RETRYING` -> `SENDING` -> `SENT`/`RETRYING`/`FAILED`/`AMBIGUOUS`/`CANCELLED`; `PENDING`/`RETRYING` -> `CANCELLED`/`EXPIRED`; `AMBIGUOUS` -> `FAILED`/`CANCELLED` or an explicit confirmed retry. Terminal `SENT`/`FAILED`/`CANCELLED`/`EXPIRED` never silently becomes pending. A stale lease becomes `AMBIGUOUS` if an external request might have occurred.
2. Implement all-or-nothing fan-out: validate every destination and the queue cap in one transaction, insert the event and all destination rows, and return per-recipient results. Never partially fan out. Enforce unique `(event_id, approval_id)` and a 1,000 outstanding-delivery cap (`PENDING`, `SENDING`, `RETRYING`, `AMBIGUOUS`). A full queue returns `QUEUE_FULL`; never silently drop.
3. Implement transactional claim leases (2-minute lease, batch of 20) and compare-and-set completion. One active claim per row. Recover an expired lease as `AMBIGUOUS` when an external request might have occurred. Do not claim exactly-once delivery.
4. Implement the authorization guard at dequeue and immediately before dispatch. Validate current consent generation, approval generation, token generation, policy version, monitoring state and capability snapshot. Local stop/revoke cancels future sends; document that an in-flight accepted request may be irreversible.
5. Implement WorkManager network-constrained scheduling with unique work, bounded retry, server-directed wait, jitter and the 8-attempt/7-day budget. Avoid busy loops. Work input contains IDs, not payloads or tokens. Classify transient, permanent, ambiguous and cancelled outcomes. Ambiguous defaults to explicit user review rather than silent retry.
6. Add queue counters and structured safe diagnostics. Test synthetic multi-destination, restart, offline, concurrency, cancellation races and queue-full behavior with fake clock and mock transport.
7. Reconcile token generation at startup: any delivery whose `token_generation` differs from the current vault record is cancelled or marked for explicit review, never sent with the new token.

## Function contracts

| Symbol | Contract |
|---|---|
| `DeliveryCoordinator.enqueue(notice, recipients: List<DeliveryAuthority>): Outcome<FanoutResult>` | one transaction, current policy only, capacity check, no duplicate event/destination; all-or-nothing with per-recipient results |
| `DeliveryRepository.claimDue(now, leaseId, leaseDuration, limit): List<DeliveryRecord>` | atomic claim; expired/terminal rows not silently sent |
| `DeliveryAuthorization.check(record, current: AuthoritySnapshot): AuthorizationDecision` | matching authority tuple, feature enabled, permission, monitoring state and policy version; deny unknown |
| `DeliveryStateMachine.transition(current, event: DeliveryEvent): Outcome<DeliveryRecord>` | allowed transition only; stale lease completion rejected |
| `DeliveryRepository.complete(id, leaseId, outcome: SendOutcome): Outcome<Unit>` | compare-and-set against active claim; persist outcome |
| `RetryPolicy.next(record, now, serverDelay): RetryDecision` | bounded exponential delay, injected jitter, honor server wait; no retry beyond expiry/budget |
| `NotificationTransport.send(notice, destination: ApprovedDestination): SendOutcome` | typed `SafeNotice` only; bounded length; success requires valid acknowledgement |
| `DeliveryCoordinator.cancelInvalidated(change: AuthorityChange): Outcome<Int>` | cancel stale pending work; expose any in-flight ambiguity |
| `DeliveryWorker.doWork(): Result` | bounded batch, cancellation propagated, no plaintext secrets in worker inputs |
| `QueueScheduler.scheduleAt(nextDueAt)` | idempotent unique work; no independent competing loops |

## Tests and exit

P06-01 transactional enqueue/idempotency/full cap; P06-02 simultaneous claims and stale lease rejection; P06-03 offline/reconnect, process death and expired claim; P06-04 revoke/stop/token rotation and race before dispatch; P06-05 429/transient/permanent/ambiguity, expiry and attempt budget; P06-06 independent recipient outcomes and no raw secret payload/log; P06-07 multi-recipient fan-out all-or-nothing with per-recipient results and transactional queue cap. All pass. Record external delivery ambiguity explicitly.
