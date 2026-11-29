# P05 — Call activity settings and minimized summary policy

Depends on P04. Owns consent-aware call summary types and UI. No recording or old call history. Platform capability gate in P08.

## Files

`core/domain/.../calls/{UnsupportedCallCategory,CategoryResult,CallCategoryMapper,CallSummaryInput,CallFieldPolicy,CallNoticePolicy,CallNoticeContext,CallLogWatermark}.kt`, `core/domain/.../ports/CallLogWatermarkStore.kt`, the P03 `NoticeFormatter` (shared; no second formatter), `core/domain/.../model/PlatformNoticeEvent.kt` (adds the `Call` variant), `core/data/.../repository/DataStoreCallLogWatermarkStore.kt`, `app/.../feature/calls/{CallSettingsScreen,CallSettingsViewModel}.kt`, `core/domain/src/test/.../calls/`.

`CallKind`, `CallField`, `SafeNotice`, `CallFields` and `EventIdentity` are introduced in P01 (`CallKind` and `CallField` live in the P01 `Call` model file). `PlatformNoticeEvent` is introduced in P04; this phase adds `PlatformNoticeEvent.Call`.

## Ordered steps

1. Model supported categories separately from unknown/unavailable. Map documented Android call-log types: incoming, outgoing, missed, rejected, blocked. Map voicemail, answered-externally and unknown platform values to `Unsupported` with `UnsupportedCallCategory`, not to an invented category. There is no `CallKind.UNKNOWN` in v1.
2. Add per-category settings and explicit optional field choices. Defaults minimize to category and duration: `callCategories` is empty until the user opts in, and `callFields` is `CATEGORY` plus `DURATION`. `SafeNotice.occurredAt` always carries the time, so there is no optional time field. `CATEGORY` is mandatory and cannot be disabled. Contact, number and SIM are independent opt-ins. `CallFieldPolicy.allowedFields` receives the fields this event actually supplied, so `CallFields.includedFields` can distinguish `Not included` from an approved-but-unavailable `Unknown`. Never infer a contact, number, SIM or call kind the platform did not provide.
3. Evaluate synthetic completed-call metadata only, with a new-only watermark and strict activation boundary. `CallSummaryInput.eventId` is produced by `EventIdentity.call(deviceId, callLogId)` so repeated observer callbacks are idempotent. `CallSummaryInput.callLogId` is the platform row `_ID`; policy requires `callLogId > watermark.lastId` and `startedAt > watermark.lastDate`. A null watermark denies until the app records one. The activation boundary is `max(consent.grantedAt, monitoringStartedAt)`; a null input denies. Deny an event whose `startedAt` is more than 5 minutes in the future (clock skew). P08 initializes the watermark on first enable by recording the current call-log maximum, so no historical rows are imported; if the call log is empty, it records `CallLogWatermark(0, Instant.EPOCH)` because no rows existed. P05 defines the store and policy and tests them with a fake. Until a watermark exists, policy denies. On permission loss/regain, P08 advances the watermark to the current maximum and skips the gap. `advance` is monotonic and never moves backwards. `DataStoreCallLogWatermarkStore` is an adapter over the P01 `SettingsStore` watermark fields; it never creates a second persisted copy. No raw call-history reader in this phase.
4. Require `READ_CALL_LOG` and `READ_PHONE_STATE` for the call feature. If `READ_CALL_LOG` is unavailable, disable the feature; do not infer direction or duration from phone state. `READ_CONTACTS` is optional and only used for an approved contact label.
5. Create a readable plain-text preview with the canonical `NoticeFormatter`; format timezone and duration, with missing duration distinct from zero. Preview and transport must produce the same text for the same `SafeNotice` and `ZoneId`. A formatter overflow is shown as a typed error, never truncated. No phone data in analytics or test fixtures.
6. Reuse the P04 `PlatformNoticeSource` port and add the `PlatformNoticeEvent.Call` variant; provide a fake implementation only until P08. Integrate settings and preview. No audio recording permission or path.

## Function contracts

| Symbol | Contract |
|---|---|
| `CallCategoryMapper.map(platformCategory: Int): CategoryResult` | pure mapping of documented values; `Supported(CallKind)` or `Unsupported(UnsupportedCallCategory)`; voicemail/answered-externally/unknown explicit |
| `CallFieldPolicy.allowedFields(consent, capability, settings, availableFields: Set<CallField>): Set<CallField>` | always includes `CATEGORY`; intersects optional selection with permission and the fields this event actually supplied; output becomes `CallFields.includedFields` |
| `CallNoticePolicy.evaluate(input: CallSummaryInput, context: CallNoticeContext): NoticeDecision` | reject historical/inactive/unapproved/unsupported/stale-policy/future-skew; require a non-null watermark and `callLogId > lastId`; require `startedAt` after the activation boundary and no more than 5 minutes ahead of `context.now`; output minimized typed summary |
| `NoticeFormatter.format(notice: SafeNotice, zone: ZoneId): Outcome<String>` | shared canonical formatter; fixed labels, bounded safe text, `Unknown`/`Not included` not fabricated; overflow is a typed failure |
| `CallLogWatermarkStore.read(): CallLogWatermark?` (suspend) | current persisted watermark; null means not initialized |
| `CallLogWatermarkStore.advance(next: CallLogWatermark): Outcome<CallLogWatermark>` (suspend) | monotonic max only; returns the stored watermark, ignoring an older input; concurrent observers cannot move it backwards; permission regain advances to the current maximum |
| `CallSettingsViewModel.setCategory(kind, enabled)` | local validated setting; unavailable kind cannot enable |
| `CallSettingsViewModel.setField(field, enabled)` | separate disclosure and approval for optional metadata; `CATEGORY` is read-only |

## Tests and exit

P05-01 every synthetic category and unsupported/unknown mapping with no invented kind; P05-02 missing duration/contact/SIM distinct from zero; P05-03 permission denied and optional contacts unavailable; P05-04 activation boundary, future-event skew, null and empty-log watermark, stale policy version and consent revocation; P05-05 field minimization, `includedFields` unknown-versus-not-included and formatter overflow; P05-06 no historic import or recording path; P05-07 call feature disabled when call-log permission is unavailable, with no audio/recording permission or path. All pass. Actual platform support is not established by synthetic tests.
