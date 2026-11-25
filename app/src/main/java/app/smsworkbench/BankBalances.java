package app.smsworkbench;

import java.math.BigDecimal;
import java.util.*;
import java.time.*;
import java.time.format.*;
import java.util.regex.Pattern;

final class BankBalances {
    record Snapshot(String bank, String account, BigDecimal amount, long received, LocalDate asOf, boolean dailyReport) {}
    record Point(LocalDate day, Snapshot snapshot) {}
    record History(Snapshot latest, List<Point> points) {}

    private static final Pattern SENDER = Pattern.compile("^(?:[A-Z]{2}-)?([A-Z]{3,9})(?:-[A-Z])?$");
    private record Account(String bank, String suffix) {}

    private static String bankName(String sender) {
        return switch (sender) {
            case "HDFCBK", "HDFCBANK" -> "HDFC Bank";
            case "KOTAKB", "KOTAK" -> "Kotak Mahindra Bank";
            case "SBIINB", "SBIPSG" -> "State Bank of India";
            case "ICICIB", "ICICIBANK" -> "ICICI Bank";
            case "AXISBK", "AXISBANK" -> "Axis Bank";
            default -> null;
        };
    }

    private static final Pattern ACCOUNT = Pattern.compile(
        "(?i)\\b(?:a/c|acct|account)(?:\\s+(?:no\\.?|number|ending(?: in)?))?\\s*[:#-]?\\s*[x* -]*(\\d{3,19})(?!\\d)");
    private static final Pattern HDFC_DEBIT_ACCOUNT = Pattern.compile(
        "(?i)\\bHDFC Bank\\s+[X*]+(\\d{3,19})\\s+on\\s+(\\d{1,2}-[A-Z]{3}-\\d{2}(?:\\d{2})?)\\b");
    private static final Pattern CARD_LIMIT = Pattern.compile("(?i)\\b(?:credit (?:card|limit)|available credit|cc ending)\\b");
    private static final Pattern BALANCE = Pattern.compile(
        "(?i)\\b(?:avl|avail(?:able)?)\\.?\\s*(?:a/c\\s*|account\\s*)?bal(?:ance)?\\.?\\s*(?:is\\s+)?[:=]?\\s*(?:₹|INR|Rs\\.?)\\s*(-?\\d[\\d,]*(?:\\.\\d{1,2})?)(?![\\d.])");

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
        var snapshots = new HashMap<Account, TreeMap<LocalDate, Snapshot>>();
        for (var item : messages) {
            if (item.type != 1 || item.toll) continue;
            var sender = SENDER.matcher(item.sender.trim().toUpperCase(Locale.ROOT));
            if (!sender.matches()) continue;
            String bank = bankName(sender.group(1));
            if (bank == null || CARD_LIMIT.matcher(item.body).find() || OtpCode.isOtp(item.body)) continue;
            var daily = HDFC_DAILY.matcher(item.body.trim());
            if ("HDFC Bank".equals(bank) && daily.find()) {
                String date = daily.group(2);
                try {
                    LocalDate asOf = parseDate(date);
                    if (!asOf.isAfter(Instant.ofEpochMilli(item.date).atZone(zone).toLocalDate()))
                        save(snapshots, new Snapshot(bank, suffix(daily.group(1)),
                            new BigDecimal(daily.group(3).replace(",", "")), item.date, asOf, true), zone);
                } catch (DateTimeParseException ignored) {
                    // An invalid statement date cannot identify a balance snapshot.
                }
                continue;
            }
            var amount = BALANCE.matcher(item.body);
            if (!amount.find()) continue;
            var value = new BigDecimal(amount.group(1).replace(",", ""));
            var account = ACCOUNT.matcher(item.body);
            String digits = account.find() ? account.group(1) : "";
            LocalDate asOf = null;
            if ("HDFC Bank".equals(bank)) {
                var debit = HDFC_DEBIT_ACCOUNT.matcher(item.body);
                if (debit.find()) {
                    digits = debit.group(1);
                    try {
                        asOf = parseDate(debit.group(2));
                        if (asOf.isAfter(Instant.ofEpochMilli(item.date).atZone(zone).toLocalDate())) continue;
                    } catch (DateTimeParseException ignored) {
                        continue;
                    }
                }
            }
            save(snapshots, new Snapshot(bank, suffix(digits), value, item.date, asOf, false), zone);
        }
        var identifiedBanks = new HashSet<String>();
        for (var account : snapshots.keySet()) if (!account.suffix().isEmpty()) identifiedBanks.add(account.bank());
        var result = new ArrayList<History>();
        snapshots.forEach((account, days) -> {
            if (account.suffix().isEmpty() && identifiedBanks.contains(account.bank())) return;
            var points = new ArrayList<Point>();
            days.forEach((day, balance) -> points.add(new Point(day, balance)));
            result.add(new History(days.lastEntry().getValue(), Collections.unmodifiableList(points)));
        });
        result.sort(Comparator.comparing((History account) -> account.latest().bank()).thenComparing(account -> account.latest().account()));
        return result;
    }

    static String accountLabel(Ledger.Message message) {
        var sender = SENDER.matcher(message.sender.trim().toUpperCase(Locale.ROOT));
        if (!sender.matches()) return "";
        String bank = bankName(sender.group(1));
        if (bank == null) return "";
        var account = ACCOUNT.matcher(message.body);
        if (account.find()) return bank + " · •••• " + suffix(account.group(1));
        if ("HDFC Bank".equals(bank)) {
            var debit = HDFC_DEBIT_ACCOUNT.matcher(message.body);
            if (debit.find()) return bank + " · •••• " + suffix(debit.group(1));
        }
        return "";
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
        if (existing == null || existing.asOf() != null && next.asOf() == null
                || (existing.asOf() == null) == (next.asOf() == null) && next.received() > existing.received())
            days.put(day, next);
    }
}
