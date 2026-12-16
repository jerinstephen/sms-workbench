# SMS Workbench Design Spec

Exact layout tokens derived from the Home, Loading, Settings, and Widget mockups (`media_1795943094247_35cd90b9.jpg` and `media_1795941766478_9ad1d80f.jpg`).

## 1. Spacing & Radii (`dp`)

| Token | Resource | Value | Usage |
|---|---|---:|---|
| Page horizontal padding | `@dimen/page_padding_h` | `16dp` | Outer left/right margin of scrollable page content |
| Page vertical padding | `@dimen/page_padding_v` | `12dp` | Top/bottom breathing room of page content |
| Card padding | `@dimen/card_padding` | `16dp` | Inner padding of standard and hero cards |
| Compact card padding | `@dimen/card_padding_compact` | `14dp` | Inner padding of dense cards and quick-action tiles |
| Card corner radius | `@dimen/card_radius` | `18dp` | Standard cards, grouped settings containers |
| Hero corner radius | `@dimen/hero_radius` | `20dp` | Safe to Spend hero card, balance hero card, widgets |
| Button corner radius | `@dimen/button_radius` | `14dp` | Primary/secondary action buttons |
| Pill corner radius | `@dimen/pill_radius` | `999dp` | Status chips (`On Track`, `Over Today`, `Set Up`, `Updating`) |
| Minimum touch row height | `@dimen/row_min_height` | `48dp` | All clickable rows, buttons, toggles, and icon targets |
| Settings row height | `@dimen/settings_row_height` | `56dp` | Grouped Settings row with icon, title, 1-line subtitle, chevron |
| Gap between cards | `@dimen/card_gap` | `12dp` | Vertical spacing between stacked cards |
| Gap inside rows | `@dimen/row_gap` | `10dp` | Horizontal spacing between columns/icons/pills |
| Pill horizontal padding | `@dimen/pill_padding_h` | `12dp` | Left/right padding inside status pills & filter chips |
| Pill vertical padding | `@dimen/pill_padding_v` | `5dp` | Top/bottom padding inside status pills |
| Widget horizontal padding | `@dimen/widget_padding_h` | `12dp` | Money Widget |
| Widget vertical padding | `@dimen/widget_padding_v` | `5dp` | Money Widget |

## 2. Typography (`sp` & Weight)

| Role | Style / Dimen | Size | Weight |
|---|---|---:|---|
| Screen title | `@dimen/text_screen_title` | `24sp` | Bold |
| Hero figure (Balance / Safe to Spend) | `@dimen/text_hero_amount` | `28sp` | Bold |
| Widget primary figure | `@dimen/text_widget_amount` | `26sp` | Bold |
| Card title / Stat value | `@dimen/text_card_title` | `16sp` | Bold |
| Body / Row title | `@dimen/text_body` | `14sp` | Medium / Regular |
| Caption / Subtitle / Footer | `@dimen/text_caption` | `12sp` | Regular |
| Status pill | `@dimen/text_pill` | `12sp` | Bold |

## 3. Color & State Rules

- All in-app surfaces, cards, text, and accents resolve from `ThemeTokens` (`ThemePalette` + `System` / `Light` / `Dark` / `AMOLED`).
- Widgets resolve surfaces and inks from `WidgetTheme.tokens(context)` and `WidgetTheme.applySurface(...)`.
- Over-limit / over-today states always use **amber**, **never red**.
- **Money Widget exception.** Show nonzero spending with U+2212 and the dedicated `debtRed()` token (light #B3261E, dark #FF8A80). Its progress bar uses three intensities of this red. Keep the bank balance, remaining allowance, bill countdown, zero and masked values in neutral ink. A low bank balance adds a pulsing red dot. See [Money Widget](money-widget.md).

## 4. Casing Rule (Init Caps)

- **Init Caps** (e.g., `"Save Changes"`, `"Edit Payday Plan"`, `"Safe To Spend"`, `"Add Money Widget"`) is required for all screen titles, card headings, buttons, pills, tabs, and short status labels.
- **Sentence case** is kept for long helper descriptions and multi-word row subtitles.
- Proper nouns (`UPI`, `OTP`, `SMS`, `HDFC`, `PIN`, `AMOLED`, `FASTag`, `EMI`), currency symbols (`₹`), and units (`8d`, `10d`) remain unchanged.

## Navigation Shell

Use one shell per active theme. Swap the header actions and page content while retaining each tab/month scroll position. Clear navigation memory when PIN engages. Theme changes apply to Today immediately.

Prepared Plan and Activity use static placeholder blocks matching the eventual card/row footprints. Cached navigation retains content and headers only while the prepared model, theme, month, filter/selection state and Show Balances state match. No financial calculation runs as a binder fallback. Header and page caches clear on PIN engagement.

Build detached tab content and headers at idle after their models are prepared. Preserve a fresh financial-index model when the full archive hydrates at the same revision; navigation should reuse the warmed view.


## Credit Card Programme — Phase 1 (2026-12-07)
Card Detail, Plan Payment, Part Paid and Check Before You Buy now use background prepared data. Responsive card widgets provide On Track, Due Soon, Locked and setup states. Total Outstanding is additive; existing bill, spend, balance and widget calculations are unchanged. Optional explicit posted fees, EMI counts and linked-refund follow-up are supported; inferred EMI interest schedules are omitted because SMS does not reliably disclose them. Payment reminders reserve zero additional funds and respect quiet hours. Card settings and pause items are backup safe. No new tables or migrations. Settings: marker (30%), APR (42%), cycle/limit/plan and explicit reminders. Native labels and 48dp controls use calm amber warnings. Global amount privacy covers screens, dialogs and notifications.
The user deferred all outstanding Phase 0 gaps. Phase 1 has no comparable pre-change card navigation measurement because these routes are new; the integration test verifies prepared content and all widget sizes/themes. The earlier navigation benchmark remains the baseline; no new performance claim is made.


## Phase 2 — Price In Goal Terms (2026-12-07)
Added optional hours of work, goal share/days and allowance share to card purchase checks, the pause sheet and waiting items. Work hours require a one-time income/hours confirmation (160 default); unreliable/missing denominators are hidden. Settings and optional debit notification line (off by default) live under Mindful Spending and are saved in the backup journal. No new tables, dependencies or changes to monetary calculations. New screen has no before-navigation comparator; worker loading and constant-time binding are retained. Named goals are supplied by Phase 3. Five-issuer shared fixture goldens cover optional/disabled perspectives.


## Phase 3 — Leaks, Autopays And Goals (2026-12-07)
Insights/Analytics and Weekly Recap open spending tools. Small purchases under a configurable 150 INR threshold require five purchases at a normalized merchant; current month is explicitly compared with the full previous month. Only canonical resolved SPEND rows count. Recurring candidates need three posted payments and two consistent weekly/monthly/quarterly/yearly gaps; show next expected date, annual estimate and price change. Sparse mandate notices without a reliable cadence are deliberately not projected. Still Using, Plan To Cancel and Not A Subscription are persisted. Cancellation reminders reserve zero additional funds; optional pre-renewal smart alerts use existing quiet hours and daily cap. Named goals in MindfulGoalStore link skipped waiting items, manual skips and one explicitly confirmed avoided renewal. Stable source keys prevent duplicate contributions; undoing a waiting skip removes its goal contribution. Savings progress never changes bank balances. All data uses existing journal/backup support; no new tables or migrations. Prepared cache includes day/month/revision/zone and waiting-item state, cleared on lock. No pre-existing route comparator or new navigation performance claim.

Explicit e-mandate/autopay notices with one unambiguous due date and an explicit cadence are also included. Mandates without cadence are left unprojected.


## Phase 4 — Local Parsing Coverage And Teaching (2026-12-07)
Settings and Insights show Understood N% Of Your Bank SMS with a masked-template drill-down. Denominator is financial-looking bank SMS, excluding OTPs/promotions; phone and saved sources are deduplicated, and archive-only scope is explicit without phone permission. One currency amount plus an explicit direction choice creates a literal local rule for future messages only, preserving historical totals and all built-in parses/user categories. Ambiguous multi-amount messages cannot be taught with one tap. Unknown merchants/reference formats can require separate literal rules; no broad inferred regex is generated. No background export or upload: only explicit Save Masked Template Text File through the system picker. Export allows common financial vocabulary only and strips identifiers/names/amounts. Entire feature is hidden and guarded on playManual.
New Room table user_parsing_rules, non-destructive migration 10 to 11, exported schema 11, actual-SQL Python preservation test and every-historical-version Room migration test. Rule journal data is included in existing SWB2 backups and mirrored into Room within store transactions; old backups restore with no rules. Parser version is 6; rule data participates in index rules-version invalidation, preserving user overrides. New screen is background prepared/cache keyed by revision/month/zone/day and provider progress. There is no prior equivalent screen measurement; integration timing is recorded separately rather than claiming a navigation improvement.

Final programme verification is documented in `docs/credit-card-programme-verification.md`. Final review added bounded widget-layout assertions, accessible widget action contrast, account-matched payment obligation lists and PIN dismissal for private financial dialogs. Existing financial calculation values remain unchanged.
