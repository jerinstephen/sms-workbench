package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

record Trip(String id, String name, LocalDate from, LocalDate through, ZoneId zone,
            List<String> travelers, Map<String, Trip.Choice> choices, Map<String, Trip.ManualExpense> manual, TripReconciliation reconciliation, TripExtras extras) {
    static final String YOU = "You";
    static final int MAX_TRIPS = 200;
    static final int MAX_TRAVELERS = PeopleSplit.MAX_PEOPLE;

    enum Method {
        UPI("UPI"), CARD("Credit card"), UNKNOWN("Unknown"), CASH("Cash"), DEBIT_CARD("Debit card");
        final String label;
        Method(String label) { this.label = label; }
    }

    record Choice(boolean excluded, Method method, String payer, List<String> participants, Map<String, Long> custom, boolean percentage) {
        Choice(boolean excluded, Method method, String payer, List<String> participants, Map<String, Long> custom) {
            this(excluded, method, payer, participants, custom, false);
        }
        static final Choice DEFAULT = new Choice(false, null, YOU, Collections.emptyList(), Collections.emptyMap());
        Choice {
            if (percentage && (custom.values().stream().anyMatch(v -> v < 0 || v > 10000)
                    || custom.values().stream().mapToLong(Long::longValue).sum() != 10000))
                throw new IllegalArgumentException("Selected percentages must total 100%.");
            participants = Collections.unmodifiableList(new ArrayList<>(participants));
            custom = Collections.unmodifiableMap(new LinkedHashMap<>(custom));
        }
        Choice included(boolean included) { return new Choice(!included, method, payer, participants, custom, percentage); }
    }

    record ManualExpense(String id, String vendor, long amount, Instant time, Method method) {
        ManualExpense {
            vendor = cleanName(vendor);
            if (!MANUAL_ID.matcher(id).matches() || vendor.isEmpty() || vendor.length() > 96
                    || amount <= 0 || time == null || method == null) {
                throw new IllegalArgumentException("Enter a vendor, a positive amount, and a valid date and time.");
            }
        }

        static ManualExpense create(String vendor, long amount, Instant time, Method method) {
            return new ManualExpense("manual:" + UUID.randomUUID(), vendor, amount, time, method);
        }

        Entry entry() { return new Entry(id, vendor, vendor, amount, time, false, method, TripCategory.forVendor(vendor), null); }
    }

    record Entry(String id, String display, String reportName, long amount, Instant time, boolean received,
                 Method method, String category, String sms) {
        boolean isManual() { return sms == null; }
    }
    record Scan(List<Entry> entries, Map<String, Set<String>> duplicatePeers) {
        Set<String> possibleDuplicates() { return duplicatePeers.keySet(); }
    }
    record Balance(BigInteger paid, BigInteger share, BigInteger settled) {
        BigInteger beforeSettlement() { return paid.subtract(share); }
        BigInteger net() { return beforeSettlement().add(settled); }
        boolean overpaid() {
            return settled.signum() > 0 && net().signum() > 0;
        }
    }
    record Transfer(String from, String to, BigInteger amount) {}
    record Summary(BigInteger total, BigInteger purchases, BigInteger refunded, List<Entry> included, Map<Method, BigInteger> byMethod,
                   Map<String, BigInteger> byCategory,
                   Map<String, Balance> balances, List<Transfer> transfers) {}

    record ParsedTime(Instant instant, boolean received) {}
    private record Candidate(Entry entry, String sender) {}
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern MANUAL_ID = Pattern.compile("manual:[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern CARD = Pattern.compile("(?i)\\b(?:credit[ -]?card|cc ending|credit limit)\\b");
    private static final Pattern DATE_TIME = Pattern.compile(
        "(?i)\\bon\\s+(?:(\\d{4})-(\\d{2})-(\\d{2})|(\\d{2})[-/](\\d{2})[-/](\\d{2}(?:\\d{2})?))"
        + "(?:\\s+at\\s+|[ T:]+)(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?:\\s*(AM|PM))?(?![0-9:])");
    private static final Pattern REFERENCE = Pattern.compile(
        "(?i)\\b(?:upi(?:\\s+(?:ref(?:erence)?|rrn))|utr|rrn)\\s*[:#-]?\\s*([0-9]{10,22})\\b");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    Trip {
        name = cleanName(name);
        if (name.isEmpty() || name.length() > 64 || through.isBefore(from) || travelers.isEmpty()
                || travelers.size() > MAX_TRAVELERS || !YOU.equals(travelers.get(0))) {
            throw new IllegalArgumentException("Enter a trip name, valid dates and a traveler list.");
        }
        var names = new HashSet<String>();
        for (String traveler : travelers) {
            if (!traveler.equals(cleanName(traveler)) || traveler.isEmpty() || traveler.length() > 64
                    || !names.add(PeopleSplit.key(traveler))) {
                throw new IllegalArgumentException("Use a different name for each traveler.");
            }
        }
        for (var item : manual.entrySet()) {
            var expense = item.getValue();
            if (!item.getKey().equals(expense.id())) throw new IllegalArgumentException("Invalid manual expense.");
        }
        for (var item : choices.entrySet()) {
            Choice value = item.getValue();
            if ((!SHA256.matcher(item.getKey()).matches() && !manual.containsKey(item.getKey())) || !travelers.contains(value.payer())
                    || !travelers.containsAll(value.participants())
                    || new HashSet<>(value.participants()).size() != value.participants().size()
                    || !value.custom().isEmpty() && (!value.custom().keySet().equals(new HashSet<>(value.participants()))
                    || value.custom().values().stream().anyMatch(amount -> amount < 0))) {
                throw new IllegalArgumentException("Invalid trip allocation.");
            }
        }
        if (!travelers.containsAll(extras.weights().keySet())) throw new IllegalArgumentException("Share defaults include an unknown traveler.");
        for (var receipt : extras.receipts().values()) for (var line : receipt.lines())
            if (!travelers.containsAll(line.participants())) throw new IllegalArgumentException("Receipt includes an unknown traveler.");
        for (String key : extras.categories().keySet()) {
            if (!SHA256.matcher(key).matches() && !manual.containsKey(key)) throw new IllegalArgumentException("Invalid categorized expense.");
        }
        for (var entry : extras.exchanges().entrySet()) {
            var expense = manual.get(entry.getKey());
            if (expense == null || expense.amount() != entry.getValue().paise()) throw new IllegalArgumentException("Foreign amount must match its INR settlement.");
        }
        for (var payment : reconciliation.payments().values()) {
            if (!travelers.contains(payment.from()) || !travelers.contains(payment.to())) {
                throw new IllegalArgumentException("Repayment must identify two travelers.");
            }
        }
        travelers = Collections.unmodifiableList(new ArrayList<>(travelers));
        choices = Collections.unmodifiableMap(new LinkedHashMap<>(choices));
        manual = Collections.unmodifiableMap(new LinkedHashMap<>(manual));
    }

    static Trip create(String name, LocalDate from, LocalDate through, ZoneId zone) {
        return new Trip(UUID.randomUUID().toString(), name, from, through, zone,
            Collections.singletonList(YOU), Collections.emptyMap(), Collections.emptyMap(), TripReconciliation.EMPTY, TripExtras.EMPTY);
    }

    static String cleanName(String value) {
        return PeopleSplit.name(value.replaceAll("[\\p{Cc}\\p{Cf}]", " "));
    }

    Trip addTraveler(String name) {
        var next = new ArrayList<>(travelers);
        next.add(cleanName(name));
        return new Trip(id, this.name, from, through, zone, next, choices, manual, reconciliation, extras);
    }

    Trip choose(Entry item, Choice choice) {
        shares(item, choice);
        var next = new LinkedHashMap<>(choices);
        if (Choice.DEFAULT.equals(choice)) next.remove(item.id());
        else next.put(item.id(), choice);
        return new Trip(id, name, from, through, zone, travelers, next, manual, reconciliation, extras);
    }

    Trip withDates(LocalDate first, LocalDate last) {
        return new Trip(id, name, first, last, zone, travelers, choices, manual, reconciliation, extras);
    }

    Trip saveManual(ManualExpense expense) {
        var date = day(expense.entry());
        if (date.isBefore(from) || date.isAfter(through)) throw new IllegalArgumentException("Choose a date within the trip.");
        var items = new LinkedHashMap<>(manual);
        var previous = items.put(expense.id(), expense);
        var updatedChoices = new LinkedHashMap<>(choices);
        var selection = updatedChoices.get(expense.id());
        if (previous != null && selection != null) {
            var custom = selection.percentage() || previous.amount() == expense.amount() ? selection.custom() : Collections.<String, Long>emptyMap();
            updatedChoices.put(expense.id(), new Choice(selection.excluded(), null, selection.payer(), selection.participants(), custom, selection.percentage()));
        }
        return new Trip(id, name, from, through, zone, travelers, updatedChoices, items, reconciliation,
            previous != null && previous.amount() != expense.amount() ? extras.exchange(expense.id(), null) : extras);
    }

    Trip removeManual(String id) {
        var items = new LinkedHashMap<>(manual);
        items.remove(id);
        var updatedChoices = new LinkedHashMap<>(choices);
        updatedChoices.remove(id);
        return new Trip(this.id, name, from, through, zone, travelers, updatedChoices, items, reconciliation,
            extras.equal(id, false).receipt(id, null).exchange(id, null).category(id, null));
    }

    Trip reconciled(TripReconciliation next) {
        return new Trip(id, name, from, through, zone, travelers, choices, manual, next, extras);
    }

    Trip withExtras(TripExtras next) {
        return new Trip(id, name, from, through, zone, travelers, choices, manual, reconciliation, next);
    }

    long netAmount(Entry item) {
        return item.amount() - Math.min(item.amount(), reconciliation.refundAmount(item.id()));
    }

    Choice choice(Entry item) { return choices.getOrDefault(item.id(), Choice.DEFAULT); }
    Method method(Entry item) { return choice(item).method() == null ? item.method() : choice(item).method(); }
    String category(Entry item) { return extras.categories().getOrDefault(item.id(), item.category()); }
    String dateRange() { return DATE.format(from) + " – " + DATE.format(through); }
    LocalDate day(Entry entry) { return entry.time().atZone(zone).toLocalDate(); }

    String timestamp(Entry entry) {
        return (entry.received() ? "SMS received " : "") + DATE.format(day(entry)) + " " + TIME.format(entry.time().atZone(zone));
    }

    Scan scan(Iterable<Ledger.Message> messages) {
        return scan(messages, DailyLedger.EMPTY);
    }

    Scan scan(Iterable<Ledger.Message> messages, DailyLedger daily) {
        var entries = new ArrayList<Entry>();
        var byReference = new HashMap<String, String>();
        var possible = new LinkedHashMap<String, Set<String>>();
        var byMerchant = new HashMap<String, List<Candidate>>();
        var seen = new HashSet<String>();
        var payeeRules = PayeeRule.fromDaily(daily);
        Instant start = from.atStartOfDay(zone).toInstant();
        Instant end = through.plusDays(1).atStartOfDay(zone).toInstant();
        for (var message : messages) {
            if(!extras.findSms()) break;
            if (Ledger.expense(message, daily) == null) continue;
            if (daily != null && !daily.countsAsSpend(message, payeeRules)) continue;
            var transaction = message.transaction();
            if (transaction == null || transaction.kind != FinanceSms.Kind.EXPENSE) continue;
            var parsed = time(message, zone);
            if (parsed.instant().isBefore(start) || !parsed.instant().isBefore(end)) continue;
            long paise;
            try { paise = CategorySplit.paise(transaction.amount); }
            catch (ArithmeticException error) { continue; }
            if (paise <= 0) continue;
            String id = CategoryReview.fingerprint(message);
            if (!seen.add(id)) continue;
            String merchant = CategoryReview.merchant(message);
            String display = merchant.isEmpty() ? cleanName(message.sender) : merchant;
            if (display.isEmpty()) display = "Unknown sender";
            String reportName = merchant.isEmpty() && !display.matches("[A-Za-z][A-Za-z _-]{1,31}") ? "SMS expense" : display;
            var source = classify(message.body);
            var entry = new Entry(id, display, reportName, paise, parsed.instant(), parsed.received(), source,
                TripCategory.forSms(message, merchant), message.body);
            entries.add(entry);
            var reference = REFERENCE.matcher(message.body);
            if (reference.find()) {
                String key = reference.group(1) + ":" + paise;
                String previous = byReference.putIfAbsent(key, id);
                if (previous != null) {
                    suggestPair(possible, previous, id);
                }
            }
            if (!merchant.isEmpty() && source != Method.UNKNOWN) {
                byMerchant.computeIfAbsent(PeopleSplit.key(merchant) + ":" + paise, key -> new ArrayList<>())
                    .add(new Candidate(entry, PeopleSplit.key(message.sender)));
            }
        }
        for (var similar : byMerchant.values()) {
            similar.sort(Comparator.comparing(candidate -> candidate.entry().time()));
            for (int i = 1; i < similar.size(); i++) {
                var first = similar.get(i - 1);
                var second = similar.get(i);
                if (!first.sender().equals(second.sender()) && first.entry().method() == second.entry().method()
                        && second.entry().time().getEpochSecond() - first.entry().time().getEpochSecond() <= 300) {
                    suggestPair(possible, first.entry().id(), second.entry().id());
                }
            }
        }
        for (var expense : manual.values()) {
            if (!expense.time().isBefore(start) && expense.time().isBefore(end)) entries.add(expense.entry());
        }
        entries.sort(Comparator.comparing(Entry::time).reversed().thenComparing(Entry::id));
        return new Scan(entries, possible);
    }

    private void suggestPair(Map<String, Set<String>> pairs, String first, String second) {
        if (reconciliation.keptPairs().contains(TripReconciliation.pair(first, second))
                || reconciliation.duplicates().containsKey(first) || reconciliation.duplicates().containsKey(second)) return;
        pairs.computeIfAbsent(first, key -> new LinkedHashSet<>()).add(second);
        pairs.computeIfAbsent(second, key -> new LinkedHashSet<>()).add(first);
    }

    static Method classify(String body) {
        if (FinanceSms.isUpi(body)) return Method.UPI;
        if (CardAccounts.isDebitCard(body)) return Method.DEBIT_CARD;
        if (CARD.matcher(body).find()) return Method.CARD;
        return Method.UNKNOWN;
    }

    static ParsedTime time(Ledger.Message item, ZoneId zone) {
        var matcher = DATE_TIME.matcher(item.body);
        if (matcher.find()) {
            try {
                boolean iso = matcher.group(1) != null;
                int year = Integer.parseInt(matcher.group(iso ? 1 : 6));
                if (!iso && matcher.group(6).length() == 2) year += 2000;
                int month = Integer.parseInt(matcher.group(iso ? 2 : 5));
                int day = Integer.parseInt(matcher.group(iso ? 3 : 4));
                int hour = Integer.parseInt(matcher.group(7));
                String period = matcher.group(10);
                if (period != null) {
                    if (hour < 1 || hour > 12) throw new java.time.DateTimeException("Invalid hour");
                    hour = hour % 12 + ("PM".equalsIgnoreCase(period) ? 12 : 0);
                }
                int second = matcher.group(9) == null ? 0 : Integer.parseInt(matcher.group(9));
                LocalDateTime local = LocalDateTime.of(year, month, day, hour, Integer.parseInt(matcher.group(8)), second);
                var offsets = zone.getRules().getValidOffsets(local);
                if (offsets.size() == 1) return new ParsedTime(local.toInstant(offsets.get(0)), false);
            } catch (java.time.DateTimeException ignored) { /* Expected malformed optional input; preserve the existing fallback. */}
        }
        return new ParsedTime(Instant.ofEpochMilli(item.date), true);
    }

    /** Resolves transaction timestamp from SMS body date/time when present (not bills), else falls back to SMS receipt date. */
    static Instant effectiveInstant(Ledger.Message item, ZoneId zone) {
        if (item == null) return Instant.EPOCH;
        return Instant.ofEpochMilli(effectiveMs(item, zone));
    }

    static long effectiveMs(Ledger.Message item, ZoneId zone) {
        if (item == null) return 0L;
        ZoneId safeZone = zone == null ? ZoneId.systemDefault() : zone;
        String zId = safeZone.getId();
        Ledger.Message.EffectiveTime cached = item.effectiveTimeCache();
        if (cached != null && zId.equals(cached.zoneId)) return cached.millis;
        long computed = computeEffectiveMs(item, safeZone);
        item.cacheEffectiveTime(zId, computed);
        return computed;
    }

    private static long computeEffectiveMs(Ledger.Message item, ZoneId zone) {
        var tx = item.transaction();
        if (tx != null && tx.kind == FinanceSms.Kind.BILL) return item.date;
        var parsed = time(item, zone);
        if (!parsed.received()) {
            long parsedMs = parsed.instant().toEpochMilli();
            if (parsedMs <= item.date + 86_400_000L) return parsedMs;
        }
        if (tx != null) {
            LocalDate bodyDate = BankBalances.paymentDate(item.body);
            if (bodyDate != null) {
                var received = Instant.ofEpochMilli(item.date).atZone(zone);
                if (!bodyDate.isAfter(received.toLocalDate())) {
                    return bodyDate.atTime(received.toLocalTime()).atZone(zone).toInstant().toEpochMilli();
                }
            }
        }
        return item.date;
    }

    Map<String, Long> shares(Entry item, Choice choice) {
        List<String> use = choice.participants().isEmpty() ? travelers : choice.participants();
        var result = new LinkedHashMap<String, Long>();
        if (choice.custom().isEmpty() || choice.percentage()) {
            long[] weights = choice.percentage() ? use.stream().mapToLong(choice.custom()::get).toArray() : extras.weights(item.id(), use);
            long[] amounts = PeopleSplit.apportioned(item.amount(), weights);
            for (int i = 0; i < use.size(); i++) result.put(use.get(i), amounts[i]);
        } else {
            long left = item.amount();
            for (String traveler : use) {
                Long part = choice.custom().get(traveler);
                if (part == null || part < 0 || part > left) throw new IllegalArgumentException("Custom shares must total the expense.");
                result.put(traveler, part);
                left -= part;
            }
            if (left != 0) throw new IllegalArgumentException("Custom shares must total the expense.");
        }
        return result;
    }

    Summary summarize(Iterable<Entry> entries) {
        var included = new ArrayList<Entry>();
        var paid = zeros();
        var shares = zeros();
        var methods = new EnumMap<Method, BigInteger>(Method.class);
        var categories = new LinkedHashMap<String, BigInteger>();
        BigInteger total = BigInteger.ZERO;
        BigInteger purchases = BigInteger.ZERO;
        var settled = zeros();
        for (var payment : reconciliation.payments().values()) {
            var value = BigInteger.valueOf(payment.paise());
            settled.merge(payment.from(), value, BigInteger::add);
            settled.merge(payment.to(), value.negate(), BigInteger::add);
        }
        for (var entry : entries) {
            var choice = choice(entry);
            if (choice.excluded() || reconciliation.duplicates().containsKey(entry.id())) continue;
            included.add(entry);
            purchases = purchases.add(BigInteger.valueOf(entry.amount()));
            long net = netAmount(entry);
            var amount = BigInteger.valueOf(net);
            total = total.add(amount);
            methods.merge(method(entry), amount, BigInteger::add);
            categories.merge(category(entry), amount, BigInteger::add);
            paid.merge(choice.payer(), amount, BigInteger::add);
            var original = shares(entry, choice);
            long[] weights = original.values().stream().mapToLong(Long::longValue).toArray();
            long[] parts = PeopleSplit.apportioned(net, weights);
            int i = 0;
            for (String traveler : original.keySet()) shares.merge(traveler, BigInteger.valueOf(parts[i++]), BigInteger::add);
        }
        var balances = new LinkedHashMap<String, Balance>();
        for (String traveler : travelers) balances.put(traveler, new Balance(paid.get(traveler), shares.get(traveler), settled.get(traveler)));
        var sortedCategories = new LinkedHashMap<String, BigInteger>();
        categories.entrySet().stream().sorted(Map.Entry.<String, BigInteger>comparingByValue().reversed()
            .thenComparing(Map.Entry.comparingByKey())).forEach(entry -> sortedCategories.put(entry.getKey(), entry.getValue()));
        return new Summary(total, purchases, purchases.subtract(total), included, methods, sortedCategories, balances, transfers(balances));
    }

    private Map<String, BigInteger> zeros() {
        var result = new LinkedHashMap<String, BigInteger>();
        travelers.forEach(name -> result.put(name, BigInteger.ZERO));
        return result;
    }

    private List<Transfer> transfers(Map<String, Balance> balances) {
        var owes = new LinkedHashMap<String, BigInteger>();
        var gets = new LinkedHashMap<String, BigInteger>();
        balances.forEach((traveler, balance) -> {
            BigInteger net = balance.net();
            if (net.signum() < 0) owes.put(traveler, net.negate());
            if (net.signum() > 0) gets.put(traveler, net);
        });
        var result = new ArrayList<Transfer>();
        owes.forEach((debtor, debt) -> {
            BigInteger left = debt;
            for (var creditor : gets.entrySet()) {
                if (left.signum() == 0) break;
                BigInteger paid = left.min(creditor.getValue());
                if (paid.signum() == 0) continue;
                result.add(new Transfer(debtor, creditor.getKey(), paid));
                left = left.subtract(paid);
                creditor.setValue(creditor.getValue().subtract(paid));
            }
        });
        return result;
    }

    List<String> reportShares(Entry item) {
        var selection = choice(item);
        var participants = selection.participants().isEmpty() ? travelers : selection.participants();
        long[] weights = selection.custom().isEmpty() ? extras.weights(item.id(), participants)
            : participants.stream().mapToLong(selection.custom()::get).toArray();
        boolean equal = Arrays.stream(weights).allMatch(weight -> weight == weights[0]);
        if (equal && participants.size() == travelers.size()) return Collections.emptyList();
        var percentages = PeopleSplit.apportioned(10000, weights);
        var labels = new ArrayList<String>();
        for (int i = 0; i < participants.size(); i++) {
            String percent = BigDecimal.valueOf(percentages[i], 2).stripTrailingZeros().toPlainString();
            labels.add(reportTraveler(participants.get(i)) + " " + percent + "%");
        }
        return labels;
    }

    String report(Summary summary) { return report(summary, DailyLedger.EMPTY); }

    String report(Summary summary, DailyLedger catalog) {
        var text = new StringBuilder(name).append("\n").append(dateRange()).append(" (").append(zone).append(")\n")
            .append("SMS-detected expenses and manual entries · Unrecorded payments may be missing.\n\n")
            .append(summary.included().size()).append(" included expenses · ").append(money(summary.total())).append("\n");
        summary.included().forEach(item -> {
            text.append("\n").append(timestamp(item)).append(" | ").append(item.reportName())
            .append(" | ").append(catalog.displayName(category(item))).append(" | ").append(method(item).label).append(" | ").append(money(netAmount(item)))
            .append(item.isManual() ? " | Manual" : "")
            .append(extras.exchanges().containsKey(item.id()) ? " | " + extras.exchanges().get(item.id()).label() : "");
            var shares = reportShares(item);
            if (!shares.isEmpty()) text.append("\n  Split: ").append(String.join(" · ", shares));
        });
        text.append("\n\nPurchases ").append(money(summary.purchases())).append(" · Refunds ")
            .append(money(summary.refunded())).append(" · Net spending ").append(money(summary.total()));
        text.append("\nSettlement currency INR");
        text.append("\n\nNet spending by category");
        if (summary.byCategory().isEmpty()) text.append("\nNo included expenses");
        summary.byCategory().forEach((category, amount) -> text.append("\n").append(catalog.displayName(category)).append(": ").append(money(amount)));
        text.append("\n\nNet payment totals");
        for (var method : Method.values()) {
            text.append("\n").append(method.label).append(": ").append(money(summary.byMethod().getOrDefault(method, BigInteger.ZERO)));
        }
        text.append("\n\nBalances");
        summary.balances().forEach((traveler, balance) -> text.append("\n").append(reportTraveler(traveler))
            .append(" | Paid ").append(money(balance.paid())).append(" | Share ").append(money(balance.share()))
            .append(" | Settled ").append(money(balance.settled())).append(" | Outstanding ").append(money(balance.net()))
            .append(balance.overpaid() ? " (overpaid)" : ""));
        if (!reconciliation.payments().isEmpty()) text.append("\n\nRecorded repayments");
        reconciliation.payments().values().forEach(payment -> text.append("\n").append(reportTraveler(payment.from()))
            .append(" paid ").append(reportTraveler(payment.to())).append(" ").append(money(payment.paise()))
            .append(" · ").append(DATE.format(payment.time().atZone(zone))).append(" ").append(TIME.format(payment.time().atZone(zone))));
        text.append("\n\nWho pays whom");
        if (summary.transfers().isEmpty()) text.append("\nNo transfers needed.");
        summary.transfers().forEach(transfer ->
            text.append("\n").append(reportTraveler(transfer.from())).append(" pays ").append(reportTraveler(transfer.to()))
                .append(" ").append(money(transfer.amount())));
        return text.toString();
    }

    String reportTraveler(String name) { return YOU.equals(name) ? "Trip organizer" : name; }

    static String money(long paise) { return MoneyFormat.longFormPaise(paise); }
    static String money(BigInteger paise) { return MoneyFormat.longFormPaise(paise); }
}
