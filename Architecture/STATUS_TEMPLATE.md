# Implementation status template

Create `docs/IMPLEMENTATION_STATUS.md` from this template before P00. Do not copy the architecture package into `docs/`; link to `../Architecture/START_HERE.md` and edit the canonical files in place. This template does not represent implementation progress.

Spec version: 2.5
Repository:
Current `main` HEAD:
Last updated:

| Phase | Software status | Hardware status | PR | Merge SHA | Evidence |
|---|---|---|---|---|---|
| P00 | NOT_STARTED | NOT_RUN | — | — | — |
| P01 | NOT_STARTED | NOT_RUN | — | — | — |
| P02 | NOT_STARTED | NOT_RUN | — | — | — |
| P03 | NOT_STARTED | NOT_RUN | — | — | — |
| P04 | NOT_STARTED | NOT_RUN | — | — | — |
| P05 | NOT_STARTED | NOT_RUN | — | — | — |
| P06 | NOT_STARTED | NOT_RUN | — | — | — |
| P07 | NOT_STARTED | NOT_RUN | — | — | — |
| P08 | NOT_STARTED | NOT_RUN | — | — | — |
| P09 | NOT_STARTED | NOT_RUN | — | — | — |
| P10 | NOT_STARTED | NOT_RUN | — | — | — |
| P11 | NOT_STARTED | NOT_RUN | — | — | — |

Status values: `NOT_STARTED`, `IN_PROGRESS`, `SOFTWARE_VERIFIED`, `BLOCKED`, `VERIFIED`. Hardware gates use `NOT_RUN`, `PASS`, `FAIL`, `BLOCKED`. A software pass never substitutes for a hardware gate.

## Current blockers

None assessed yet. Record real blockers with the exact missing human action. The P00 restricted-permission gate is the first critical blocker if the target device is unavailable or denies `RECEIVE_SMS` / `READ_CALL_LOG`.

## Definition of ready checklist

- [ ] Phase file and prerequisites read.
- [ ] Acceptance IDs and exact assertions identified.
- [ ] Shared contracts and limits exist; no unresolved TBD.
- [ ] Module is in the introduction order; DAG remains acyclic.
- [ ] Permissions, manifest, foreground service, backup and notification impact identified.
- [ ] Room schema, indexes, migration and deletion behavior specified.
- [ ] Security/privacy review points identified.
- [ ] Synthetic fixtures, fake clock/dispatchers/transport planned.
- [ ] No duplicate architecture document or contradictory copy.

## Phase evidence entry

- Phase / spec version / start HEAD / finish HEAD:
- Actual changed files/modules:
- Commands, exit codes, test counts:
- Acceptance IDs and statuses:
- Security/privacy review and fixes:
- Hardware model/build and evidence (if actually tested):
- PR URL, required checks and merge SHA:
- Outstanding limitations / next phase prerequisites:
