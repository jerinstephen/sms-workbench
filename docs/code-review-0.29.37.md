# Code-review remediation record

> Historical branch record from 2026-12-03. Its remaining-scope list describes
> that branch at the time, not the current implementation. The branch was merged
> on 2026-12-07; newer main safeguards and the Gradle-aware runner were retained.

Work is isolated on `fix/code-review-0.29.37` in a separate worktree. The starting
commit is `2645d7dca8a3db264f6e457a2cc7de115eb62ace`, newer than the supplied
review's `51e2560`. Main's working tree is not modified by this work.

## Baseline verification

- All 13 Java check programs passed with assertions enabled (Java 17).
- All 29 Python checks passed.
- 743 generated files were tracked under the two build-output directories;
  their combined size was 9,660,510 bytes.
- All 24 files in `documents/assets` matched the SHA-256 hashes of `docs/assets`.
  `docs/assets` is canonical; no text references targeted the redundant folder.
- The server and Android weekday model copies matched SHA-256
  `a3cea84596d9215f95118e87c5ae54e36e24368525f165af319b3b767d8e5b58`.
  The Android resource is canonical. These are sample model parameters, not
  personal-data fixtures. Standalone servers can set `SMS_FORECAST_MODEL`.

## Verification commands

`python checks/run_all.py` runs every Java check and Python audit. Output belongs
under ignored `build/` paths. Android builds and manifest validation are recorded
separately; a successful JVM suite does not imply emulator or signing verification.

## Remaining review scope

Checkpoint migration and interruption tests; persistent PIN throttling and
reauthentication; bounded background execution; exception audit; release/CI
alignment and signing; JUnit adapters; Room schema/migration tests; cohesive
extractions, resources, shrinker verification; and refreshed product/security docs.
Items here are pending until supported by the implementation and recorded tests.
