# P08 — Visible monitoring lifecycle and optional reboot startup

Depends on P07 and the relevant P00 capability gate for production intake. Owns lifecycle integration, permission-safe adapters and diagnostics. Only supported platform mechanisms with explicit local consent; if unavailable, keep the feature disabled and document. No root, stealth, accessibility bypass, hidden API or protected-message extraction.

## Files

`core/domain/.../ports/{NotificationController,PermissionMonitor,MiuiDiagnostics}.kt`, `core/domain/.../policy/BootPolicy.kt`, `core/platform/.../{AndroidMonitoringController,AndroidPlatformNoticeSource,AndroidPermissionMonitor,AndroidNotificationController,AndroidMiuiDiagnostics,SmsReceiver,CallLogObserver,CallLogReconciliationWorker,MonitoringService,BootReceiver}.kt`, `app/.../lifecycle/MonitoringComposition.kt`, `app/src/main/AndroidManifest.xml`, `docs/MIUI_GUIDE.md`.

`MonitoringState`, `MonitoringIntent`, `MonitoringStatus`, `MonitoringController`, `PlatformNoticeSource`, `NoticeSession` and `PlatformNoticeEvent` were introduced in P01/P02/P04. P08 implements the Android controller and source and adds `NotificationController`, `PermissionMonitor`, `MiuiDiagnostics` and `BootPolicy`. `BootPolicy` is a pure domain policy, not a platform port.

## Ordered steps

1. Implement the state machine `INACTIVE`, `STARTING`, `ACTIVE`, `DEGRADED`, `STOPPING`, `BLOCKED`. Persist user intent separately from runtime health. On start require current feature consent at the current policy version, an approved local recipient, a current token, current permission, supported capability and a visible indicator. Show the indicator first; fail closed on unknown. `DEGRADED` means at least one enabled feature is healthy and at least one is blocked or delayed; if none is healthy, use `BLOCKED`. On app process start, if intent is `ACTIVE`, re-evaluate readiness and either resume, enter `DEGRADED`, or enter `BLOCKED`; never assume the prior runtime state.
2. Integrate supported user-authorized platform sources using documented Android contracts, conditional on actual P00 evidence. `AndroidPlatformNoticeSource.open` returns a `NoticeSession` whose `events` flow emits `PlatformNoticeEvent.Sms` or `PlatformNoticeEvent.Call`. Only minimized permitted data reaches domain policy; do not collect raw SMS contents or perform historical imports. Treat unavailable platform fields as unknown. Keep the synthetic adapter explicit and test-only.
   - SMS: a `SMS_RECEIVED` `BroadcastReceiver` parses only sender, timestamp and subscription metadata. It must not read, store or log the message body. For multipart broadcasts, take sender/timestamp from the first part and emit exactly one event; never concatenate or read bodies. Use `goAsync()` with a bounded coroutine; if the broadcast deadline is missed, drop with a safe diagnostic. Do not request `READ_SMS` and do not become the default SMS app.
   - Calls: a `ContentObserver` on `CallLog.Calls` plus `PhoneStateListener`/`TelephonyManager` for trigger and subscription metadata. Require `READ_CALL_LOG` and `READ_PHONE_STATE`; if call-log permission is unavailable, disable the call feature and do not infer direction/duration from phone state. Use `callLogId` and the new-only watermark and never import old rows. Contact lookup is optional and only for an approved contact label.
   - Degraded API 34+: `CallLogReconciliationWorker` queries only rows above the watermark every 15 minutes while `DEGRADED`; it uses the same policy and queue path and stops on user stop or readiness failure.
3. Connect the source flow to P04/P05 policies and the P06 queue in `MonitoringComposition`: collect `NoticeSession.events`, evaluate the matching policy, build a `SafeNotice`, and call `DeliveryCoordinator.enqueue`. No transport call and no direct queue write from a platform adapter. Stop invalidates authority, emits `AuthorityChange.MonitoringStopped`, cancels pending work, closes sources and clears the indicator. Permission loss disables the affected feature on the next authorization check and on app/service resume.
4. Implement the persistent visible monitoring notification with a local stop action. Use a foreground service declared with `android:foregroundServiceType="dataSync"` for the API 29 target, `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_DATA_SYNC` (API 34+) permissions, a low-importance ongoing channel and a stop `PendingIntent`. Request `POST_NOTIFICATIONS` on API 33+; if denied, monitoring is `BLOCKED`. On API 34+, handle the `dataSync` timeout by stopping the service, entering `DEGRADED`, keeping the SMS manifest receiver, scheduling the 15-minute call-log reconciliation worker and showing the degraded reason. Never restart the timed-out service in a loop, hide active status or label a suspended feature as active.
5. Optional reboot startup defaults off. `BootReceiver` checks the local preference, prior active intent, current approvals, capability and notification readiness through `BootPolicy`, which returns `Start` or `StayInactive(reasons)`. Respect force-stop and platform restrictions; no bypass. If readiness fails, remain inactive/blocked until local action and show the typed reasons.
6. Implement MIUI diagnostics and normal settings guidance for battery/autostart. Derive the MIUI label only from public build strings as in P00; do not read hidden system properties or claim a guaranteed always-on state. Measure screen-off, process death, reboot, permission revocation, offline, `dataSync` timeout and OS stop on the actual device if available. Separate emulator evidence.
7. Add P08-07 coverage for the foreground-service/notification permission and boot receiver on API 29 and the current target; no silent background start.

## Function contracts

| Symbol | Contract |
|---|---|
| `MonitoringController.startLocally(): Outcome<MonitoringState>` | P02 port, P08 Android implementation; explicit user action, all readiness gates, visible indicator first |
| `MonitoringController.stopLocally(): Outcome<Unit>` | prevent new collection/sends, emit `MonitoringStopped`, cancel invalidated queued work, close sources; report in-flight uncertainty |
| `MonitoringController.observe(): Flow<MonitoringStatus>` | runtime truth plus `startedAt`, not stored intention |
| `PlatformNoticeSource.open(approval: SourceApproval): Outcome<NoticeSession>` | P04 port, P08 Android implementation; supported permission/consent checked; minimized event flow only |
| `NoticeSession.events: Flow<PlatformNoticeEvent>` | one event per permitted SMS broadcast (multipart deduplicated) or new call row |
| `NoticeSession.close()` | idempotent release, no ongoing collection |
| `PermissionMonitor.observe(): Flow<CapabilitySnapshot>` | checked on resume, service start and before dispatch; fail closed and invalidate affected authority |
| `NotificationController.showActive(status: MonitoringStatus): Outcome<Unit>` | visible and truthful, includes stop action; fail if unavailable |
| `NotificationController.clear(): Outcome<Unit>` | idempotent removal after stop or block |
| `BootPolicy.evaluate(settings, priorIntent, readiness): BootDecision` | default off; deny missing approval/capability or incompatible OS state with typed reasons |
| `MiuiDiagnostics.snapshot(): DiagnosticReport` | documented observable status, unknown when unobservable, no hidden properties or bypass |
| `CallLogReconciliationWorker.runOnce(): Outcome<Int>` | degraded API 34+ path; new-only watermark, bounded batch, same policy/queue path |

## Tests and exit

P08-01 state transitions including `DEGRADED` and unavailable capability; P08-02 stop/revoke races, active indicator, no bypass; P08-03 reboot default-off/on/denied with typed reasons; P08-04 synthetic source integration new-only and multipart deduplication; P08-05 actual Redmi screen-off, OS restrictions, force-stop and reboot; P08-06 actual device owner-consented synthetic new-event tests, verify no raw content or past history; P08-07 foreground-service/notification permission, `dataSync` timeout degradation and boot-receiver behavior on API 29 and current target. Software gate P08-01..04 and P08-07; P08-05/06 mandatory for release support claim. No hardware evidence = blocked, not verified.
