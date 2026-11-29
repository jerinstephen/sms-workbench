# SMS Workbench — Project Knowledge

**Version:** `0.29.34` (build `100`)  
**Package:** `app.smsworkbench` (`applicationId`: `app.smsworkbench.reports` for sideload, `app.smsworkbench.reports.play` for Play)  
**Target SDK:** Android 36 (`compileSdk 36`, `minSdk 26`, `targetSdk 35` sideload / `36` play)  
**Language & Stack:** Java 17, Android Framework Views (`RemoteViews`, `Canvas`, `AlertDialog`, `JobService`, `TileService`), Room (`androidx.room:room-runtime:2.6.1`), optional Google Play Billing (`8.3.0`), and an optional Python 3.10+ report server (`server/report_server.py`).

## What SMS Workbench Does

SMS Workbench is a privacy-first, on-device Android app for organizing SMS, tracking Indian bank and UPI spending, monitoring credit card billing cycles, managing daily Safe to Spend allowances, and splitting trip expenses. All SMS parsing, categorization, analytics, charts, and trip calculations run locally on the phone.

## Build Flavors

Defined in [app/build.gradle](file:///c:/mobile/sms/sms-workbench/app/build.gradle):

| Flavor | `FINANCE_ONLY` | `PHONE_SMS` | Purpose |
| --- | --- | --- | --- |
| `sideload` | `false` | `true` | Full inbox + finance + phone SMS sync + support card |
| `play` | `true` | `true` | Bank SMS-scoped finance app for Google Play |
| `playManual` | `true` | `false` | Permission-free Play variant (XML/CSV import & manual entry) |

## Knowledge Index

- [flows.md](file:///c:/mobile/sms/sms-workbench/project-knowlege/flows.md) — Mermaid diagrams for every major application flow.
- [screens.md](file:///c:/mobile/sms/sms-workbench/project-knowlege/screens.md) — Every screen, tab, dialog, loading state, and user workflow.
- [widgets-and-notifications.md](file:///c:/mobile/sms/sms-workbench/project-knowlege/widgets-and-notifications.md) — All home-screen widgets, responsive sizes, shortcuts, Quick Settings tile, and notification channels/actions.
- [architecture-and-storage.md](file:///c:/mobile/sms/sms-workbench/project-knowlege/architecture-and-storage.md) — Room SQLite database, storage performance, encryption/backups, SMS parsing & auto-categorization pipeline, optional Python server, and test suites.
- [design-spec.md](file:///c:/mobile/sms/sms-workbench/docs/design-spec.md) — Exact `dp`/`sp` layout tokens, shared `dimens.xml` / `styles.xml`, amber over-limit rules, and Init Caps casing rules.
