# P04 — SMS rule management and metadata-only notice policy

Depends on P03. Owns rule editing and pure policy for permitted synthetic new SMS notices. No raw message or OTP forwarding; no inbox import. Production platform integration is gated by P08.

## Files

`core/domain/.../sms/{SenderInput,SenderKindHint,SenderKey,SenderRule,SenderRuleDraft,SenderNormalizer,SmsNoticeInput,SmsNoticePolicy,SmsNoticeContext}.kt`, `core/domain/.../ports/{PlatformNoticeSource,NoticeSession}.kt`, `core/domain/.../model/{PlatformNoticeEvent,SourceApproval}.kt`, `core/domain/.../format/NoticeFormatter.kt`, `core/data/.../repository/RoomSmsRuleStore.kt`, `app/.../feature/rules/{RulesScreen,RuleEditor,RulesViewModel}.kt`, `core/domain/src/test/.../sms/`.

## Ordered steps

1. Define exact sender semantics:
   - `SenderKeyKind = E164 | SHORT_CODE | ALPHANUMERIC`.
   - Numeric phone numbers use libphonenumber with a documented region context. `+`-prefixed input is parsed globally; local input requires `Settings.phoneRegion` or the receiving SIM country. Require a valid number and store canonical E.164. Never match by a short suffix.
   - Short codes are 3-8 digits and are stored exactly as digits. Because a 3-8 digit local input is ambiguous with a phone number, the UI must require the user to choose "short code" or "phone number" when no `+` is present; `AUTO` rejects that ambiguity.
   - Alphanumeric senders use Unicode NFKC, trim, uppercase with `Locale.ROOT`, collapse internal whitespace, allow letters/digits/space/`._-`, length 1-32 code points. Reject control characters and mixed `+`/letter forms.
   - The rule stores a keyed HMAC of the canonical key plus a separate encrypted canonical value. No plaintext sender key in Room or logs.
2. Implement create/edit/toggle/delete with duplicate checks under transaction on `(sender_key_hash, sim_scope)`; max 500 rules. `sim_scope` is exactly `*` for any SIM or a canonical decimal subscription ID matching `^[1-9][0-9]{0,9}$`; reject anything else. Empty rule set denies. `enabled_at` is set on each false-to-true transition.
3. Define synthetic metadata input only; no text/body parameter. Evaluate the activation boundary, explicit local feature consent, current capability, monitoring state, rule enabled state and exact match. For each candidate rule, normalize the incoming raw sender using that rule's `SenderKeyKind` as the hint; never use `AUTO` for matching, so a 3-8 digit short code and a local phone number cannot be confused. Local numeric normalization uses `SmsNoticeContext.phoneRegion`, then `SmsNoticeInput.simRegion`; if neither is available and the input lacks `+`, deny as ambiguous. The boundary is `max(consent.grantedAt, monitoringStartedAt, rule.enabledAt)`; an event at or before the boundary is denied. Deny future events beyond 5 minutes of clock skew. Deny unknown input.
4. Produce a typed safe notice with rule label, time, optional approved SIM label and the fixed withheld-content marker. No raw sender number, raw message or OTP slot. If the rule has a specific SIM and the input SIM is unknown/different, deny.
5. Implement preview UI from fictional fixtures using the canonical `NoticeFormatter`, rule validation and a clear withheld-content notice. Preview and transport must produce the same text for the same `SafeNotice` and `ZoneId`. Never expose raw text or protected messages in history/logs. `smsIncludeSim` is opt-in and defaults false.
6. Define the `PlatformNoticeSource` port and `PlatformNoticeEvent.Sms`; provide a fake adapter for tests. The real Android adapter is P08 only. Do not use root, scraping, alternate access, default-SMS-role hijacking or historical import.

## Function contracts

| Symbol | Contract |
|---|---|
| `SenderNormalizer.normalize(input: SenderInput, region: String?): Outcome<SenderKey>` | exact E.164, exact short code or documented alphanumeric key; reject malformed/ambiguous; no suffix match |
| `SenderRuleValidator.validate(draft: SenderRuleDraft, existing, region: String?): Outcome<SenderRule>` | label 1-64, key limits, SIM scope format, duplicate detection |
| `SmsRuleStore.save(rule): Outcome<RuleId>` | transactional uniqueness on hash+SIM scope, max 500, no silent replacement |
| `SmsRuleStore.setEnabled(id, enabled): Outcome<Unit>` | explicit local change; update `enabled_at` on enable |
| `SmsRuleStore.delete(id): Outcome<Unit>` | delete rule; pending notices subject to current policy |
| `SmsNoticePolicy.evaluate(input: SmsNoticeInput, rules, context: SmsNoticeContext): NoticeDecision` | default deny, new-only boundary, consent/capability/monitoring gate, exact match |
| `NoticeFormatter.format(notice: SafeNotice, zone: ZoneId): String` | canonical metadata-only text; explicit withheld/unknown values; no body slot; 1-3,500 UTF-16 units |
| `PlatformNoticeSource.open(approval: SourceApproval): Outcome<NoticeSession>` | fake in P04; real Android adapter in P08; emits `PlatformNoticeEvent.Sms` only |
| `RulesViewModel.save(draft)` | validation errors inline; no start-monitoring side effect |

## Tests and exit

P04-01 numeric and alphanumeric fixtures, Unicode, ambiguous number denied; P04-02 empty/disabled/nonmatching rules and SIM unknown; P04-03 old/equal-boundary event denied per documented activation rule; P04-04 consent and capability loss denied; P04-05 duplicate rule/race and limits; P04-06 no body/OTP field in data model, serialized notice, preview or logs; P04-07 region-derived numeric normalization, short-code/phone ambiguity, multipart fixture and no short-suffix match. All pass; real-device event acceptance belongs to P08/P11.
