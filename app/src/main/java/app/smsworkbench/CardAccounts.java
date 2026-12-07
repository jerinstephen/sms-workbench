package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Pattern;

final class CardAccounts {
    private static final String MONEY = "\\s*(?:of\\s+|is\\s+)?[:=-]?\\s*(?:INR|Rs\\.?|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)(?![\\d,]|\\.\\d)";
    private static final Pattern AVAILABLE = Pattern.compile("(?i)\\b(?:avl|avbl|avail(?:able)?)\\.?\\s*(?:credit(?:\\s+(?:limit|lmt|bal(?:ance)?))?|limit|lmt|bal(?:ance)?)\\b\\.?(?:[ \\t]+(?:on|for)[^\\r\\n:]{1,55}(?::|\\bis\\b))?"+ MONEY);
    private static final Pattern OUTSTANDING = Pattern.compile("(?i)\\b(?:(?:total|current)\\s+)?outstanding(?:\\s+(?:balance|amount))?\\b" + MONEY);
    private static final Pattern DUE = Pattern.compile("(?i)\\b(?:total\\s+(?:amount\\s+)?due|(?:bill|statement)\\s+amount|amount\\s+due)\\b" + MONEY);
    private static final Pattern BILL_OFFER = Pattern.compile("(?i)\\bbill\\s+of" + MONEY + "\\s+can be paid in parts\\b");

    static boolean isBillOffer(String body) {
        return CREDIT_CARD.matcher(body).find() && BILL_OFFER.matcher(body).find();
    }

    static BigDecimal availableLimit(String body) {
        if (body == null) return null;
        var m = AVAILABLE.matcher(body);
        return m.find() ? new BigDecimal(m.group(1).replace(",", "")) : null;
    }

    record Cycle(LocalDate start, LocalDate end, LocalDate due) {}
    static Cycle cycle(LocalDate today, int closeDay, int dueDay) {
        YearMonth month = YearMonth.from(today);
        if (today.getDayOfMonth() > Math.min(closeDay, month.lengthOfMonth())) month = month.plusMonths(1);
        var previous = month.minusMonths(1);
        var end = month.atDay(Math.min(closeDay, month.lengthOfMonth()));
        var dueMonth = dueDay > end.getDayOfMonth() ? month : month.plusMonths(1);
        return new Cycle(previous.atDay(Math.min(closeDay, previous.lengthOfMonth())).plusDays(1), end,
            dueMonth.atDay(Math.min(dueDay, dueMonth.lengthOfMonth())));
    }
    // A payment reminder or an EMI offer can quote an old bill without marking a new statement.
    private static final Pattern ISSUED = Pattern.compile("(?is)\\b(?:statement|bill)\\b.{0,100}?\\b(?:has been|is now|is|was)\\s+(?:generated|issued|ready|available)\\b|\\b(?:statement|bill)\\s+(?:generated|issued)\\b|\\bstatement for (?:your )?(?:credit )?card\\b");
    private static boolean issued(String body) {
        return !isBillOffer(body) && ISSUED.matcher(body).find();
    }
    private static final Pattern STATEMENT = Pattern.compile("(?i)\\b(?:statement|bill|total (?:amount )?due)\\b");
    private static final Pattern PAYMENT = Pattern.compile("(?i)\\b(?:payment received|received (?:your )?payment|paid towards)\\b");
    private static final Pattern CREDIT_CARD = Pattern.compile("(?i)(?:\\bcredit\\s*-?\\s*card\\b|\\bc/c\\b|\\bblock\\s+cc\\b|\\bcc\\s+(?:ending|no\\.?|number|a/c|acct|account|bill|stmt|statement|[x*]+\\d{4}|\\d{4})\\b|\\bcard\\s+(?:a/c|acct|account)\\b)");
    private static final Pattern DEBIT_CARD = Pattern.compile("(?i)\\bdebit[ -]?card\\b");
    private static final Pattern BLOCK_DC = Pattern.compile("(?i)\\bblock\\s+dc\\s+([0-9]{4})\\b");

    static boolean isDebitCard(String body) {
        if (DEBIT_CARD.matcher(body).find()) return true;
        var block = BLOCK_DC.matcher(body);
        return block.find() && block.group(1).equals(TransactionParties.cardSuffix(body));
    }
    private static final Pattern REFERENCE = Pattern.compile("(?i)\\b(?:ref(?:erence)?(?: no\\.?)?|rrn|utr)[\\s:#.-]*([0-9]{8,22})\\b");

    record Id(String issuer, String lastFour) {}
    record Balance(BigDecimal amount, Ledger.Message source) {}
    record Charge(Ledger.Message message, BigDecimal amount) {}
    record Account(Id id, boolean credit, Balance available, Balance outstanding, Balance statement,
                   Map<YearMonth, BigDecimal> spending, Map<LocalDate, BigDecimal> daily, List<Charge> recent, List<Charge> payments, List<Charge> events, Ledger.Message issuedNotice) {}
    record IndexedCardDebit(String fingerprint, long timestamp, BigDecimal amount, Id id, boolean creditCard, boolean countsAsSpend) {}

    record Estimate(LocalDate closing, BigDecimal purchases, BigDecimal payments, BigDecimal available, boolean fromSnapshot) {}
    static LocalDate statementClose(LocalDate received, int closeDay) {
        var month = YearMonth.from(received);
        if (received.getDayOfMonth() < Math.min(closeDay, month.lengthOfMonth())) month = month.minusMonths(1);
        return month.atDay(Math.min(closeDay, month.lengthOfMonth()));
    }
    static Estimate estimate(Account card, BigDecimal limit, int closeDay, ZoneId zone, LocalDate today) {
        if (card.statement() == null) return null;
        var received = Instant.ofEpochMilli(card.statement().source().date).atZone(zone).toLocalDate();
        var closing = statementClose(received, closeDay);
        var purchases = card.daily().entrySet().stream()
            .filter(e -> e.getKey().isAfter(closing) && !e.getKey().isAfter(today))
            .map(Map.Entry::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        var payments = paymentsSince(card, closing, today, zone);
        Instant end = today.plusDays(1).atStartOfDay(zone).toInstant();
        Instant start = closing.plusDays(1).atStartOfDay(zone).toInstant();
        boolean snapshot = card.available() != null && card.available().source().date >= start.toEpochMilli()
            && card.available().source().date < end.toEpochMilli();
        BigDecimal available = snapshot ? card.available().amount() : limit.subtract(card.statement().amount());
        for (var event : card.events()) {
            var when = Trip.time(event.message(), zone).instant();
            if (when.isBefore(start) || !when.isBefore(end)) continue;
            if (snapshot && (when.toEpochMilli() <= card.available().source().date ||
                    event.message() == card.available().source())) continue;
            available = available.add(event.amount());
        }
        return new Estimate(closing, purchases, payments, available, snapshot);
    }

    /** Derive liability from the existing available-credit calculation, without changing it. */
    record Outstanding(BigDecimal amount, BigDecimal available, boolean estimated) {}
    static Outstanding totalOutstanding(Account card, BigDecimal limit, int closeDay, ZoneId zone, LocalDate today) {
        if (limit != null && limit.signum() > 0 && closeDay >= 1 && closeDay <= 31) {
            var existing = estimate(card, limit, closeDay, zone, today);
            if (existing != null) return new Outstanding(limit.subtract(existing.available()).max(BigDecimal.ZERO), existing.available(), true);
        }
        var end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        if (card.available() != null && limit != null && limit.signum() > 0 && card.available().source().date < end) {
            var available = card.available().amount();
            for (var event : card.events()) {
                long at = Trip.time(event.message(), zone).instant().toEpochMilli();
                if (at > card.available().source().date && at < end) available = available.add(event.amount());
            }
            return new Outstanding(limit.subtract(available).max(BigDecimal.ZERO), available, true);
        }
        if (card.outstanding() != null && card.outstanding().source().date < end) {
            var amount = card.outstanding().amount();
            boolean adjusted = false;
            for (var event : card.events()) {
                long at = Trip.time(event.message(), zone).instant().toEpochMilli();
                if (at > card.outstanding().source().date && at < end) { amount = amount.subtract(event.amount()); adjusted = true; }
            }
            amount = amount.max(BigDecimal.ZERO);
            return new Outstanding(amount, limit == null ? null : limit.subtract(amount), adjusted);
        }
        return null;
    }

    static BigDecimal paymentsSince(Account card, LocalDate closing, LocalDate today, ZoneId zone) {
        return card.payments().stream().filter(payment -> {
            var day = Trip.time(payment.message(), zone).instant().atZone(zone).toLocalDate();
            return day.isAfter(closing) && !day.isAfter(today);
        }).map(Charge::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static final class Running {
        final List<Charge> events = new ArrayList<>();
        final List<Charge> payments = new ArrayList<>();
        boolean credit;
        Ledger.Message issuedNotice;
        Balance available, outstanding, statement;
        final Map<YearMonth, BigDecimal> spending = new HashMap<>();
        final Map<LocalDate, BigDecimal> daily = new HashMap<>();
        final List<Charge> recent = new ArrayList<>();
        final Set<String> references = new HashSet<>();
    }

    static boolean hasBalanceNotice(String body) {
        return TransactionParties.hasCardDetails(body) && !isDebitCard(body)
            && (AVAILABLE.matcher(body).find() || OUTSTANDING.matcher(body).find() || DUE.matcher(body).find() || isBillOffer(body) || issued(body));
    }

    static boolean isCreditCard(String body) {
        return !isDebitCard(body) && (CREDIT_CARD.matcher(body).find() || hasBalanceNotice(body));
    }

    static List<Account> index(Iterable<Ledger.Message> messages, ZoneId zone, FinanceAdjustments adjustments) {
        return index(messages, zone, adjustments, DailyLedger.EMPTY);
    }

    static List<Account> index(Iterable<Ledger.Message> messages, ZoneId zone, FinanceAdjustments adjustments, DailyLedger daily) {
        return indexIndexed(Collections.emptyList(), messages, zone, adjustments, daily);
    }

    static List<Account> indexIndexed(
            List<IndexedCardDebit> indexedDebits,
            Iterable<Ledger.Message> messages,
            ZoneId zone,
            FinanceAdjustments adjustments,
            DailyLedger daily
    ) {
        var payeeRules = PayeeRule.fromDaily(daily);
        var byId = new LinkedHashMap<Id, Running>();
        var decodedFingerprints = new HashSet<String>();
        var sorted = new ArrayList<Ledger.Message>();
        for (var item : messages) {
            decodedFingerprints.add(item.fingerprint());
            if (item.type == 1 && !item.toll && TransactionParties.hasCardDetails(item.body)
                    && !isDebitCard(item.body) && !OtpCode.isOtp(item.body)
                    && (item.transaction() != null || hasBalanceNotice(item.body))) sorted.add(item);
        }
        sorted.sort(Comparator.comparingLong((Ledger.Message item) -> item.date).reversed());
        for (var item : sorted) {
            String issuer = BankBalances.bankFor(item);
            if (issuer == null) continue;
            var card = new Id(issuer, TransactionParties.cardSuffix(item.body));
            var running = byId.computeIfAbsent(card, ignored -> new Running());
            running.credit |= isCreditCard(item.body);
            if (running.issuedNotice == null && issued(item.body)) running.issuedNotice = item;
            if (running.available == null) running.available = amount(AVAILABLE, item);
            if (running.outstanding == null) running.outstanding = amount(OUTSTANDING, item);
            if (running.statement == null && STATEMENT.matcher(item.body).find()) running.statement = amount(DUE, item);
            if (isBillOffer(item.body)) {
                if (running.statement == null) running.statement = amount(BILL_OFFER, item);
                continue;
            }
            var tx = item.transaction();
            if (tx == null || adjustments.duplicates().contains(CategoryReview.fingerprint(item))) continue;
            var ref = REFERENCE.matcher(item.body);
            String identity = ref.find() ? ref.group(1) : CategoryReview.fingerprint(item);
            if (!running.references.add(tx.kind + ":" + identity + ":" + tx.amount.stripTrailingZeros())) continue;
            if (tx.kind == FinanceSms.Kind.TRANSFER && FinanceSms.cardPayment(item.body)) {
                var payment = new Charge(item, tx.amount);
                running.payments.add(payment);
                running.events.add(payment);
                continue;
            }
            if (tx.kind == FinanceSms.Kind.REFUND) {
                if (BankBalances.signedAmount(tx, item.body) != null) running.events.add(new Charge(item, tx.amount));
                continue;
            }
            if (tx.kind != FinanceSms.Kind.EXPENSE || PAYMENT.matcher(item.body).find()) continue;
            running.events.add(new Charge(item, tx.amount.negate()));
            if (daily != null && !daily.countsAsSpend(item, payeeRules)) continue;
            var expense = adjustments.expense(item);
            if (expense == null || expense.signum() <= 0) continue;
            var month = YearMonth.from(Instant.ofEpochMilli(item.date).atZone(zone));
            running.daily.merge(Trip.time(item, zone).instant().atZone(zone).toLocalDate(), expense, BigDecimal::add);
            running.spending.merge(month, expense, BigDecimal::add);
            if (running.recent.size() < 10) running.recent.add(new Charge(item, expense));
        }
        if (indexedDebits != null && !indexedDebits.isEmpty()) {
            for (var d : indexedDebits) {
                if (decodedFingerprints.contains(d.fingerprint())
                        || adjustments.duplicates().contains(d.fingerprint())) continue;
                var running = byId.computeIfAbsent(d.id(), ignored -> new Running());
                running.credit |= d.creditCard();
                if (!running.references.add(FinanceSms.Kind.EXPENSE + ":" + d.fingerprint() + ":" + d.amount().stripTrailingZeros())) continue;
                if (!d.countsAsSpend()) continue;
                BigDecimal expense = adjustments.refunds().isEmpty()
                    ? d.amount()
                    : d.amount().subtract(CategorySplit.rupees(adjustments.refunds().getOrDefault(d.fingerprint(), 0L))).max(BigDecimal.ZERO);
                if (expense.signum() <= 0) continue;
                var instant = Instant.ofEpochMilli(d.timestamp()).atZone(zone);
                running.daily.merge(instant.toLocalDate(), expense, BigDecimal::add);
                running.spending.merge(YearMonth.from(instant), expense, BigDecimal::add);
            }
        }
        var accounts = new ArrayList<Account>();
        byId.forEach((id, running) -> accounts.add(new Account(id, running.credit, running.available, running.outstanding,
            running.statement, Collections.unmodifiableMap(running.spending), Collections.unmodifiableMap(running.daily), Collections.unmodifiableList(running.recent), Collections.unmodifiableList(running.payments), Collections.unmodifiableList(running.events), running.issuedNotice)));
        return accounts;
    }

    private static Balance amount(Pattern pattern, Ledger.Message item) {
        var matcher = pattern.matcher(item.body);
        return matcher.find() ? new Balance(new BigDecimal(matcher.group(1).replace(",", "")), item) : null;
    }
}
