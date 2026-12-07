package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;

import java.math.BigDecimal;
import java.util.*;
import java.time.*;
import java.time.format.*;
import java.util.regex.Pattern;

final class BankBalances {
    record Snapshot(String bank, String account, BigDecimal amount, long received, LocalDate asOf, boolean dailyReport, long effectiveAt) {}
    record Point(LocalDate day, Snapshot snapshot) {}
    record Estimate(BigDecimal amount, int movements, long updated) {}
    record History(Snapshot latest, List<Point> points, Estimate estimate) {}
    record IndexedSnapshot(String fingerprint, String bank, String suffix, BigDecimal amount, long received, boolean dailyReport) {}

    private static final Pattern SENDER = Pattern.compile("^(?:[A-Z]{2}-)?([A-Z]{3,9})(?:-[A-Z])?$");
    private record Account(String bank, String suffix) {}
    private record MovementKey(Account account, String identity, BigDecimal signedAmount) {}
    private record Movement(BigDecimal signedAmount, long effectiveAt, long received) {}

    private static final Pattern REFERENCE = Pattern.compile(
        "(?i)\\b(?:ref(?:erence)?(?:[ \\t]+(?:no\\.?|id))?|utr|rrn)[.:# \\t-]*([0-9]{10,22})\\b");
    private static final Pattern PAYMENT_DATE = Pattern.compile(
        "(?i)\\bon[ \\t]+(\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{2,4}|\\d{1,2}-[A-Z]{3}-\\d{2,4})\\b");
    private static final DateTimeFormatter NUMERIC_DATE = new DateTimeFormatterBuilder()
        .appendPattern("d/M/").appendValueReduced(java.time.temporal.ChronoField.YEAR, 2, 4, 2000)
        .toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern POSTED_DEBIT = Pattern.compile("(?i)\\b(?:debited|withdrawn|paid|sent|transferred)\\b");
    private static final Pattern POSTED_REFUND = Pattern.compile("(?i)\\b(?:credited|refunded|reversed)\\b");
    private static final Pattern EXPECTED_CREDIT = Pattern.compile("(?i)\\b(?:will be|to be) credited\\b");
    private static final Pattern EXPECTED_REFUND = Pattern.compile("(?i)\\b(?:will (?:be|receive)|expected|within|requested|initiated|processing)\\b");

    private static String bankName(String sender) {
        return switch (sender) {
            case "HDFCBK", "HDFCBANK", "HDFCBN" -> "HDFC Bank";
            case "KOTAKB", "KOTAK" -> "Kotak Mahindra Bank";
            case "SBIINB", "SBIPSG" -> "State Bank of India";
            case "ICICIB", "ICICIBANK" -> "ICICI Bank";
            case "AXISBK", "AXISBANK" -> "Axis Bank";
            default -> null;
        };
    }

    private static final Pattern ACCOUNT = Pattern.compile(
        "(?i)\\b(?:a/c|acct|account)(?:\\s+(?:no\\.?|number|ending(?: in)?))?\\s*[:#-]?\\s*[x* -]*(\\d{3,19})(?!\\d)");
    private static final Pattern ACCOUNT_DIRECTION = Pattern.compile(
        "(?i)\\b(from|to|into)[ \\t]+(?:(?:your|the|beneficiary|sender|(?:HDFC|Kotak|ICICI|Axis|SBI)(?: Bank)?)[ \\t]+)*$");
    private static final Pattern HDFC_DEBIT_ACCOUNT = Pattern.compile(
        "(?i)\\bHDFC Bank\\s+[X*]+(\\d{3,19})\\s+on\\s+(\\d{1,2}-[A-Z]{3}-\\d{2}(?:\\d{2})?)\\b");
    private static final Pattern NON_BANK_ACCOUNT_PREFIX = Pattern.compile("(?i)\\b(?:card|cc|c/c|loan)\\s+$");
    private static final Pattern NON_BANK_CARD_MENTION = Pattern.compile("(?i)\\b(?:card|cc|c/c)\\b");
    private static final Pattern CARD_LIMIT = Pattern.compile(
        "(?i)\\b(?:credit[\\s.-]?limit|available[\\s.-]?credit|avail(?:able)?[\\s.-]?limit|avl\\.?\\s*(?:credit|limit|lmt)|credit[\\s.-]?bal(?:ance)?|card[\\s.-]?bal(?:ance)?|available[\\s.-]+card[\\s.-]+bal(?:ance)?)\\b");
    private static final Pattern BALANCE = Pattern.compile(
        "(?i)\\b(?:avl|avail(?:able)?)\\.?\\s*(?:a/c\\s*|account\\s*)?bal(?:ance)?\\.?\\s*(?:is\\s+)?[:=]?\\s*(?:₹|INR|Rs\\.?)\\s*(-?\\d[\\d,]*(?:\\.\\d{1,2})?)(?![\\d,]|\\.\\d)");

    private static final Pattern HDFC_DAILY = Pattern.compile(
        "(?i)^Available Bal(?:ance)? in HDFC Bank A/c [X*]*(\\d{3,19}) as on (?:yesterday\\s*:\\s*)?"
        + "(\\d{1,2}-[A-Z]{3}-\\d{2}(?:\\d{2})?) is INR (-?\\d[\\d,]*(?:\\.\\d{1,2})?)(?![\\d,.]\\d|[\\d,])");
    private static final DateTimeFormatter SHORT_DATE = new DateTimeFormatterBuilder().parseCaseInsensitive()
        .appendPattern("d-MMM-").appendValueReduced(java.time.temporal.ChronoField.YEAR, 2, 2, 2000)
        .toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter LONG_DATE = new DateTimeFormatterBuilder().parseCaseInsensitive()
        .appendPattern("d-MMM-uuuu").toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);

    static List<Snapshot> latest(Iterable<Ledger.Message> messages, ZoneId zone) {
        var result = new ArrayList<Snapshot>();
        for (var account : history(messages, zone)) result.add(account.latest());
        return result;
    }

    static List<History> history(Iterable<Ledger.Message> messages, ZoneId zone) {
        return history(messages, zone, null);
    }

    static List<History> history(Iterable<Ledger.Message> messages, ZoneId zone, DailyLedger dailyLedger) {
        return historyIndexed(Collections.emptyList(), messages, zone, dailyLedger);
    }

    static List<History> historyIndexed(
            List<IndexedSnapshot> indexedSnapshots,
            Iterable<Ledger.Message> messages,
            ZoneId zone,
            DailyLedger dailyLedger
    ) {
        var snapshots = new HashMap<Account, TreeMap<LocalDate, Snapshot>>();
        var decodedFingerprints = new HashSet<String>();
        for (var item : messages) {
            decodedFingerprints.add(item.fingerprint());
            collectMessageSnapshot(snapshots, item, zone);
        }
        if (indexedSnapshots != null) {
            for (var seed : indexedSnapshots) {
                if (seed.bank() == null || decodedFingerprints.contains(seed.fingerprint())) continue;
                save(snapshots, new Snapshot(seed.bank(), seed.suffix() == null ? "" : seed.suffix(),
                    seed.amount(), seed.received(), null, seed.dailyReport(), seed.received()), zone);
            }
        }
        var identifiedBanks = new HashSet<String>();
        for (var account : snapshots.keySet()) if (!account.suffix().isEmpty()) identifiedBanks.add(account.bank());
        var estimates = estimate(messages, snapshots, zone, dailyLedger);
        var result = new ArrayList<History>();
        snapshots.forEach((account, days) -> {
            if (account.suffix().isEmpty() && identifiedBanks.contains(account.bank())) return;
            var points = new ArrayList<Point>();
            days.forEach((day, balance) -> points.add(new Point(day, balance)));
            var latest = days.lastEntry().getValue();
            var current = estimates.getOrDefault(account, new Estimate(latest.amount(), 0, latest.received()));
            result.add(new History(latest, Collections.unmodifiableList(points), current));
        });
        result.sort(Comparator.comparing((History account) -> account.latest().bank()).thenComparing(account -> account.latest().account()));
        return result;
    }

    private static void collectMessageSnapshot(Map<Account, TreeMap<LocalDate, Snapshot>> snapshots, Ledger.Message item, ZoneId zone) {
        if (item.type != 1 || item.toll) return;
        String bank = bankFor(item);
        if (bank == null || CARD_LIMIT.matcher(item.body).find() || CardAccounts.isCreditCard(item.body) || OtpCode.isOtp(item.body)) return;
        if (NON_BANK_CARD_MENTION.matcher(item.body).find() && !CardAccounts.isDebitCard(item.body) && !hasExplicitBankAccount(bank, item.body)) return;
        var daily = HDFC_DAILY.matcher(item.body.trim());
        if ("HDFC Bank".equals(bank) && daily.find()) {
            String date = daily.group(2);
            try {
                LocalDate asOf = parseDate(date);
                if (!asOf.isAfter(Instant.ofEpochMilli(item.date).atZone(zone).toLocalDate()))
                    save(snapshots, new Snapshot(bank, suffix(daily.group(1)),
                        new BigDecimal(daily.group(3).replace(",", "")), item.date, asOf, true,
                        reportedTime(asOf, item.date, zone)), zone);
            } catch (DateTimeParseException ignored) { /* Expected malformed optional input; preserve the existing fallback. */
                // An invalid statement date cannot identify a balance snapshot.
            }
            return;
        }
        var amount = BALANCE.matcher(item.body);
        if (!amount.find()) return;
        var value = new BigDecimal(amount.group(1).replace(",", ""));
        var account = ACCOUNT.matcher(item.body);
        String digits = "";
        while (account.find()) {
            if (!isNonBankAccountPrefix(item.body, account.start())) {
                digits = account.group(1);
                break;
            }
        }
        LocalDate asOf = null;
        if ("HDFC Bank".equals(bank)) {
            var debit = HDFC_DEBIT_ACCOUNT.matcher(item.body);
            if (debit.find()) {
                digits = debit.group(1);
                try {
                    asOf = parseDate(debit.group(2));
                    if (asOf.isAfter(Instant.ofEpochMilli(item.date).atZone(zone).toLocalDate())) return;
                } catch (DateTimeParseException ignored) { /* Expected malformed optional input; preserve the existing fallback. */
                    return;
                }
            }
        }
        var payment = item.transaction() == null ? null : paymentDate(item.body);
        if (asOf == null && payment != null && !payment.isAfter(day(item.date, zone))) asOf = payment;
        long effectiveAt = item.transaction() == null ? item.date : paymentTime(item, asOf, zone, true);
        save(snapshots, new Snapshot(bank, suffix(digits), value, item.date, asOf, false, effectiveAt), zone);
    }

    private static Map<Account, Estimate> estimate(Iterable<Ledger.Message> messages,
            Map<Account, TreeMap<LocalDate, Snapshot>> snapshots, ZoneId zone, DailyLedger dailyLedger) {
        var estimates = new HashMap<Account, Estimate>();
        if (snapshots.isEmpty()) return estimates;
        var movements = new HashMap<MovementKey, Movement>();
        var bankDebitTimes = new HashMap<String, List<Long>>();
        for (var message : messages) {
            var tx = message.transaction();
            if (tx == null || message.toll || tx.kind == FinanceSms.Kind.BILL) continue;
            String bank = bankFor(message);
            if (bank == null || CARD_LIMIT.matcher(message.body).find()) continue;
            boolean cardPaymentFromBank = FinanceSms.cardPayment(message.body) && ACCOUNT.matcher(message.body).find();
            if (CardAccounts.isCreditCard(message.body) && !cardPaymentFromBank) continue;
            var account = accountFor(message, bank, tx.kind);
            var reports = account == null ? null : snapshots.get(account);
            if (reports == null) continue;
            BigDecimal amount = signedAmount(tx, message.body);
            if (amount == null) continue;

            long time = paymentTime(message, paymentDate(message.body), zone, false);
            var reference = REFERENCE.matcher(message.body);
            boolean hasReference = reference.find();
            if (!hasReference && time <= reports.lastEntry().getValue().effectiveAt()) continue;
            String id = hasReference ? "ref:" + reference.group(1) : message.fingerprint();
            var key = new MovementKey(account, id, amount.stripTrailingZeros());
            var movement = new Movement(amount, time, message.date);
            movements.merge(key, movement, (first, second) -> {
                int order = Long.compare(first.effectiveAt(), second.effectiveAt());
                if (order != 0) return order < 0 ? first : second;
                return first.received() <= second.received() ? first : second;
            });
            if (amount.signum() < 0) {
                String debitKey = account.bank() + "|" + account.suffix() + "|" + amount.abs().stripTrailingZeros().toPlainString();
                bankDebitTimes.computeIfAbsent(debitKey, k -> new ArrayList<>()).add(time);
            }
        }
        if (dailyLedger != null) {
            final long dedupWindowMs = 48L * 3_600_000L;
            for (var message : messages) {
                var tx = message.transaction();
                if (tx == null || message.toll || tx.kind != FinanceSms.Kind.TRANSFER) continue;
                var linkedAccount = linkedCardPaymentAccount(message, dailyLedger);
                if (linkedAccount == null) continue;
                var reports = snapshots.get(linkedAccount);
                if (reports == null) continue;
                long time = paymentTime(message, paymentDate(message.body), zone, false);
                if (time <= reports.lastEntry().getValue().effectiveAt()) continue;
                String debitKey = linkedAccount.bank() + "|" + linkedAccount.suffix() + "|" + tx.amount.stripTrailingZeros().toPlainString();
                var existingDebits = bankDebitTimes.get(debitKey);
                if (existingDebits != null) {
                    boolean matched = false;
                    for (long debitTime : existingDebits) {
                        if (Math.abs(time - debitTime) <= dedupWindowMs) {
                            matched = true;
                            break;
                        }
                    }
                    if (matched) continue;
                }
                var reference = REFERENCE.matcher(message.body);
                String id = reference.find() ? "ref:" + reference.group(1) : message.fingerprint();
                var signed = tx.amount.negate();
                var key = new MovementKey(linkedAccount, "cardpay:" + id, signed.stripTrailingZeros());
                var movement = new Movement(signed, time, message.date);
                movements.merge(key, movement, (first, second) -> {
                    int order = Long.compare(first.effectiveAt(), second.effectiveAt());
                    if (order != 0) return order < 0 ? first : second;
                    return first.received() <= second.received() ? first : second;
                });
            }
        }
        movements.forEach((key, movement) -> {
            var latest = snapshots.get(key.account()).lastEntry().getValue();
            if (movement.effectiveAt() <= latest.effectiveAt()) return;
            var previous = estimates.getOrDefault(key.account(), new Estimate(latest.amount(), 0, latest.received()));
            estimates.put(key.account(), new Estimate(previous.amount().add(movement.signedAmount()),
                previous.movements() + 1, Math.max(previous.updated(), movement.received())));
        });
        return estimates;
    }

    static String cardPaymentAccountKey(CardAccounts.Id id) {
        return "cardpayacct:" + id.issuer() + "|" + id.lastFour();
    }

    private static Account linkedCardPaymentAccount(Ledger.Message message, DailyLedger dailyLedger) {
        if (dailyLedger == null || !FinanceSms.cardPayment(message.body) || ACCOUNT.matcher(message.body).find()) return null;
        String issuer = bankFor(message);
        String suffix = TransactionParties.cardSuffix(message.body);
        if (issuer == null || suffix.isEmpty()) return null;
        String linked = dailyLedger.get("cardpayacct:" + issuer + "|" + suffix);
        int sep = linked.indexOf('|');
        if (sep <= 0) return null;
        return new Account(linked.substring(0, sep), linked.substring(sep + 1));
    }

    static BigDecimal signedAmount(FinanceSms.Transaction tx, String body) {
        return switch (tx.kind) {
            case CREDIT -> EXPECTED_CREDIT.matcher(body).find() ? null : tx.amount;
            case EXPENSE -> tx.amount.negate();
            case TRANSFER -> POSTED_DEBIT.matcher(body).find() ? tx.amount.negate() : null;
            case REFUND -> POSTED_REFUND.matcher(body).find() && !EXPECTED_REFUND.matcher(body).find() ? tx.amount : null;
            case BILL -> null;
        };
    }

    static String accountLabel(Ledger.Message message) {
        return accountLabel(message, null);
    }

    static String accountLabel(Ledger.Message message, DailyLedger dailyLedger) {
        var account = resolvedAccount(message, dailyLedger);
        return account == null ? "" : account.bank() + " · •••• " + account.suffix();
    }

    static String accountKey(Ledger.Message message, DailyLedger dailyLedger) {
        var account = resolvedAccount(message, dailyLedger);
        return account == null ? null : account.bank() + "|" + account.suffix();
    }

    private static Account resolvedAccount(Ledger.Message message, DailyLedger dailyLedger) {
        String bank = bankFor(message);
        var account = bank == null ? null : accountFor(message, bank, null);
        if (account == null && dailyLedger != null && message.transaction() != null
                && message.transaction().kind == FinanceSms.Kind.TRANSFER) {
            account = linkedCardPaymentAccount(message, dailyLedger);
        }
        return account;
    }

    static String bankForSender(String sender) {
        if (sender == null || sender.isEmpty()) return null;
        return bankName(SenderHeader.normalize(sender));
    }

    static String bankFor(Ledger.Message message) {
        return message == null ? null : bankForSender(message.sender);
    }

    private static boolean hasExplicitBankAccount(String bank, String body) {
        if (body == null) return false;
        var matcher = ACCOUNT.matcher(body);
        while (matcher.find()) {
            if (!isNonBankAccountPrefix(body, matcher.start())) return true;
        }
        return "HDFC Bank".equals(bank) && HDFC_DEBIT_ACCOUNT.matcher(body).find();
    }

    private static boolean isNonBankAccountPrefix(String body, int matchStart) {
        if (body == null || matchStart <= 0) return false;
        int lookbackStart = Math.max(0, matchStart - 24);
        return NON_BANK_ACCOUNT_PREFIX.matcher(body.substring(lookbackStart, matchStart)).find();
    }

    private static Account accountFor(Ledger.Message message, String bank, FinanceSms.Kind kind) {
        var matcher = ACCOUNT.matcher(message.body);
        String digits = null;
        boolean found = false;
        while (matcher.find()) {
            if (isNonBankAccountPrefix(message.body, matcher.start())) continue;
            found = true;
            if (kind != null) {
                var direction = ACCOUNT_DIRECTION.matcher(message.body)
                    .region(Math.max(0, matcher.start() - 48), matcher.start());
                if (direction.find()) {
                    boolean from = "from".equalsIgnoreCase(direction.group(1));
                    boolean incoming = kind == FinanceSms.Kind.CREDIT || kind == FinanceSms.Kind.REFUND;
                    if (from == incoming) continue;
                }
            }
            String candidate = suffix(matcher.group(1));
            if (digits != null && !digits.equals(candidate)) return null;
            digits = candidate;
        }
        if (found) return digits == null ? null : new Account(bank, digits);
        if ("HDFC Bank".equals(bank)) {
            var debit = HDFC_DEBIT_ACCOUNT.matcher(message.body);
            if (debit.find()) return new Account(bank, suffix(debit.group(1)));
        }
        return null;
    }

    private static LocalDate paymentDate(String body) {
        var match = PAYMENT_DATE.matcher(body);
        if (!match.find()) return null;
        String date = match.group(1);
        try {
            if (date.matches("\\d{4}-.*")) return LocalDate.parse(date);
            if (Character.isLetter(date.charAt(date.indexOf('-') + 1))) return parseDate(date);
            return LocalDate.parse(date.replace('-', '/').replace('.', '/'), NUMERIC_DATE);
        } catch (DateTimeParseException ignored) { /* Expected malformed optional input; preserve the existing fallback. */
            return null;
        }
    }

    private static LocalDate day(long time, ZoneId zone) {
        return Instant.ofEpochMilli(time).atZone(zone).toLocalDate();
    }

    private static long paymentTime(Ledger.Message message, LocalDate asOf, ZoneId zone, boolean report) {
        var parsed = Trip.time(message, zone);
        long time = parsed.instant().toEpochMilli();
        if (!parsed.received() && time <= message.date) return time;
        if (asOf == null || !asOf.isBefore(day(message.date, zone))) return message.date;
        return report ? reportedTime(asOf, message.date, zone) : asOf.atStartOfDay(zone).toInstant().toEpochMilli();
    }

    private static long reportedTime(LocalDate asOf, long received, ZoneId zone) {
        return asOf.isBefore(day(received, zone)) ? asOf.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1 : received;
    }

    private static LocalDate parseDate(String date) {
        return LocalDate.parse(date, date.length() > 9 ? LONG_DATE : SHORT_DATE);
    }

    private static String suffix(String account) { return account.substring(Math.max(0, account.length() - 4)); }

    private static LocalDate effectiveDay(Snapshot snapshot, ZoneId zone) {
        return snapshot.asOf() != null ? snapshot.asOf() : Instant.ofEpochMilli(snapshot.received()).atZone(zone).toLocalDate();
    }

    private static void save(Map<Account, TreeMap<LocalDate, Snapshot>> balances, Snapshot next, ZoneId zone) {
        var account = new Account(next.bank(), next.account());
        var day = effectiveDay(next, zone);
        var days = balances.computeIfAbsent(account, key -> new TreeMap<>());
        var existing = days.get(day);
        if (existing == null || next.effectiveAt() > existing.effectiveAt()
                || next.effectiveAt() == existing.effectiveAt() && next.received() > existing.received())
            days.put(day, next);
    }
}
