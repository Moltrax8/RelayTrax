# P05 — Call activity settings and minimized summary policy

Depends on P04. Owns consent-aware call summary types and UI. No recording or old call history. Platform capability gate in P08.

## Files

`core/domain/.../calls/{CallKind,CallCategoryMapper,CallSummaryInput,CallFieldPolicy,CallNoticePolicy,CallNoticeFormatter,CallNoticeContext,CallLogWatermark}.kt`, `app/.../feature/calls/{CallSettingsScreen,CallSettingsViewModel}.kt`, `core/domain/src/test/.../calls/`.

## Ordered steps

1. Model supported categories separately from unknown/unavailable. Map documented Android call-log types: incoming, outgoing, missed, rejected, blocked. Map voicemail, answered-externally and unknown platform values to `Unsupported`, not to an invented category. `CallKind.UNKNOWN` exists for explicit withheld/unknown display but is not produced by the v1 mapper.
2. Add per-category settings and explicit optional field choices. Defaults minimize to category, time and duration if available. Contact, number and SIM are independent opt-ins. Never infer a contact, number, SIM or call kind the platform did not provide.
3. Evaluate synthetic completed-call metadata only, with a new-only watermark and strict activation boundary. On first enable, record the current call-log watermark so no historical rows are imported. On permission loss/regain, reset the watermark to the current maximum and skip the gap. No raw call-history reader in this phase.
4. Require `READ_CALL_LOG` and `READ_PHONE_STATE` for the call feature. If `READ_CALL_LOG` is unavailable, disable the feature; do not infer direction or duration from phone state. `READ_CONTACTS` is optional and only used for an approved contact label.
5. Create a readable plain-text preview; format timezone and duration, with missing duration distinct from zero. No phone data in analytics or test fixtures.
6. Create the platform input port for permitted completed events, fake implementation only until P08. Integrate settings and preview. No audio recording permission or path.

## Function contracts

| Symbol | Contract |
|---|---|
| `CallCategoryMapper.map(platformCategory: Int): CategoryResult` | pure mapping of documented values; `Supported(CallKind)` or `Unsupported(reason)`; unknown/voicemail/answered-externally explicit |
| `CallFieldPolicy.allowedFields(consent, capability, settings): Set<CallField>` | intersection of explicit selection, permission and available fields |
| `CallNoticePolicy.evaluate(input: CallSummaryInput, context: CallNoticeContext): NoticeDecision` | reject historical/inactive/unapproved/unsupported; output minimized typed summary |
| `CallNoticeFormatter.format(summary, deviceLabel, zone: ZoneId): String` | fixed labels, bounded safe text, `Unknown`/`Not included` not fabricated |
| `CallSettingsViewModel.setCategory(kind, enabled)` | local validated setting; unavailable kind cannot enable |
| `CallSettingsViewModel.setField(field, enabled)` | separate disclosure and approval for additional metadata |

## Tests and exit

P05-01 every synthetic category and unknown mapping; P05-02 missing duration/contact/SIM distinct from zero; P05-03 permission denied and optional contacts unavailable; P05-04 activation boundary and consent revocation; P05-05 field minimization and formatting Unicode; P05-06 no historic import or recording path; P05-07 call feature disabled when call-log permission is unavailable, with no audio/recording permission or path. All pass. Actual platform support is not established by synthetic tests.
