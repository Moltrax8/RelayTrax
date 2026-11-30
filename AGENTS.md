# Notes for coding agents

- The specification is `Architecture/START_HERE.md`. Do not create copies of it or `docs/ARCHITECTURE.md`.
- Build and test: `./gradlew build lint` (release packaging needs `-PRELAY_RELEASE_CERT_SHA256=<64 hex>`;
  any 64-hex dummy is fine for a local check). Release scripts: `python -I -m unittest discover -s scripts/tests`.
- Module rule: feature code depends only on `:core:domain`. Network only in `:core:telegram` and `:core:update`.
- Never print or commit tokens, keystores or `.env` files. Use synthetic data; no real SMS, numbers or chats.
- Do not edit tests to make them pass. Fix the code, or explain why the test is wrong.
- Hardware gates (`P01-04`, `P08-05/06`, `P09-06`, `P11-*`) need the phone and a person; never mark them passed
  without device evidence. Record honest status in `docs/IMPLEMENTATION_STATUS.md` and `docs/evidence/`.
- No commit, push, release or signing without the owner's explicit approval.
