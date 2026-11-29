# P04 — SMS rule management and metadata-only notice policy

Depends on P03. Owns rule editing and pure policy for permitted synthetic new SMS notices. No raw message or OTP forwarding; no inbox import. Production platform integration is gated by P08.

## Files

`core/domain/.../sms/{SenderNormalizer,SenderRuleValidator,SmsNoticeInput,SmsNoticePolicy,SmsNoticeContext}.kt`, `core/domain/.../model/{NoticeDecision,DenialReason,PlatformNoticeEvent,SourceApproval}.kt`, `core/domain/.../ports/{PlatformNoticeSource,NoticeSession}.kt`, `core/data/.../repository/RoomSmsRuleStore.kt`, `app/.../feature/rules/{RulesScreen,RuleEditor,RulesViewModel}.kt`, `core/domain/src/test/.../sms/`.

Shared sender types (`SenderInput`, `SenderKindHint`, `SenderKey`, `SenderRule`, `SenderRuleDraft`) and `EventIdentity` are introduced in P01. `PlatformNoticeEvent` is a sealed interface introduced here with the `Sms` variant; P05 adds the `Call` variant in the same package and module. `NoticeFormatter` is introduced in P03 and reused here for the preview; do not create a second formatter.

## Ordered steps

1. Define exact sender semantics:
   - `SenderKeyKind = E164 | SHORT_CODE | ALPHANUMERIC`.
   - Numeric phone numbers use libphonenumber with a documented region context. `+`-prefixed input is parsed globally; local input requires `Settings.phoneRegion` or the receiving SIM country. Require a valid number and store canonical E.164. Never match by a short suffix.
   - Short codes are 3-8 digits and are stored exactly as digits. Because a 3-8 digit local input is ambiguous with a phone number, the UI must require the user to choose "short code" or "phone number" when no `+` is present; `AUTO` rejects that ambiguity.
   - Alphanumeric senders use Unicode NFKC, trim, uppercase with `Locale.ROOT`, collapse internal whitespace, allow letters/digits/space/`._-`, length 1-32 code points. Reject control characters and mixed `+`/letter forms.
   - The rule stores a keyed HMAC of the canonical key plus a separate encrypted canonical value. No plaintext sender key in Room or logs.
2. Implement create/edit/toggle/delete with duplicate checks under transaction on `(sender_key_hash, sim_scope)`; max 500 rules. `SenderRuleDraft.id` is null for create and non-null for edit; editing preserves the row ID and `created_at`; the validator receives an `IdFactory` and allocates a new `RuleId` only for create. `sim_scope` is exactly `*` for any SIM or a canonical decimal subscription ID matching `^[1-9][0-9]{0,9}$`; reject anything else. Empty rule set denies. `enabled_at` is set to `now` on each false-to-true transition and is `null` while the rule is disabled; an edit that keeps the rule enabled preserves the existing `enabled_at`.
3. Define synthetic metadata input only; no text/body parameter. `SmsNoticeInput.eventId` is produced by `EventIdentity.sms(rawSender, receivedAt, subscriptionId)` so multipart broadcasts and repeated callbacks are idempotent. Evaluate the activation boundary, explicit local feature consent at the current `PolicyVersions.SMS_NOTICE`, current capability, monitoring state, rule enabled state and exact match. If `consent.grantedAt`, `monitoringStartedAt` or `rule.enabledAt` is null, deny. For each candidate rule, normalize the incoming raw sender using that rule's `SenderKeyKind` as the hint; never use `AUTO` for matching, so a 3-8 digit short code and a local phone number cannot be confused. Local numeric normalization uses `SmsNoticeContext.phoneRegion`, then `SmsNoticeInput.simRegion`; if neither is available and the input lacks `+`, deny as ambiguous. The feature boundary is `max(consent.grantedAt, monitoringStartedAt)`; for each rule the effective boundary is `max(feature boundary, rule.enabledAt)`, and an event at or before that effective boundary is denied. Deny future events beyond 5 minutes of clock skew. Deny unknown input.
4. Produce a typed safe notice with rule label, time, optional approved SIM label and `simIncluded`; the formatter adds the fixed withheld-content marker. No raw sender number, raw message or OTP slot. If the rule has a specific SIM and the input SIM is unknown/different, deny.
5. Implement preview UI from fictional fixtures using the canonical `NoticeFormatter`, rule validation and a clear withheld-content notice. Preview and transport must produce the same text for the same `SafeNotice` and `ZoneId`. Never expose raw text or protected messages in history/logs. `smsIncludeSim` is opt-in and defaults false; the rules screen exposes `RulesViewModel.setIncludeSim(enabled)` and the change affects only subsequently built notices.
6. Define the `PlatformNoticeSource` port and `PlatformNoticeEvent` with the `Sms` variant; provide a fake adapter for tests. P05 adds `PlatformNoticeEvent.Call` in the same package/module. The real Android adapter is P08 only. Do not use root, scraping, alternate access, default-SMS-role hijacking or historical import.

## Function contracts

| Symbol | Contract |
|---|---|
| `SenderNormalizer.normalize(input: SenderInput, region: String?): Outcome<SenderKey>` | exact E.164, exact short code or documented alphanumeric key; reject malformed/ambiguous; no suffix match |
| `SenderRuleValidator.validate(draft: SenderRuleDraft, existing: List<SenderRule>, region: String?, now: Instant, ids: IdFactory): Outcome<SenderRule>` | label 1-64, key limits, SIM scope format, duplicate detection excluding the edited row; `draft.id` null creates with a new `RuleId`, non-null edits; sets `enabledAt` on a false-to-true transition and null while disabled |
| `SmsRuleStore.save(rule): Outcome<RuleId>` (suspend) | transactional uniqueness on hash+SIM scope, max 500, no silent replacement; insert or update by `rule.id` |
| `SmsRuleStore.setEnabled(id, enabled): Outcome<Unit>` (suspend) | explicit local change; update `enabled_at` on enable |
| `SmsRuleStore.delete(id): Outcome<Unit>` (suspend) | delete rule; pending notices subject to current policy |
| `SmsNoticePolicy.evaluate(input: SmsNoticeInput, rules: List<SenderRule>, context: SmsNoticeContext): NoticeDecision` | default deny, new-only boundary, current policy version, consent/capability/monitoring gate, exact match; null boundary inputs deny |
| `NoticeFormatter.format(notice: SafeNotice, zone: ZoneId): Outcome<String>` | canonical metadata-only text; explicit withheld/unknown values; no body slot; 1-3,500 UTF-16 units; overflow is a typed failure |
| `PlatformNoticeSource.open(approval: SourceApproval): Outcome<NoticeSession>` | fake in P04; real Android adapter in P08; emits `PlatformNoticeEvent.Sms` only |
| `RulesViewModel.save(draft)` | validation errors inline; no start-monitoring side effect; edit preserves ID |
| `RulesViewModel.setIncludeSim(enabled)` | explicit local `Settings.smsIncludeSim` change; default false; never rewrites an existing `SafeNotice` snapshot |

## Tests and exit

P04-01 numeric and alphanumeric fixtures, Unicode, ambiguous number denied; P04-02 empty/disabled/nonmatching rules and SIM unknown; P04-03 old/equal-boundary event denied per documented activation rule; P04-04 consent, stale policy version and capability loss denied; P04-05 duplicate rule/race and limits; P04-06 no body/OTP field in data model, serialized notice, preview or logs; P04-07 region-derived numeric normalization, short-code/phone ambiguity, multipart fixture, deterministic `EventIdentity` deduplication and no short-suffix match. All pass; real-device event acceptance belongs to P08/P11.
