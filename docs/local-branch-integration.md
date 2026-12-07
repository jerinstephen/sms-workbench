# Local branch integration — 2026-12-07

Base: main at `7e128aa`. Scope: all current local branches; historical remote
release/build/preview branches are excluded at the user's request.

All local branch tips are ancestors of the integration result. Only two branches
needed merges; the other local development branches were already included.

- `fix/code-review-0.29.37`: retained current ignore rules, forecast-server error
  handling, README and Gradle-aware check runner. Applied the remaining changes
  that move generated audit output into ignored `build/` paths. Kept its original
  review record with a historical-status note.
- `perf/tab-navigation-cache`: its navigation changes were already represented
  in main. Added its `.agents/skills` files and lockfile; retained current card
  integration documentation. Imported skill tools were not executed.

The Android app, server, CI and Gradle configuration are byte-for-byte unchanged
from the base. Existing totals and widget calculations therefore remain intact.

## Regression checks

`python -X utf8 checks/run_all.py --gradle` passed: 60 Gradle tests across three
flavors, zero failures/errors, followed by all 43 Python checks.

## Merge checks

All local branch tips were checked with `git merge-base --is-ancestor`.
Application and build parity were checked with `git diff --quiet` against the
base. Changed check/document files pass `git diff --check`. Imported skill files
retain pre-existing whitespace warnings; they were preserved without bulk
formatting. Device tests were not repeated because runtime sources are unchanged
from the previously verified card integration.

No branches were deleted and no remote push was performed.
