# Contributing

1. Read [Architecture/START_HERE.md](Architecture/START_HERE.md) and the phase file for the area you touch.
   The specification lives in `Architecture/`; edit it in place and never copy it elsewhere.
2. Keep the module rules: feature code depends only on `:core:domain`; only `:core:telegram` and
   `:core:update` open network connections (`ArchitectureBoundaryTest` enforces this).
3. Fail closed. Anything unknown, missing or ambiguous is a denial, never a guess.
4. Never log, store or send raw SMS text, one-time codes, tokens or phone numbers. Use synthetic data in tests.
5. Add or update a test with every behaviour change. Do not weaken an existing test; if a test is wrong,
   say why in the pull request.
6. Run `./gradlew build lint` and, for release tooling, `python -I -m unittest discover -s scripts/tests`.
7. Keep files small and focused. Link to the code and tests that back a claim in `docs/evidence/`.

By contributing you agree to the terms in [COMMERCIAL_LICENSE.md](COMMERCIAL_LICENSE.md).
