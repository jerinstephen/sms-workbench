package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;
import app.smsworkbench.core.logging.SafeLog;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Pattern;

record DueReminder(String id, String label, long paise, LocalDateTime at, Ledger.Message message) {
    private static final Pattern BILL = Pattern.compile("(?i)\\b(?:due|emi|installment|autopay)\\b");
    private static final Pattern EVENT = Pattern.compile("(?i)\\b(?:appointment|booking|train|flight|departs|departure|check-in)\\b");
    private static final Pattern DATE = Pattern.compile("(?i)\\b(\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[-/]\\d{1,2}[-/](?:\\d{4}|\\d{2})|\\d{1,2}[- ](?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[- ]\\d{4})(?:[ T,]+(?:at\\s+)?(\\d{1,2}):(\\d{2})\\s*(am|pm)?)?\\b");
    private static final DateTimeFormatter WORDS = new DateTimeFormatterBuilder().parseCaseInsensitive()
        .appendPattern("d MMM uuuu").toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);

    static DueReminder from(Ledger.Message item, DailyLedger data) {
        if (item.type != 1 || OtpCode.isOtp(item.body)) return null;
        String id = CategoryReview.fingerprint(item);
        String override = data.get("due:" + id);
        var parsed = item.transaction();
        boolean bill = parsed != null && parsed.kind == FinanceSms.Kind.BILL;
        if (!bill && !EVENT.matcher(item.body).find() && !BILL.matcher(item.body).find() && override.isEmpty()) return null;
        var match = DATE.matcher(item.body);
        try {
            LocalDateTime at;
            if (!override.isEmpty()) at = LocalDateTime.parse(override);
            else {
                if (!match.find() || (!bill && match.group(2) == null)) return null;
                if (match.find()) return null; // More than one date needs an explicit choice.
                match.reset();
                if (!match.find()) return null;
                LocalDate day = parseDay(match.group(1));
                int hour = match.group(2) == null ? 9 : Integer.parseInt(match.group(2));
                int minute = match.group(3) == null ? 0 : Integer.parseInt(match.group(3));
                if (match.group(4) != null) {
                    if (hour < 1 || hour > 12) return null;
                    hour = hour % 12 + ("pm".equalsIgnoreCase(match.group(4)) ? 12 : 0);
                }
                at = day.atTime(hour, minute);
            }
            long amount = bill ? CategorySplit.paise(parsed.amount) : 0;
            String edited = data.get("dueamount:" + id);
            if (!edited.isEmpty()) amount = Long.parseLong(edited);
            String title = data.get("duelabel:" + id);
            if (title.isEmpty()) title = bill ? (item.body.toLowerCase(Locale.ROOT).contains("emi") ? "EMI" : "Bill")
                + " · " + DailyLedger.vendor(item) : "Travel or appointment · " + item.sender;
            return new DueReminder(id, title, amount, at, item);
        } catch (DateTimeException | ArithmeticException | NumberFormatException invalid) {
            return null;
        }
    }

    private static LocalDate parseDay(String raw) {
        if (raw.matches("\\d{4}-.*")) return LocalDate.parse(raw);
        if (raw.matches("\\d{1,2}[-/]\\d{1,2}[-/](?:\\d{4}|\\d{2})")) {
            String[] parts = raw.split("[-/]");
            return LocalDate.of(parts[2].length() == 2 ? 2000 + Integer.parseInt(parts[2]) : Integer.parseInt(parts[2]), Integer.parseInt(parts[1]), Integer.parseInt(parts[0]));
        }
        return LocalDate.parse(raw.replace('-', ' '), WORDS);
    }

    long notifyAt(DailyLedger data, ZoneId zone) {
        long snooze = data.number(data.get("snooze:" + id));
        if (snooze > 0) return snooze;
        long lead = data.number(data.get("lead:" + id));
        if (lead != 1 && lead != 3 && lead != 7) lead = 0;
        return at.minusDays(lead).atZone(zone).toInstant().toEpochMilli();
    }

    static java.math.BigDecimal shortfall(long due, java.math.BigDecimal knownBalance) {
        if (due <= 0 || knownBalance == null) return java.math.BigDecimal.ZERO;
        return CategorySplit.rupees(due).subtract(knownBalance).max(java.math.BigDecimal.ZERO);
    }

    long scheduleAt(DailyLedger data, ZoneId zone) {
        return Math.max(at.atZone(zone).toInstant().toEpochMilli(), data.number(data.get("snooze:" + id)));
    }

    boolean closed(DailyLedger data) { return data.on("paid", id); }

    static java.util.List<DueReminder> all(java.util.List<Ledger.Message> messages, DailyLedger data) {
        var list = new java.util.ArrayList<DueReminder>();
        var seen = new java.util.HashSet<String>();
        if (messages != null && data != null) {
            for (var m : messages) {
                var r = from(m, data);
                if (r != null && seen.add(r.id())) list.add(r);
            }
        }
        if (data != null) {
            for (String key : data.keys()) {
                if (!key.startsWith("manualbill:")) continue;
                String id = key.substring("manualbill:".length());
                String raw = data.get(key);
                String[] parts = raw.split("\\|", 3);
                if (parts.length == 3) {
                    try {
                        LocalDate day = LocalDate.parse(parts[1]);
                        long paise = Long.parseLong(parts[2]);
                        if (seen.add(id)) {
                            list.add(new DueReminder(id, parts[0], paise, day.atTime(9, 0), null));
                        }
                    } catch (Exception failure) { SafeLog.failure("DueReminder-site-104", failure);}
                }
            }
        }
        list.sort(java.util.Comparator.comparing(DueReminder::at));
        return list;
    }

    static DailyLedger addManual(DailyLedger data, String title, LocalDate date, long paise) {
        String id = "man_" + Long.toString(System.currentTimeMillis(), 36);
        String cleanTitle = (title == null || title.trim().isEmpty()) ? "Bill Reminder" : title.trim().replace('|', ' ');
        return data.with("manualbill:" + id, cleanTitle + "|" + date + "|" + Math.max(0L, paise))
            .with("reserve:" + id, paise > 0 ? "1" : "");
    }
}
