# Acceptance matrix — implementation tracking

Spec version 2.5. All entries start NOT_RUN. The agent must replace each status with PASS, FAIL, BLOCKED or NOT_RUN and record evidence. Software tests may not stand in for physical-device verification. If a test has both unit and instrumentation components, record both separately in the evidence file. The phase files are authoritative for exact assertions. Do not publish production builds with unresolved mandatory gates. Optional live synthetic Telegram testing in P03 must be recorded separately if performed; final device validation remains mandatory.

Gate meanings: `Software` = JVM/unit/lint/CI or emulator-instrumented where stated; `Hardware` = actual target Redmi; `Release` = signed artifact, repository authorization and publication checks.

| ID | Acceptance requirement | Gate | Phase specification | Status | Evidence |
|---|---|---|---|---|---|
| P00-01 | clean checkout debug build, lint and wrapper; exact toolchain and target SDK recorded; `docs/IMPLEMENTATION_STATUS.md` created. | Software | [phase](phases/P00_FEASIBILITY.md) | PASS | [P00](../docs/evidence/P00.md) |
| P00-02 | capability evaluator tests all statuses and optional capability cases. | Software | [phase](phases/P00_FEASIBILITY.md) | PASS | [P00](../docs/evidence/P00.md) |
| P00-03 | actual Redmi normal installer and permission proof for each feature; absent device = BLOCKED, not a software failure. | Hardware | [phase](phases/P00_FEASIBILITY.md) | PASS | [P00](../docs/evidence/P00.md) |
| P00-04 | visible notification and normal OS lifecycle feasibility; actual device evidence separate. | Hardware | [phase](phases/P00_FEASIBILITY.md) | PASS | [P00](../docs/evidence/P00.md) |
| P00-05 | restricted-permission go/no-go recorded: SMS/call-log grant works through the normal installer path, or the feature is explicitly unsupported and scope decision documented; no workaround. | Hardware | [phase](phases/P00_FEASIBILITY.md) | PASS | [P00](../docs/evidence/P00.md) |
| P01-01 | module dependency/build checks and every P01 port signature matches `ARCHITECTURE.md`. | Software | [phase](phases/P01_FOUNDATION.md) | PASS | [P01](../docs/evidence/P01.md) |
| P01-02 | schema uniqueness, rollback and migration fixture | Software | [phase](phases/P01_FOUNDATION.md) | PASS | [P01](../docs/evidence/P01.md) |
| P01-03 | defaults and concurrent settings update | Software | [phase](phases/P01_FOUNDATION.md) | PASS | [P01](../docs/evidence/P01.md) |
| P01-04 | secret round trip, corruption and key loss (instrumented where needed) | Software | [phase](phases/P01_FOUNDATION.md) | PASS | [P01](../docs/evidence/P01.md) |
| P01-05 | backup exclusions and no plaintext token or raw SMS fields | Software | [phase](phases/P01_FOUNDATION.md) | PASS | [P01](../docs/evidence/P01.md) |
| P01-06 | encrypted-field equality/uniqueness uses keyed HMAC; deterministic `EventIdentity` is stable for the same source tuple; recipient re-approval reuses the row, clears `revokedAt` and increments the stored generation exactly once; no plaintext sender key or chat identity in DB, indexes or logs. | Software | [phase](phases/P01_FOUNDATION.md) | PASS | [P01](../docs/evidence/P01.md) |
| P02-01 | fresh install disabled; onboarding completion does not require consent or permissions | Software | [phase](phases/P02_CONSENT_UI.md) | PASS | [P02](../docs/evidence/P02.md) |
| P02-02 | disclosure/consent/permission separately tested | Software | [phase](phases/P02_CONSENT_UI.md) | PASS | [P02](../docs/evidence/P02.md) |
| P02-03 | invalid readiness blocks start | Software | [phase](phases/P02_CONSENT_UI.md) | PASS | [P02](../docs/evidence/P02.md) |
| P02-04 | optional lock, cancellation, process recreation and stop access | Software | [phase](phases/P02_CONSENT_UI.md) | PASS | [P02](../docs/evidence/P02.md) |
| P02-05 | Compose accessibility/navigation/theme tests | Software | [phase](phases/P02_CONSENT_UI.md) | PASS | [P02](../docs/evidence/P02.md) |
| P02-06 | device-label/settings bounds and lock route matrix; emergency stop remains reachable. | Software | [phase](phases/P02_CONSENT_UI.md) | PASS | [P02](../docs/evidence/P02.md) |
| P03-01 | mock API valid/invalid token and redacted errors | Software | [phase](phases/P03_TELEGRAM.md) | PASS | [P03](../docs/evidence/P03.md) |
| P03-02 | group/channel/unknown candidate denied | Software | [phase](phases/P03_TELEGRAM.md) | PASS | [P03](../docs/evidence/P03.md) |
| P03-03 | explicit local confirmation, expired/reused session denied | Software | [phase](phases/P03_TELEGRAM.md) | PASS | [P03](../docs/evidence/P03.md) |
| P03-04 | multi-recipient independent revocation | Software | [phase](phases/P03_TELEGRAM.md) | PASS | [P03](../docs/evidence/P03.md) |
| P03-05 | configured-webhook conflict, shared-bot `getUpdates` 409 and timeout | Software | [phase](phases/P03_TELEGRAM.md) | PASS | [P03](../docs/evidence/P03.md) |
| P03-06 | mock synthetic send success, 429, 403, malformed and ambiguity | Software | [phase](phases/P03_TELEGRAM.md) | PASS | [P03](../docs/evidence/P03.md) |
| P03-07 | token replacement is atomic with generation; failed validation leaves old token; stale deliveries are cancelled or made ambiguous. | Software | [phase](phases/P03_TELEGRAM.md) | PASS | [P03](../docs/evidence/P03.md) |
| P04-01 | numeric and alphanumeric fixtures, Unicode, ambiguous number denied | Software | [phase](phases/P04_SMS_POLICY.md) | PASS | [P04](../docs/evidence/P04.md) |
| P04-02 | empty/disabled/nonmatching rules and SIM unknown | Software | [phase](phases/P04_SMS_POLICY.md) | PASS | [P04](../docs/evidence/P04.md) |
| P04-03 | old/equal-boundary event denied per documented activation rule | Software | [phase](phases/P04_SMS_POLICY.md) | PASS | [P04](../docs/evidence/P04.md) |
| P04-04 | consent, stale policy version and capability loss denied | Software | [phase](phases/P04_SMS_POLICY.md) | PASS | [P04](../docs/evidence/P04.md) |
| P04-05 | duplicate rule/race and limits | Software | [phase](phases/P04_SMS_POLICY.md) | PASS | [P04](../docs/evidence/P04.md) |
| P04-06 | no body/OTP field in data model, serialized notice, preview or logs | Software | [phase](phases/P04_SMS_POLICY.md) | PASS | [P04](../docs/evidence/P04.md) |
| P04-07 | region-derived numeric normalization, short-code/phone ambiguity, multipart fixture, deterministic `EventIdentity` deduplication; no short-suffix match. | Software | [phase](phases/P04_SMS_POLICY.md) | PASS | [P04](../docs/evidence/P04.md) |
| P05-01 | every synthetic category and unsupported/unknown mapping; no invented `UNKNOWN` kind | Software | [phase](phases/P05_CALL_POLICY.md) | PASS | [P05](../docs/evidence/P05.md) |
| P05-02 | missing duration/contact/SIM distinct from zero | Software | [phase](phases/P05_CALL_POLICY.md) | PASS | [P05](../docs/evidence/P05.md) |
| P05-03 | permission denied and optional contacts unavailable | Software | [phase](phases/P05_CALL_POLICY.md) | PASS | [P05](../docs/evidence/P05.md) |
| P05-04 | activation boundary, future-event skew, null and empty-log watermark, stale policy version and consent revocation | Software | [phase](phases/P05_CALL_POLICY.md) | PASS | [P05](../docs/evidence/P05.md) |
| P05-05 | field minimization, `includedFields` unknown-versus-not-included and formatter overflow | Software | [phase](phases/P05_CALL_POLICY.md) | PASS | [P05](../docs/evidence/P05.md) |
| P05-06 | no historic import or recording path | Software | [phase](phases/P05_CALL_POLICY.md) | PASS | [P05](../docs/evidence/P05.md) |
| P05-07 | call feature is disabled when call-log permission is unavailable; no audio/recording permission or path. | Software | [phase](phases/P05_CALL_POLICY.md) | PASS | [P05](../docs/evidence/P05.md) |
| P06-01 | transactional enqueue/idempotency/conflicting payload/full cap/empty recipient set | Software | [phase](phases/P06_DELIVERY.md) | PASS | [P06](../docs/evidence/P06.md) |
| P06-02 | simultaneous claims and stale lease rejection | Software | [phase](phases/P06_DELIVERY.md) | PASS | [P06](../docs/evidence/P06.md) |
| P06-03 | offline/reconnect, process death and expired claim | Software | [phase](phases/P06_DELIVERY.md) | PASS | [P06](../docs/evidence/P06.md) |
| P06-04 | revoke/stop/token rotation, single cancel and race before dispatch | Software | [phase](phases/P06_DELIVERY.md) | PASS | [P06](../docs/evidence/P06.md) |
| P06-05 | 429/transient/permanent/ambiguity, expiry, attempt budget, manual retry budget, duplicate-risk acknowledgement and explicit ambiguous resolution | Software | [phase](phases/P06_DELIVERY.md) | PASS | [P06](../docs/evidence/P06.md) |
| P06-06 | independent recipient outcomes and no raw secret payload/log | Software | [phase](phases/P06_DELIVERY.md) | PASS | [P06](../docs/evidence/P06.md) |
| P06-07 | multi-recipient fan-out is all-or-nothing per event and returns per-recipient results; queue cap enforced transactionally. | Software | [phase](phases/P06_DELIVERY.md) | PASS | [P06](../docs/evidence/P06.md) |
| P07-01 | stable pagination/filter/empty state | Software | [phase](phases/P07_HISTORY_SETTINGS.md) | PASS | [P07](../docs/evidence/P07.md) |
| P07-02 | correct stats including ambiguity | Software | [phase](phases/P07_HISTORY_SETTINGS.md) | PASS | [P07](../docs/evidence/P07.md) |
| P07-03 | clear history preserves pending and ambiguous work | Software | [phase](phases/P07_HISTORY_SETTINGS.md) | PASS | [P07](../docs/evidence/P07.md) |
| P07-04 | retention boundaries, `recordId` batching, active-lease protection and orphan cleanup | Software | [phase](phases/P07_HISTORY_SETTINGS.md) | PASS | [P07](../docs/evidence/P07.md) |
| P07-05 | retry denied after revocation, manual-retry budget, ambiguous resolution, single cancel and lock access rules | Software | [phase](phases/P07_HISTORY_SETTINGS.md) | PASS | [P07](../docs/evidence/P07.md) |
| P07-06 | settings persistence/theme/device label/phone region/app lock/lock timeout/accessibility | Software | [phase](phases/P07_HISTORY_SETTINGS.md) | PASS | [P07](../docs/evidence/P07.md) |
| P08-01 | state transitions and unavailable capability | Software | [phase](phases/P08_BACKGROUND.md) | PASS | [P08](../docs/evidence/P08.md) |
| P08-02 | stop/revoke races, active indicator, no bypass | Software | [phase](phases/P08_BACKGROUND.md) | PASS | [P08](../docs/evidence/P08.md) |
| P08-03 | reboot default-off/on/denied | Software | [phase](phases/P08_BACKGROUND.md) | PASS | [P08](../docs/evidence/P08.md) |
| P08-04 | synthetic source integration new-only, multipart/repeated-callback deduplication | Software | [phase](phases/P08_BACKGROUND.md) | PASS | [P08](../docs/evidence/P08.md) |
| P08-05 | actual Redmi screen-off, OS restrictions, force-stop and reboot | Hardware | [phase](phases/P08_BACKGROUND.md) | BLOCKED | [P08](../docs/evidence/P08.md) |
| P08-06 | actual device owner-consented synthetic new-event tests, verify no raw content or past history | Hardware | [phase](phases/P08_BACKGROUND.md) | BLOCKED | [P08](../docs/evidence/P08.md) |
| P08-07 | foreground-service/notification permission, API 34+ `dataSync` timeout degradation, `Service.onTimeout` where available and boot-receiver behavior documented and tested on API 29 and the pinned target SDK; no silent background start. | Software | [phase](phases/P08_BACKGROUND.md) | PASS | [P08](../docs/evidence/P08.md) |
| P09-01 | no update/new stable/prerelease/private/error | Software | [phase](phases/P09_UPDATER.md) | PASS | [P09](../docs/evidence/P09.md) |
| P09-02 | malformed metadata/wrong repo/redirect/size cap/manifest fetch | Software | [phase](phases/P09_UPDATER.md) | PASS | [P09](../docs/evidence/P09.md) |
| P09-03 | corrupted/interrupted/cancelled download cleanup | Software | [phase](phases/P09_UPDATER.md) | PASS | [P09](../docs/evidence/P09.md) |
| P09-04 | wrong hash/package/version/signer set rejected and `minSdk` above the device API rejected | Software | [phase](phases/P09_UPDATER.md) | PASS | [P09](../docs/evidence/P09.md) |
| P09-05 | install denial/cancel/valid handoff | Software | [phase](phases/P09_UPDATER.md) | PASS | [P09](../docs/evidence/P09.md) |
| P09-06 | actual compatible APK update with database preservation (instrumented/device). Software tests pass; actual install and production signing are separate release gates. | Hardware | [phase](phases/P09_UPDATER.md) | PARTIAL (adb update over install passed; data and in-app updater not checked) | [P09](../docs/evidence/P09.md) |
| P09-07 | expected signer source and rotation policy documented; comma-separated signer set validated; release build fails without expected signer hash; verifier uses injected `SignerTrust`; no trust-on-first-use. | Software | [phase](phases/P09_UPDATER.md) | PASS | [P09](../docs/evidence/P09.md) |
| P10-01 | full clean CI | Software | [phase](phases/P10_HARDENING.md) | PASS (local run only) | [P10](../docs/evidence/P10.md) |
| P10-02 | synthetic end-to-end and negative paths | Software | [phase](phases/P10_HARDENING.md) | PASS | [P10](../docs/evidence/P10.md) |
| P10-03 | threat-model review and regression tests | Software | [phase](phases/P10_HARDENING.md) | PASS | [P10](../docs/evidence/P10.md) |
| P10-04 | license/secret/backup checks | Software | [phase](phases/P10_HARDENING.md) | PASS (local scanner) | [P10](../docs/evidence/P10.md) |
| P10-05 | release workflow permission/signing checks | Software | [phase](phases/P10_HARDENING.md) | PASS (static) | [P10](../docs/evidence/P10.md) |
| P10-06 | docs and evidence verified. All software gates pass; no unverified production claim. | Software | [phase](phases/P10_HARDENING.md) | PASS | [P10](../docs/evidence/P10.md) |
| P10-07 | canonical architecture docs are not duplicated; all links resolve; no conflicting spec copy; every phase type/port resolves in the introduction order with no unresolved TBD. | Software | [phase](phases/P10_HARDENING.md) | PASS | [P10](../docs/evidence/P10.md) |
| P11-01 | physical installation and permission verification | Hardware | [phase](phases/P11_RELEASE.md) | BLOCKED | [P11](../docs/evidence/P11.md) |
| P11-02 | physical synthetic functional and lifecycle checks | Hardware | [phase](phases/P11_RELEASE.md) | BLOCKED | [P11](../docs/evidence/P11.md) |
| P11-03 | actual 24h/72h tests | Hardware | [phase](phases/P11_RELEASE.md) | BLOCKED | [P11](../docs/evidence/P11.md) |
| P11-04 | multi-device and multiple authorized private recipient tests | Hardware | [phase](phases/P11_RELEASE.md) | BLOCKED | [P11](../docs/evidence/P11.md) |
| P11-05 | actual signed upgrade and release artifact checks | Hardware | [phase](phases/P11_RELEASE.md) | PARTIAL (published-asset checks done; no upgrade test) | [P11](../docs/evidence/P11.md) |
| P11-06 | final evidence, GitHub authorization, visibility and stable public updater verification | Release | [phase](phases/P11_RELEASE.md) | PASS (public; updater not exercised on a device) | [P11](../docs/evidence/P11.md) |
| P11-07 | repository visibility/publication authorization recorded; no public release without it. | Release | [phase](phases/P11_RELEASE.md) | PASS | [P11](../docs/evidence/P11.md) |
