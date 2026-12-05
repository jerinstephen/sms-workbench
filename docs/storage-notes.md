# Storage Notes

Room database `workbench.sqlite` remains at version 10. The generated schema is in `app/schemas/app.smsworkbench.WorkbenchDatabase/10.json`. No columns or tables change in this pass. Migration tests build version 1's `parts` and `expense_overrides` tables, apply the actual historical migrations to each starting version, then use MigrationTestHelper to validate every path to the exported version 10 schema and preserve synthetic records. Earlier exported JSON files never existed; historical fixtures are reconstructed in the test rather than presented as original exports.

`parts` is a chunked key/value store, with `(owner, part)` as its primary key. `WorkbenchDatabase.put` removes the owner's chunks, then stores 128 KiB slices with consecutive zero-based part numbers. Callers must use a Room transaction for atomic replacement. `get` rejects missing/reordered chunks and joins bytes; `decodePayload` still accepts historical DeviceSecrets-encrypted values. Current payloads are plaintext inside Android's app-private database. SQLite transactions make archive changes and sync checkpoints atomic together. Parsed transaction/allocation tables are derived indices, not replacements for the original messages.

| Owner | Payload / Purpose |
| --- | --- |
| `sms:<fingerprint>` | One-message Archive v5 row stream with original sender/body, epoch milliseconds, type, starred flag, category, category split and people split/repayments. Manual cash and statement records use their existing type codes. |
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
| `home/actions` | Version 1 int, revision long, review count and commitment count as ints, then a modified-UTF label, paise long and epoch-day long per commitment |
| `commitments/snapshot` | `SCM1` magic, int schema version, CRC32 as a long, int payload length and payload. The payload includes data/inbox revisions, preferences signature and the computed balances, commitments, exclusions, matches and salary evidence. |

The home summary lives in the typed `home_summary` table. Its checksummed HomeSummaryCodec payload has schema/parser/rule versions, revisions and a computation timestamp. There is no `home/summary` owner. The `expense_overrides` binary payload contains a category, optional choice, exclusion/method/payer, participants, custom shares and percentage flag.

## Inside the daily part

DailyLedger stores keys and values as Java modified UTF-8 strings. Writing an empty value removes a key. An unfiltered encode/decode preserves unknown keys, and a merge gives existing local values precedence. Restoring selected messages can deliberately filter entries to matching fingerprints. In the table, `fp` means a message fingerprint, `month` is an ISO year-month, monetary values explicitly marked paise are integers, and rupee values are decimal strings.

| Key or family | Stored value |
| --- | --- |
| `note:fp`, `tags:fp`, `category:fp`, `triptag:fp` | Free text, comma-separated tags, category identifier and trip tag respectively |
| `flow:fp`, `flowsrc:fp`, `flowpair:fp`, `flowdismiss:fp` | Flow enum, source enum, partner fingerprint and dismissal flag. A confirmed transfer can have a reciprocal partner key. |
| `needsdismiss:id`, `read:fp`, `salaryov:fp` | Dismissed prompt or read flag (`1`), and salary override (`1` includes, `0` excludes) |
| `review:type:fp:fp` | Confirmed review uses `confirmed` for the linked pair |
| `name:normalized-name`, `label:category`, `hidecat:category` | Custom category name, display name and hidden flag |
| `merchant:vendor`, `merchantdate:vendor`, `merchantcap:vendor` | Category override, effective timestamp in epoch milliseconds (zero includes prior records) and cap in rupees |
| `payeerule:payee`, `self_ids` | Pipe-separated flow type, category and creation timestamp. Self identifiers are a delimited list of the user's own payment identifiers. |
| `budget:month:category`, `pledge:category:period` | Monthly category limit in paise and spending pledge in rupees |
| `plan:month:field` | Rupee amount for `income`, `goal`, `emi`, `bills` or `utilities` |
| `plan:weekly:amount`, `plan:weekly:categories` | Allowance in rupees and newline-separated category identifiers. An empty selection includes all categories. |
| `payday:field` | Rupee values for `balance`, `goal`, `bills`, `income`, `card_budget`. `upi_share` is a percentage, `date` an ISO local date and `since` an epoch-millisecond timestamp. |
| `cardpayacct:issuer\|suffix` | Linked bank account used to reconcile card repayments. Card closing day, due day, limits and visibility live in card preferences. |
| `manualbill:id`, `due:id`, `duelabel:id`, `dueamount:id` | Pipe-separated manual title, ISO date and paise. For an edited SMS reminder, the other keys store a local date-time, display title and paise. |
| `lead:id`, `snooze:id`, `paid:id`, `notified:id`, `reserve:id`, `billmatch:id` | Lead days, snooze timestamp in epoch milliseconds, paid/notified/reserved flags and matched transaction fingerprint |
| `expectedemi:id`, `emipaid:id:month` | Lender, rupee amount and day-of-month separated by pipes, and paid flag for one month |
| `commit:id` | Versioned pipe-separated definition with category, escaped title and merchant, paise, due date, recurrence, account hint and source |
| `commit:balance_override`, `commit:balance_override:at` | Bank balance in rupees and entry timestamp in epoch milliseconds |
| `commitov:id:month`, `commitov:id:global` | Versioned pipe-separated status, amount in paise, due date, category and escaped title |
| `commitpay:id:month`, `commitskip:id:month`, `commitrej:id:fp` | Versioned pipe-separated paid amount in paise and comma-separated payment fingerprints, period skip flag and rejected candidate flag |

The parsed-index rules signature also recognizes historical `split:`, `people:` and `exclude:` keys. Current split records travel with the Archive message. The codecs in Archive, TripBook, DailyLedger, CommitmentEngine and CommitmentsSnapshotCodec govern compatibility.

Future typed-column candidates: the provider checkpoint and migration status; summary invalidation/revision metadata; commitment definitions/payments/skips; message annotations, categories and splits; budgets and reminder lifecycle state. Keep original message/archive and backup codecs stable when planning those migrations. Device-key secrets, the PIN verifier/throttle and scheduled backup credentials remain in their existing SharedPreferences, outside `parts`. Exported `.swb` files still use WorkbenchData inside Vault's SWB1 envelope; Room schema export does not change that format.
