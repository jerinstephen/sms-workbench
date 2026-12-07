package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import java.math.*;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** Optional statement metadata and presentation; never changes the legacy billing calculations. */
final class CardDetailModel {
    private static final String CASH = "(?:INR|Rs\\.?|\\u20b9)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)(?![0-9,]|\\.\\d)";
    private static final Pattern MINIMUM = Pattern.compile("(?i)\\b(?:min(?:imum)?\\s+(?:(?:amt\\.?|amount)\\s*)?due|MAD)\\s*[:=-]?\\s*" + CASH);
    private static final Pattern DUE_DATE = Pattern.compile("(?i)\\b(?:payment\\s+)?due(?:\\s+date)?(?:\\s+(?:is|on|by))?\\s*[:=-]?\\s*(\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[-/]\\d{1,2}[-/](?:\\d{4}|\\d{2})|\\d{1,2}[- ](?:Jan[a-z]*|Feb[a-z]*|Mar[a-z]*|Apr[a-z]*|May|Jun[a-z]*|Jul[a-z]*|Aug[a-z]*|Sep[a-z]*|Oct[a-z]*|Nov[a-z]*|Dec[a-z]*)(?:[- ]\\d{4})?)\\b");
    record Statement(BigDecimal total, BigDecimal minimum, LocalDate dueDate) {}
    record Prepared(String title, String totalDue, String minimumDue, String paid, String remaining,
        String outstanding, String available, String used, String cycleSpend, String due, String interest,
        boolean partPaid, boolean aboveMarker, CardAccounts.Account account, CardBillingSummary billing,
        Statement statement, CardAccounts.Outstanding liability, BigDecimal annualRate, int marker,
        BigDecimal plan, BigDecimal leftInCycle, BigDecimal dailyPace, long daysToStatement,
        LocalDate paymentDate, BigDecimal estimatedInterest) {}

    static Statement statement(CardAccounts.Account account, ZoneId zone) {
        if (account.statement() == null) return new Statement(null, null, null);
        String body = account.statement().source().body;
        var minimum = MINIMUM.matcher(body);
        BigDecimal min = minimum.find() ? new BigDecimal(minimum.group(1).replace(",", "")) : null;
        var due = DUE_DATE.matcher(body);
        LocalDate date = null;
        if (due.find()) {
            String raw = due.group(1);
            try {
                var received = Instant.ofEpochMilli(account.statement().source().date).atZone(zone).toLocalDate();
                if (raw.matches("\\d{4}-.*")) date = LocalDate.parse(raw);
                else if (raw.matches("\\d{1,2}[-/]\\d{1,2}[-/].*")) {
                    String[] n = raw.split("[-/]");
                    date = LocalDate.of(n[2].length() == 2 ? 2000 + Integer.parseInt(n[2]) : Integer.parseInt(n[2]), Integer.parseInt(n[1]), Integer.parseInt(n[0]));
                } else {
                    String[] n = raw.replace('-', ' ').split(" +");
                    String months = "janfebmaraprmayjunjulaugsepoctnovdec";
                    int month = months.indexOf(n[1].substring(0, 3).toLowerCase(Locale.ROOT)) / 3 + 1;
                    int year = n.length == 3 ? Integer.parseInt(n[2]) : received.getYear();
                    date = LocalDate.of(year, month, Integer.parseInt(n[0]));
                    if (n.length == 2 && date.isBefore(received.minusDays(1))) date = date.plusYears(1);
                }
            } catch (DateTimeException | NumberFormatException invalid) { /* Optional, uncertain date stays absent. */ }
        }
        return new Statement(account.statement().amount(), min, date);
    }

    static Prepared prepare(CardAccounts.Account account, boolean configured, int close, int due,
            String limit, int marker, BigDecimal annualRate, ZoneId zone, LocalDate today) {
        return prepare(account, configured, close, due, limit, "", marker, annualRate, zone, today);
    }
    static Prepared prepare(CardAccounts.Account account, boolean configured, int close, int due,
            String limit, String budget, int marker, BigDecimal annualRate, ZoneId zone, LocalDate today) {
        var bill = CardBillingSummary.from(account, today, zone, configured, close, due, limit);
        var statement = statement(account, zone);
        var liability = CardAccounts.totalOutstanding(account, bill.limit(), configured ? close : 0, zone, today);
        var used = liability == null || bill.limit() == null ? null : liability.amount().multiply(BigDecimal.valueOf(100)).divide(bill.limit(), 0, RoundingMode.HALF_UP);
        boolean partial = bill.paid() != null && bill.paid().signum() > 0 && bill.remaining() != null && bill.remaining().signum() > 0;
        BigDecimal rate = annualRate == null || annualRate.signum() < 0 ? new BigDecimal("42") : annualRate;
        var interest = partial ? bill.remaining().multiply(rate).divide(BigDecimal.valueOf(1200), 2, RoundingMode.HALF_UP) : null;
        BigDecimal plan = positive(budget);
        var left = plan == null ? null : plan.subtract(bill.spending());
        long days = bill.cycle() == null ? 0 : Math.max(0, bill.cycle().end().toEpochDay() - today.toEpochDay());
        var pace = left == null ? null : left.max(BigDecimal.ZERO).divide(BigDecimal.valueOf(Math.max(1, days)), 2, RoundingMode.DOWN);
        var paymentDate = statement.dueDate() != null ? statement.dueDate() : bill.paymentDue();
        return new Prepared(account.id().issuer() + " \u2022\u2022" + account.id().lastFour(), money(statement.total()), money(statement.minimum()),
            money(bill.paid()), money(bill.remaining()), liability == null ? "Unavailable" : money(liability.amount()),
            liability == null ? "Unavailable" : money(liability.available()), used == null ? "Unavailable" : used + "%",
            money(bill.spending()), paymentDate == null ? "Set Your Billing Cycle" : "Due " + paymentDate,
            money(interest), partial, used != null && used.compareTo(BigDecimal.valueOf(marker)) > 0,
            account, bill, statement, liability, rate, marker, plan, left, pace, days, paymentDate, interest);
    }
    static BigDecimal positive(String raw) {
        try { if (raw == null || !raw.trim().matches("[0-9]{1,12}(?:\\.[0-9]{1,2})?")) return null;
            var n = new BigDecimal(raw.trim()); return n.signum() > 0 ? n : null; }
        catch (RuntimeException invalid) { return null; }
    }
    private static String money(BigDecimal value) { return value == null ? "Unavailable" : MoneyFormat.whole(value); }
}
