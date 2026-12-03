# Storage Notes

Room database `workbench.sqlite` remains at version 10. The generated schema is in `app/schemas/app.smsworkbench.WorkbenchDatabase/10.json`. No columns or tables change in this pass. Migration tests build version 1's `parts` and `expense_overrides` tables, apply the actual historical migrations to each starting version, then use MigrationTestHelper to validate every path to the exported version 10 schema and preserve synthetic records. Earlier exported JSON files never existed; historical fixtures are reconstructed in the test rather than presented as original exports.

`parts` is a chunked key/value store, with `(owner, part)` as its primary key. `WorkbenchDatabase.put` removes the owner's chunks, then stores 128 KiB slices with consecutive zero-based part numbers. Callers must use a Room transaction for atomic replacement. `get` rejects missing/reordered chunks and joins bytes; `decodePayload` still accepts historical DeviceSecrets-encrypted values. Current payloads are plaintext inside Android's app-private database. SQLite transactions make archive changes and sync checkpoints atomic together. Parsed transaction/allocation tables are derived indices, not replacements for the original messages.

| Owner | Payload / Purpose |
| --- | --- |
| `sms:<fingerprint>` | Archive row encoding of one message; original sender/body/date/type/category, synthetic manual cash and statement records use their existing types |
| `sms-index` | DataOutputStream integer count, then ordered modified-UTF fingerprints |
| `sms-deleted` | Archive state with no messages and the deleted fingerprint set |
| `inbox` | Legacy combined Archive state; transactionally split into rows and removed on migration |
| `daily` | DailyLedger: integer count, then sorted pairs of modified-UTF key and value |
| `order` | Integer trip count followed by ordered modified-UTF trip IDs |
| `trip/<id>` | TripBook encoding of one trip core; overrides are in `expense_overrides` |
| `sync/provider-id` | One signed big-endian Java long: highest fully scanned provider ID whose import is committed |
| `summary/dirty` | One byte marking derived summaries stale |
| `summary/all` | One byte requesting a full derived-summary rebuild |
| `summary/months` | UTF-8 comma-separated YearMonth values identifying changed months |
| `home/actions` | HomeActionSummary binary codec; derived quick actions |
| `commitments/snapshot` | CommitmentsSnapshotCodec persisted envelope: schema/revisions/preferences signature and computed snapshot |

The conceptual home summary is stored in the typed `home_summary` table (checksummed HomeSummaryCodec payload plus schema/parser/rule versions, revisions and computation timestamp), **not** a `home/summary` part. `expense_overrides` has a binary payload containing a category, optional choice, exclusion/method/payer, participants, custom shares and percentage flag. `DailyLedger` is a nested preference journal, not a separate table: it contains message fingerprint annotations (`category:`, `tags:`, `note:`, `flow:`, `flowsrc:`), vendor/category budgets and display names, splits and confirmed reviews, payday/card settings, manual bills/reminder status, transfers and paired records, and commitment definitions/overrides/payments/skips/rejections (`commit:`, `commitov:`, `commitpay:`, `commitskip:`, `commitrej:`). Their existing codecs and delimiters remain authoritative; unknown keys survive round trips and merges for compatibility.

Future typed-column candidates: the provider checkpoint and migration status; summary invalidation/revision metadata; commitment definitions/payments/skips; message annotations, categories and splits; budgets and reminder lifecycle state. Keep original message/archive and backup codecs stable when planning those migrations. Device-key secrets, the PIN verifier/throttle and scheduled backup credentials remain in their existing SharedPreferences, outside `parts`. Exported `.swb` files still use WorkbenchData inside Vault's SWB1 envelope; Room schema export does not change that format.
