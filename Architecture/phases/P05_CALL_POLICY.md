# P05 — Call activity settings and minimized summary policy

Depends on P04. Owns consent-aware call summary types and UI. No recording or old call history. Platform capability gate in P08.

## Files

`core/domain/.../calls/{CallKind,UnsupportedCallCategory,CallCategoryMapper,CallSummaryInput,CallFieldPolicy,CallNoticePolicy,CallNoticeContext,CallLogWatermark}.kt`, `core/domain/.../format/NoticeFormatter.kt` (shared), `core/domain/.../model/PlatformNoticeEvent.kt` (shared), `app/.../feature/calls/{CallSettingsScreen,CallSettingsViewModel}.kt`, `core/domain/src/test/.../calls/`.

## Ordered steps

1. Model supported categories separately from unknown/unavailable. Map documented Android call-log types: incoming, outgoing, missed, rejected, blocked. Map voicemail, answered-externally and unknown platform values to `Unsupported` with `UnsupportedCallCategory`, not to an invented category. There is no `CallKind.UNKNOWN` in v1.
2. Add per-category settings and explicit optional field choices. Defaults minimize to category and duration; `SafeNotice.occurredAt` always carries the time, so there is no optional time field. `CATEGORY` is mandatory and cannot be disabled. Contact, number and SIM are independent opt-ins. Never infer a contact, number, SIM or call kind the platform did not provide.
3. Evaluate synthetic completed-call metadata only, with a new-only watermark and strict activation boundary. `CallSummaryInput.callLogId` is the platform row `_ID`; policy requires `callLogId > watermark.lastId` and `startedAt > watermark.lastDate`. A null watermark denies until the app records one. On first enable, record the current call-log watermark so no historical rows are imported. On permission loss/regain, reset the watermark to the current maximum and skip the gap. No raw call-history reader in this phase.
4. Require `READ_CALL_LOG` and `READ_PHONE_STATE` for the call feature. If `READ_CALL_LOG` is unavailable, disable the feature; do not infer direction or duration from phone state. `READ_CONTACTS` is optional and only used for an approved contact label.
5. Create a readable plain-text preview with the canonical `NoticeFormatter`; format timezone and duration, with missing duration distinct from zero. Preview and transport must produce the same text for the same `SafeNotice` and `ZoneId`. No phone data in analytics or test fixtures.
6. Reuse the P04 `PlatformNoticeSource` port and `PlatformNoticeEvent.Call`; provide a fake implementation only until P08. Integrate settings and preview. No audio recording permission or path.

## Function contracts

| Symbol | Contract |
|---|---|
| `CallCategoryMapper.map(platformCategory: Int): CategoryResult` | pure mapping of documented values; `Supported(CallKind)` or `Unsupported(UnsupportedCallCategory)`; voicemail/answered-externally/unknown explicit |
| `CallFieldPolicy.allowedFields(consent, capability, settings): Set<CallField>` | always includes `CATEGORY`; intersects optional selection with permission and available fields |
| `CallNoticePolicy.evaluate(input: CallSummaryInput, context: CallNoticeContext): NoticeDecision` | reject historical/inactive/unapproved/unsupported; require `callLogId` above the watermark; output minimized typed summary |
| `NoticeFormatter.format(notice: SafeNotice, zone: ZoneId): String` | shared canonical formatter; fixed labels, bounded safe text, `Unknown`/`Not included` not fabricated |
| `CallSettingsViewModel.setCategory(kind, enabled)` | local validated setting; unavailable kind cannot enable |
| `CallSettingsViewModel.setField(field, enabled)` | separate disclosure and approval for optional metadata; `CATEGORY` is read-only |

## Tests and exit

P05-01 every synthetic category and unknown mapping; P05-02 missing duration/contact/SIM distinct from zero; P05-03 permission denied and optional contacts unavailable; P05-04 activation boundary and consent revocation; P05-05 field minimization and formatting Unicode; P05-06 no historic import or recording path; P05-07 call feature disabled when call-log permission is unavailable, with no audio/recording permission or path. All pass. Actual platform support is not established by synthetic tests.
