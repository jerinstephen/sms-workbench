package app.smsworkbench;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import javax.crypto.AEADBadTagException;

public final class CoreCheck {
    public static void main(String[] args) throws Exception {
        if (!"002854".equals(OtpCode.fromSms("Your verification code is 002854. Do not share."))
                || !"0912".equals(OtpCode.fromSms("0912 is your OTP. Ref 12345678."))
                || !"123456".equals(OtpCode.fromSms("OTP: 123456 for card ending 4824."))
                || !"4682".equals(OtpCode.fromSms("Your OTP is: 4682.@www.zee5.com 4682 - ZEE5"))
                || !"A4J9Q".equals(OtpCode.fromSms("Your security code is: A4J9Q."))
                || !"6412".equals(OtpCode.fromSms("Sign in to Example.\n@example.com #6412"))
                || !List.of("123456", "987654").equals(OtpCode.candidates("OTP: 123456 and new OTP: 987654"))
                || OtpCode.fromSms("OTP: 123456 and new OTP: 987654") != null
                || OtpCode.fromSms("Invoice 123456 is due tomorrow.") != null
                || OtpCode.fromSms("Your OTP is 123456789.") != null
                || FinanceSms.parse(1, "Your login code is 123456. INR 600 debited from account.") != null) {
            throw new AssertionError("Verification code extraction must preserve leading zeroes and reject ambiguous or unrelated numbers.");
        }
        if (!List.of("1,23,456.50", "0198", "+91 98765 43210", "23/11/2026").equals(SmsNumbers.find(
                    "INR 1,23,456.50 for ref 0198. Call +91 98765 43210 before 23/11/2026. Ref 0198. https://example.com/1234"))
                || !List.of("4682", "5").equals(SmsNumbers.find("OTP: 4682.@www.example.com 4682 - ZEE5"))
                || !SmsNumbers.find("No numbers in this message.").isEmpty()) {
            throw new AssertionError("Number chips must preserve formatting and leading zeros, skip links, and deduplicate values.");
        }
        long date = Instant.parse("2026-10-31T19:00:00Z").toEpochMilli();
        var first = message("Rs. 485.50 debited from a/c XX42 via UPI to SWIGGY. Avl Bal INR 8,400.00", date);
        var second = message("INR 1,200.00 spent on card at AMAZON.", date);
        var ignored = List.of("OTP for card transaction Rs 300 debited", "INR 500 credited to account",
            "INR 1200 card payment debited from account", "INR 510 UPI payment failed", "INR 140 paid via UPI and INR 99 charged");
        for (String body : ignored) {
            if (Ledger.expense(message(body, date)) != null) throw new AssertionError(body);
        }
        var totals = Ledger.totals(List.of(first, second), YearMonth.of(2026, 11), ZoneId.of("Asia/Kolkata"));
        if (!Ledger.total(totals).equals(new BigDecimal("1685.50"))) throw new AssertionError(totals);
        var older = message("INR 250 paid via UPI to ZOMATO.", Instant.parse("2026-10-30T19:00:00Z").toEpochMilli());
        var monthly = Ledger.monthlyTotals(List.of(first, second, older), ZoneId.of("Asia/Kolkata"));
        if (!monthly.get(YearMonth.of(2026, 10)).get("Food").equals(new BigDecimal("250"))
                || !monthly.get(YearMonth.of(2026, 11)).equals(totals) || monthly.size() != 2) {
            throw new AssertionError("Trend must assign expenses to the correct local month.");
        }
        checkSms(FinanceSms.Kind.EXPENSE, "123456.78",
            "INR 1,23,456.78 debited from A/c XX41 on UPI. Avl Bal INR 2,000.");
        checkSms(FinanceSms.Kind.CREDIT, "3200", "Your account has been credited with INR 3200.");
        checkSms(FinanceSms.Kind.REFUND, "350", "Refund of Rs. 350 credited to your card.");
        checkSms(FinanceSms.Kind.TRANSFER, "500", "INR 500 debited from account for card payment.");
        checkSms(FinanceSms.Kind.BILL, "2400", "Card statement: minimum payment Rs 250. Total amount due INR 2,400.");
        if (FinanceSms.parse(1, "Bank OTP 123456 for UPI payment INR 99 from card") != null
                || FinanceSms.parse(1, "UPI payment failed. INR 99 debited.") != null
                || FinanceSms.parse(2, "INR 500 debited from account.") != null) {
            throw new AssertionError("OTP, failed, or sent message classified as financial.");
        }
        var report = new SpendingReport(YearMonth.of(2026, 11), totals, new BigDecimal("250"),
            List.of(first, second, older), ZoneId.of("Asia/Kolkata"));
        var uncategorized = new Ledger.Message("PRIVATE-SENDER", "INR 450 debited from card XX1234 at Corner Bakery on 22-11-2026. Ref 12345678.", date, 1, false);
        var bankOnly = new Ledger.Message("BANK", "INR 500 debited from account XX1234.", date, 1, false);
        var reviewed = new Ledger.Message(uncategorized.sender, uncategorized.body, uncategorized.date, uncategorized.type, true, "Food");
        var labels = CategoryReview.forMonth(List.of(uncategorized, reviewed, bankOnly), YearMonth.of(2026, 11), ZoneId.of("Asia/Kolkata"));
        String hints = CategoryReview.prompt("demo-batch", labels);
        if (labels.size() != 1 || !hints.contains("Corner Bakery") || hints.contains("1234")
                || hints.contains("PRIVATE-SENDER") || hints.contains("450") || hints.contains("22-11")
                || !CategoryReview.hint("INR 150 paid via UPI to user-handle@bank.").isEmpty()
                || !CategoryReview.hint("Paid INR 200 at https://example.org/invoice").isEmpty()
                || !CategoryReview.fingerprint(uncategorized).equals(CategoryReview.fingerprint(reviewed))
                || CategoryReview.isSuggestion(Ledger.EXCLUDED)) {
            throw new AssertionError("GPT category review leaked identifiers or included ineligible expenses: " + hints);
        }
        var toll = message("FASTag transaction: toll fee: 75 at Plaza. Available balance INR 900.", date);
        var topup = message("FASTag wallet recharged INR 500. Avl Bal INR 900.", date);
        var balanceOnly = message("FASTag low balance INR 150 for vehicle.", date);
        var salary = message("Your account has been credited with INR 3200 as salary.", date);
        var personal = message("Meet me near the toll plaza tonight.", date);
        var monthlyAnalytics = MonthAnalytics.index(List.of(toll, topup, balanceOnly, salary, personal), ZoneId.of("Asia/Kolkata"))
            .get(YearMonth.of(2026, 11));
        if (!"Toll".equals(Ledger.label(toll)) || !"Toll".equals(Ledger.label(balanceOnly))
                || !"Personal".equals(Ledger.label(personal)) || !"Transport".equals(Ledger.category(toll))
                || Ledger.expense(topup) != null || Ledger.expense(balanceOnly) != null
                || !new BigDecimal("75").equals(monthlyAnalytics.total.expenses)
                || !new BigDecimal("3200").equals(monthlyAnalytics.incomingSources.get("Salary"))
                || !monthlyAnalytics.total.income.equals(monthlyAnalytics.total.incoming)
                || monthlyAnalytics.messages != 5 || monthlyAnalytics.inboxCounts.get("Toll") != 3
                || !monthlyAnalytics.weeks[0].incoming.equals(monthlyAnalytics.total.incoming)) {
            throw new AssertionError("SMS grouping, toll fares, or income chart totals are incorrect.");
        }
        var pastKnown = new Ledger.Message("BANK", "INR 100 debited from card at ACME GENERAL STORE on Monday.", date, 1, true, "Shopping");
        var pastConflict = new Ledger.Message("BANK", "INR 200 debited from card at ACME GENERAL STORE on Tuesday.", date, 1, false, "Groceries");
        var repeatMerchant = message("INR 300 debited from card at ACME GENERAL STORE on Wednesday.", older.date);
        var clearMerchant = message("INR 180 debited from card at PARSONS FUELS on Friday.", older.date);
        var unclearMerchant = message("INR 600 paid from card to LUCKY STAR TRADERS on Friday.", older.date);
        var optOut = new Ledger.Message("BANK", "INR 400 debited from card at POPEYES on Friday.", older.date, 1, false, Ledger.EXCLUDED);
        var bulk = BulkCategorizer.apply(List.of(pastKnown, repeatMerchant, clearMerchant, unclearMerchant, optOut));
        if (bulk.changed() != 2 || bulk.unresolved() != 1 || !bulk.messages().get(0).starred
                || !"Shopping".equals(Ledger.category(bulk.messages().get(1)))
                || !"Transport".equals(Ledger.category(bulk.messages().get(2)))
                || Ledger.expense(bulk.messages().get(4)) != null
                || BulkCategorizer.apply(bulk.messages()).changed() != 0
                || BulkCategorizer.apply(List.of(pastKnown, pastConflict, repeatMerchant)).changed() != 0) {
            throw new AssertionError("Bulk categorization failed to preserve manual choices or resolve merchants safely.");
        }
        String prompt = report.prompt();
        if (!prompt.contains("Average expense: INR 842.75") || !prompt.contains("Food: INR 485.50 | 28.8% | 1 expense")
                || !prompt.contains("Largest identified spending area: Shopping")) {
            throw new AssertionError("Spending statistics are missing or inaccurate.");
        }
        var changed = new Ledger.Message(first.sender, first.body, first.date, first.type, true, "Groceries");
        var duplicate = new Ledger.Message(first.sender, first.body, first.date, first.type, false);
        var persisted = Archive.decode(Archive.encode(Archive.merge(List.of(changed), List.of(duplicate))));
        if (!"Groceries".equals(Ledger.category(persisted.get(0))) || !persisted.get(0).starred) {
            throw new AssertionError("A repeated SMS sync removed the saved classification or star.");
        }
        var excluded = new Ledger.Message(first.sender, first.body, first.date, first.type, false, Ledger.EXCLUDED);
        if (Ledger.expense(excluded) != null) throw new AssertionError("Excluded expense still counted.");
        var old = new java.io.ByteArrayOutputStream();
        try (var output = new java.io.DataOutputStream(old)) {
            output.writeInt(1);
            output.writeInt(1);
            output.writeInt(0);
            output.writeInt(0);
            output.writeLong(date);
            output.writeInt(1);
            output.writeBoolean(true);
        }
        var fromV1 = Archive.decode(old.toByteArray()).get(0);
        if (!fromV1.starred || fromV1.categoryOverride != null) throw new AssertionError("Could not restore v1 archive.");
        if (prompt.contains("XX42") || prompt.contains("SWIGGY") || !prompt.contains("Food: INR 485.50")) {
            throw new AssertionError("Report exposed details or omitted totals.");
        }
        first.starred = true;
        var messages = Archive.merge(List.of(message(first.body, date)), List.of(first, first, second));
        char[] password = "correct horse battery staple".toCharArray();
        byte[] backup = Vault.encrypt(Archive.encode(messages), password);
        var restored = Archive.decode(Vault.decrypt(backup, password));
        if (restored.size() != 2 || !restored.get(0).starred || !restored.get(1).body.equals(second.body)) {
            throw new AssertionError("Backup round trip failed.");
        }
        var removed = Set.of(CategoryReview.fingerprint(first));
        var remaining = Archive.excludeDeleted(messages, removed);
        var deletedState = new Archive.State(remaining, removed);
        var reloaded = Archive.decodeState(Vault.decrypt(Vault.encrypt(Archive.encode(deletedState), password), password));
        var refreshed = Archive.merge(reloaded, new Archive.State(List.of(changed, older), Set.of()));
        var restoredOntoExisting = Archive.merge(new Archive.State(messages, Set.of()), reloaded);
        if (!reloaded.deleted().equals(removed) || !remaining.equals(List.of(second))
                || !refreshed.messages().stream().map(item -> item.body).toList().equals(List.of(second.body, older.body))
                || !restoredOntoExisting.messages().stream().map(item -> item.body).toList().equals(List.of(second.body))) {
            throw new AssertionError("A deleted SMS was restored on archive load, sync, or backup restore.");
        }
        var zone = ZoneId.of("Asia/Kolkata");
        var day = LocalDate.of(2026, 11, 1);
        var advanced = new InboxFilter(InboxFilter.Direction.SENT, day, day, "  Ravi  ", true);
        var sent = new Ledger.Message("+919876543210", "Gate code 0520", date, 2, false);
        var received = new Ledger.Message(sent.sender, sent.body, sent.date, 1, false);
        var noNumber = new Ledger.Message(sent.sender, "See you there", sent.date, 2, false);
        var previousDay = new Ledger.Message(sent.sender, sent.body, older.date, 2, false);
        if (advanced.activeCount() != 4 || !advanced.matches(sent, zone, "Ravi Kumar")
                || advanced.matches(received, zone, "Ravi Kumar")
                || advanced.matches(noNumber, zone, "Ravi Kumar")
                || advanced.matches(previousDay, zone, "Ravi Kumar")
                || advanced.matches(sent, zone, "Another name")
                || !InboxFilter.DEFAULT.matches(older, zone, "")) {
            throw new AssertionError("Advanced filters must combine direction, local dates, contacts, and numbers.");
        }

        var categorized = new Ledger.Message("BANK", "INR 2000 debited from card at STORE.", date, 1, false, null,
            List.of(new CategorySplit.Part("Groceries", 150_000), new CategorySplit.Part("Household", 50_000)));
        var categoryRestored = Archive.decode(Vault.decrypt(Vault.encrypt(Archive.encode(List.of(categorized)), password), password));
        var categorizedSynced = Archive.merge(categoryRestored, List.of(message(categorized.body, date)));
        var expenseMonth = YearMonth.of(2026, 11);
        var categoryTotals = Ledger.totals(categorizedSynced, expenseMonth, zone);
        var splitReport = new SpendingReport(expenseMonth, categoryTotals, null, categorizedSynced, zone);
        if (!categoryTotals.equals(java.util.Map.of("Groceries", new BigDecimal("1500.00"), "Household", new BigDecimal("500.00")))
                || splitReport.count() != 1 || splitReport.counts.size() != 2 || CategoryReview.eligible(categorized)
                || !CategoryReview.fingerprint(categorizedSynced.get(0)).equals(CategoryReview.fingerprint(categorized))) {
            throw new AssertionError("Category splits must survive backup and sync and count as one debit.");
        }
        try {
            CategorySplit.validate(List.of(new CategorySplit.Part("Food", 1),
                new CategorySplit.Part("Food", 1)), new BigDecimal("0.02"));
            throw new AssertionError("Duplicate categories accepted.");
        } catch (IllegalArgumentException expected) {}
        var dinner = message("INR 1800 debited from card at RESTAURANT.", date);
        var equal = PeopleSplit.apportioned(180_000, new long[]{1, 1, 1});
        var paidDinner = new Ledger.Message(dinner.sender, dinner.body, dinner.date, dinner.type, false, null, null,
            new PeopleSplit.Plan(List.of(new PeopleSplit.Share("Me", equal[0]), new PeopleSplit.Share("Ravi", equal[1]),
                new PeopleSplit.Share("Anu", equal[2])), List.of()));
        var ravi = paidDinner.people.shares().get(1);
        var credit = message("INR 400 credited to your account from Ravi via UPI.", date + 10_000);
        var salaryCredit = message("INR 400 salary credited to your account from Ravi.", date + 20_000);
        if (!PeopleSplit.suggestions(List.of(credit, salaryCredit), paidDinner, ravi, Set.of(), 5).equals(List.of(credit))
                || !java.util.Arrays.equals(PeopleSplit.apportioned(100, new long[]{1, 1, 1}), new long[]{34, 33, 33})
                || !java.util.Arrays.equals(PeopleSplit.apportioned(101, new long[]{2500, 7500}), new long[]{25, 76})) {
            throw new AssertionError("Equal splits, percentage rounding, or safe SMS suggestions are incorrect.");
        }
        var payment = new PeopleSplit.Repayment("ravi", 40_000, credit.date, CategoryReview.fingerprint(credit));
        var settledDinner = new Ledger.Message(dinner.sender, dinner.body, dinner.date, dinner.type, false, null, null,
            new PeopleSplit.Plan(paidDinner.people.shares(), List.of(payment)));
        var dinnerBackup = Archive.decode(Vault.decrypt(Vault.encrypt(Archive.encode(List.of(settledDinner, credit)), password), password));
        var syncAfterPayment = Archive.merge(dinnerBackup, List.of(dinner, credit));
        var cash = MonthAnalytics.index(syncAfterPayment, zone).get(expenseMonth).total;
        var latestDinner = syncAfterPayment.stream().filter(Ledger.Message::hasPeople).findFirst().orElseThrow();
        long owed = latestDinner.people.due(ravi) + latestDinner.people.due(latestDinner.people.shares().get(2));
        if (Ledger.total(Ledger.totals(syncAfterPayment, expenseMonth, zone)).compareTo(new BigDecimal("600")) != 0
                || cash.expenses.compareTo(new BigDecimal("1800")) != 0 || owed != 80_000
                || cash.income.signum() != 0 || cash.otherCredits().signum() != 0
                || cash.repayments.compareTo(new BigDecimal("400")) != 0
                || !PeopleSplit.suggestions(syncAfterPayment, latestDinner, ravi, PeopleSplit.linkedCredits(syncAfterPayment), 5).isEmpty()) {
            throw new AssertionError("Personal spend, cash outflow, or repayment accounting is incorrect after restart and rescan.");
        }
        var extraDebit = new Ledger.Message("BANK", "INR 1800 debited from card at OTHER RESTAURANT.",
            date, 1, false, null, null, settledDinner.people);
        try {
            Archive.encode(List.of(settledDinner, extraDebit, credit));
            throw new AssertionError("One repayment SMS was accepted for two splits.");
        } catch (java.io.IOException expected) {}
        try {
            PeopleSplit.validate(new PeopleSplit.Plan(List.of(new PeopleSplit.Share("Me", 180_000 - 10_000),
                new PeopleSplit.Share("Ravi", 10_000)), List.of(payment)), dinner.transaction().amount, date);
            throw new AssertionError("Share edit ignored already-linked repayments.");
        } catch (IllegalArgumentException expected) {}
        var combined = new Ledger.Message(categorized.sender, categorized.body, categorized.date, categorized.type, false, null,
            categorized.split, new PeopleSplit.Plan(List.of(new PeopleSplit.Share("Me", 50_000),
                new PeopleSplit.Share("Anu", 150_000)), List.of()));
        if (!Ledger.allocations(combined).equals(java.util.Map.of("Groceries", new BigDecimal("375.00"), "Household", new BigDecimal("125.00")))) {
            throw new AssertionError("Combined split did not allocate the personal share proportionately.");
        }
        checkTrip(zone);
        try {
            Vault.decrypt(backup, "wrong passphrase".toCharArray());
            throw new AssertionError("Wrong passphrase accepted.");
        } catch (AEADBadTagException expected) {}
        backup[backup.length - 1] ^= 1;
        try {
            Vault.decrypt(backup, password);
            throw new AssertionError("Tampered backup accepted.");
        } catch (AEADBadTagException expected) {}
        System.out.println("Ledger, expense splitting, repayments, trip dates and settlement, and encrypted restore checks passed.");
    }

    private static void checkTrip(ZoneId zone) throws Exception {
        var first = LocalDate.of(2026, 11, 10);
        var last = first.plusDays(2);
        long start = first.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var upi = message("INR 100.01 debited via UPI to STORENOVA. UTR: 123456789012.", start);
        var maybeDuplicate = new Ledger.Message("APPPAY", "INR 100.01 debited via UPI to STORENOVA. UTR: 123456789012.",
            start + 70_000, 1, false);
        var card = message("INR 300.02 spent on credit card XXXX3210 at BAY CAFE on 12/11/2026 at 11:58 PM.", end + 2000);
        var unknown = message("INR 20 debited from your account at KIOSK.", end - 1);
        var tooEarly = message("INR 700 debited via UPI at SHOP.", start - 1);
        var tooLate = message("INR 900 spent via UPI at SHOP.", end);
        var inbox = List.of(upi, maybeDuplicate, card, unknown, tooEarly, tooLate);
        var trip = Trip.create("Coast weekend", first, last, zone).addTraveler("Ravi").addTraveler("Anu");
        var initial = trip.scan(inbox);
        var entries = new java.util.HashMap<String, Trip.Entry>();
        initial.entries().forEach(entry -> entries.put(entry.id(), entry));
        var upiItem = entries.get(CategoryReview.fingerprint(upi));
        var cardItem = entries.get(CategoryReview.fingerprint(card));
        var unknownItem = entries.get(CategoryReview.fingerprint(unknown));
        var duplicateItem = entries.get(CategoryReview.fingerprint(maybeDuplicate));
        if (entries.size() != 4 || initial.possibleDuplicates().size() != 2
                || trip.day(upiItem).compareTo(first) != 0 || trip.day(unknownItem).compareTo(last) != 0
                || !trip.timestamp(upiItem).startsWith("SMS received")
                || cardItem.received() || !trip.timestamp(cardItem).endsWith("23:58")
                || upiItem.method() != Trip.Method.UPI || cardItem.method() != Trip.Method.CARD
                || unknownItem.method() != Trip.Method.UNKNOWN) {
            throw new AssertionError("Trip local dates, timestamps, method detection, or duplicate review failed.");
        }
        var original = trip.summarize(initial.entries());
        if (!original.byMethod().get(Trip.Method.UPI).equals(java.math.BigInteger.valueOf(20_002))
                || !original.byMethod().get(Trip.Method.CARD).equals(java.math.BigInteger.valueOf(30_002))) {
            throw new AssertionError("UPI and card subtotals must sum the included expenses.");
        }
        trip = trip.choose(unknownItem, Trip.Choice.DEFAULT.included(false))
            .choose(duplicateItem, Trip.Choice.DEFAULT.included(false))
            .choose(cardItem, new Trip.Choice(false, null, "Ravi", List.of("Ravi", "Anu"),
                java.util.Map.of("Ravi", 15_000L, "Anu", 15_002L)));
        var equal = trip.shares(upiItem, Trip.Choice.DEFAULT);
        if (!equal.equals(java.util.Map.of("You", 3334L, "Ravi", 3334L, "Anu", 3333L))) {
            throw new AssertionError("Trip remainder allocation is inconsistent.");
        }
        trip = trip.choose(upiItem, new Trip.Choice(false, Trip.Method.CARD, "You", List.of(), java.util.Map.of()));
        trip = TripBook.decode(TripBook.encode(List.of(trip))).get(0);
        var rescanned = trip.scan(Archive.merge(inbox, List.of(upi, card)));
        var summary = trip.summarize(rescanned.entries());
        var net = summary.balances().values().stream().map(Trip.Balance::net)
            .reduce(java.math.BigInteger.ZERO, java.math.BigInteger::add);
        String report = trip.report(summary);
        if (summary.included().size() != 2 || !summary.total().equals(java.math.BigInteger.valueOf(40_003))
                || !summary.byMethod().get(Trip.Method.CARD).equals(summary.total())
                || summary.byMethod().containsKey(Trip.Method.UPI)
                || net.signum() != 0 || summary.transfers().size() != 2
                || !report.contains("SMS-detected expenses") || !report.contains("Who pays whom")
                || !report.contains("23:58") || report.contains("123456789012") || report.contains("3210")
                || report.contains("KIOSK") || report.contains(card.body)) {
            throw new AssertionError("Trip preferences, payment subtotals, settlements, or report privacy failed after reload.");
        }
        byte[] currentBook = TripBook.encode(List.of(trip));
        byte[] oldBook = java.util.Arrays.copyOf(currentBook, currentBook.length - 37);
        java.nio.ByteBuffer.wrap(oldBook).putInt(1);
        var upgraded = TripBook.decode(oldBook).get(0);
        if (!upgraded.choices().equals(trip.choices()) || !upgraded.manual().isEmpty()
                || !upiItem.sms().equals(upi.body) || upiItem.isManual()) {
            throw new AssertionError("Existing trips or original SMS details were lost.");
        }
        var entered = Trip.ManualExpense.create("Roadside Café", 12_550, java.time.Instant.ofEpochMilli(start), Trip.Method.CASH);
        trip = trip.saveManual(entered);
        var manualSummary = trip.summarize(trip.scan(inbox).entries());
        var manualTotal = java.math.BigInteger.valueOf(52_553);
        if (!manualSummary.total().equals(manualTotal) || !manualSummary.byMethod().get(Trip.Method.CASH).equals(java.math.BigInteger.valueOf(12_550))
                || !entered.entry().isManual() || entered.entry().sms() != null
                || !trip.report(manualSummary).contains("Roadside Café | Cash | ₹125.50 | Manual")
                || trip.report(manualSummary).contains(upi.body)) {
            throw new AssertionError("A manual expense must appear in the subtotals, split, and report without SMS data.");
        }
        trip = trip.choose(entered.entry(), new Trip.Choice(false, null, "Ravi", List.of("Ravi"), java.util.Map.of("Ravi", 12_550L)));
        trip = TripBook.decode(TripBook.encode(List.of(trip))).get(0);
        if (!trip.manual().get(entered.id()).equals(entered) || !trip.choice(entered.entry()).payer().equals("Ravi")) {
            throw new AssertionError("Manual expense and split choices must survive an archive reload.");
        }
        var edited = new Trip.ManualExpense(entered.id(), entered.vendor(), 13_000, entered.time(), Trip.Method.CASH);
        trip = trip.saveManual(edited);
        if (!trip.choice(edited.entry()).custom().isEmpty() || !trip.choice(edited.entry()).payer().equals("Ravi")) {
            throw new AssertionError("Changing a manual amount must preserve the payer and clear the old custom amount.");
        }
        try {
            trip.saveManual(Trip.ManualExpense.create("Outside dates", 100, java.time.Instant.ofEpochMilli(end), Trip.Method.CASH));
            throw new AssertionError("A manual expense outside the trip was accepted.");
        } catch (IllegalArgumentException expected) {}
        var weighted = upgraded.withExtras(upgraded.extras().defaults(TripExtras.Mode.PERCENT,
            java.util.Map.of("You", 2500L, "Ravi", 5000L, "Anu", 2500L)));
        if (weighted.shares(upiItem, Trip.Choice.DEFAULT).get("Ravi") != 5001L
                || weighted.withExtras(weighted.extras().equal(upiItem.id(), true)).shares(upiItem, Trip.Choice.DEFAULT).get("Ravi") != 3334L) {
            throw new AssertionError("Weighted defaults and equal overrides must round deterministically.");
        }
        var rate = TripExtras.Exchange.create("USD", new BigDecimal("12.34"), new BigDecimal("83.12345"), first);
        var foreign = Trip.ManualExpense.create("Airport meal", rate.paise(), java.time.Instant.ofEpochMilli(start), Trip.Method.CARD);
        weighted = weighted.saveManual(foreign);
        weighted = weighted.withExtras(weighted.extras().exchange(foreign.id(), rate).receipt(foreign.id(),
            new TripExtras.Receipt(new byte[]{1, 2, 3}, List.of(new TripExtras.Line("Meal", rate.paise())))));
        var restoredExtras = TripBook.decode(TripBook.encode(List.of(weighted))).get(0);
        if (!restoredExtras.extras().exchanges().get(foreign.id()).equals(rate)
                || !java.util.Arrays.equals(restoredExtras.extras().receipts().get(foreign.id()).image(), new byte[]{1, 2, 3})
                || !restoredExtras.report(restoredExtras.summarize(restoredExtras.scan(inbox).entries())).contains("Settlement currency INR")) {
            throw new AssertionError("Receipt data, rate date or settlement currency lost on restore.");
        }
        var legitimate = new Ledger.Message("WALLET",
            "INR 100.01 debited via UPI to STORENOVA. UTR: 991234567890.", start + 99_000, 1, false);
        var pair = upgraded.scan(List.of(upi, legitimate));
        var kept = upgraded.reconciled(upgraded.reconciliation().keep(upiItem.id(), CategoryReview.fingerprint(legitimate)));
        if (pair.possibleDuplicates().isEmpty() || !kept.scan(List.of(upi, legitimate)).possibleDuplicates().isEmpty()
                || kept.summarize(kept.scan(List.of(upi, legitimate)).entries()).total().longValueExact() != 20_002) {
            throw new AssertionError("Keeping separate same-amount purchases must preserve both charges.");
        }
        var reconciled = upgraded.reconciled(upgraded.reconciliation().link(upiItem, duplicateItem));
        var refundSms = message("Refund of INR 40.00 credited to your account.", end + 86_400_000);
        var creditSms = message("INR 40.00 credited to your account from Ravi via UPI.", end + 90_000_000);
        reconciled = reconciled.reconciled(reconciled.reconciliation().refund(upiItem, refundSms));
        var payment = new TripReconciliation.Payment("Ravi", "You", 4_000L, java.time.Instant.ofEpochMilli(creditSms.date),
            "Local note", CategoryReview.fingerprint(creditSms));
        reconciled = reconciled.reconciled(reconciled.reconciliation().payment(payment));
        var reconciledSummary = reconciled.summarize(reconciled.scan(inbox).entries());
        if (!reconciledSummary.total().equals(java.math.BigInteger.valueOf(36_003))
                || !reconciledSummary.refunded().equals(java.math.BigInteger.valueOf(4_000))
                || !reconciledSummary.balances().get("Ravi").settled().equals(java.math.BigInteger.valueOf(4_000))) {
            throw new AssertionError("A post-trip refund and partial repayment must adjust trip balances.");
        }
        var smallTrip = Trip.create("Refund after settlement", first, last, zone).addTraveler("Ravi");
        var settled = smallTrip.reconciled(smallTrip.reconciliation().payment(new TripReconciliation.Payment(
            "Ravi", "You", 5_000, java.time.Instant.ofEpochMilli(end), "", null)));
        settled = settled.reconciled(settled.reconciliation().refund(upiItem, refundSms));
        var reverse = settled.summarize(List.of(upiItem));
        if (!reverse.balances().get("Ravi").overpaid() || reverse.transfers().size() != 1
                || !reverse.transfers().get(0).from().equals("You")
                || reverse.transfers().get(0).amount().longValueExact() != 2_000) {
            throw new AssertionError("A refund after settlement must surface the overpayment and reverse the balance.");
        }
        byte[] observed = TripBook.encode(List.of(upgraded.saveManual(entered)));
        byte[] previousRelease = java.util.Arrays.copyOf(observed, observed.length - 33);
        java.nio.ByteBuffer.wrap(previousRelease).putInt(2);
        if (!TripBook.decode(previousRelease).get(0).manual().containsKey(entered.id())) {
            throw new AssertionError("Existing 0.13 trip data must survive the upgrade.");
        }
        var reconciledInbox = new java.util.ArrayList<>(inbox);
        reconciledInbox.add(refundSms);
        reconciledInbox.add(creditSms);
        // Make both alerts included to confirm reconciliation subtracts the duplicate exactly once.
        var openBoth = reconciled.choose(duplicateItem, Trip.Choice.DEFAULT);
        if (!openBoth.summarize(openBoth.scan(inbox).entries()).total().equals(reconciledSummary.total())
                || openBoth.reconciled(openBoth.reconciliation().unlink(duplicateItem.id()))
                    .summarize(openBoth.scan(inbox).entries()).total().subtract(reconciledSummary.total()).longValueExact() != 10_001) {
            throw new AssertionError("Linked duplicates must count once and undo must restore the second expense.");
        }
        var daily = DailyLedger.EMPTY.addCategory("Holiday meals")
            .annotate(upi, "Family lunch", "trip, food", "Holiday meals")
            .budget(YearMonth.from(first), "Holiday meals", 15_000);
        var query = new DailyLedger.Query("storenova", first, last, new BigDecimal("60.00"), new BigDecimal("60.02"),
            Trip.Method.CARD, "Holiday meals", "food");
        var patched = new WorkbenchData(new Archive.State(reconciledInbox, Set.of()), List.of(reconciled), daily);
        var roundTrip = WorkbenchData.decode(patched.encode());
        if (!query.matches(roundTrip.daily(), roundTrip.adjustments(), upi, zone)
                || query.matches(roundTrip.daily(), roundTrip.adjustments(), maybeDuplicate, zone)
                || !"Family lunch".equals(roundTrip.daily().note(upi))
                || roundTrip.daily().budget(YearMonth.from(first), "Holiday meals") != 15_000) {
            throw new AssertionError("Search, annotations, and budgets must use reconciled expenses after restore.");
        }
        var bill = message("Your loan EMI total amount due INR 5000 on 25/11/2026.", start);
        var train = message("Your train departs 20 Nov 2026 at 18:30.", start);
        var due = DueReminder.from(bill, daily);
        var appointment = DueReminder.from(train, daily);
        if (due == null || due.paise() != 500_000 || !due.at().toLocalDate().equals(LocalDate.of(2026, 11, 25))
                || appointment == null || appointment.at().getHour() != 18 || appointment.at().getMinute() != 30
                || DueReminder.from(message("Appointment 20 Nov 2026 without a time", start), daily) != null) {
            throw new AssertionError("Clear bill, EMI, and appointment reminders were not parsed correctly.");
        }
        var data = new WorkbenchData(new Archive.State(reconciledInbox, Set.of()), List.of(reconciled));
        var encoded = Vault.encrypt(data.encode(), "a test password".toCharArray());
        var recovered = WorkbenchData.decode(Vault.decrypt(encoded, "a test password".toCharArray()));
        var empty = new WorkbenchData(new Archive.State(List.of(), Set.of()), List.of());
        var restored = empty.merge(recovered).merge(recovered);
        if (!restored.trips().equals(List.of(reconciled)) || restored.inbox().messages().size() != reconciledInbox.size()
                || !restored.adjustments().duplicates().contains(duplicateItem.id())
                || !restored.adjustments().repayments().contains(CategoryReview.fingerprint(creditSms))) {
            throw new AssertionError("Fresh and idempotent encrypted restore must preserve reconciliations.");
        }
        var otherTrip = smallTrip.reconciled(smallTrip.reconciliation().payment(payment));
        try {
            new WorkbenchData(data.inbox(), List.of(reconciled, otherTrip)).encode();
            throw new AssertionError("The same incoming SMS was accepted in two trips.");
        } catch (java.io.IOException expected) {}
        byte[] damaged = encoded.clone();
        damaged[damaged.length - 1] ^= 1;
        try {
            restored.merge(WorkbenchData.decode(Vault.decrypt(damaged, "a test password".toCharArray())));
            throw new AssertionError("A damaged backup was accepted.");
        } catch (AEADBadTagException expected) {
            if (restored.trips().size() != 1 || restored.inbox().messages().size() != reconciledInbox.size()) {
                throw new AssertionError("A rejected backup changed the existing state.");
            }
        }
        try {
            reconciled.reconciliation().payment(payment);
            throw new AssertionError("One SMS settled more than one obligation.");
        } catch (IllegalArgumentException expected) {}
        String paymentId = reconciled.reconciliation().payments().keySet().iterator().next();
        if (!reconciled.reconciled(reconciled.reconciliation().undo(paymentId))
                .summarize(reconciled.scan(inbox).entries()).balances().get("Ravi").settled().equals(java.math.BigInteger.ZERO)) {
            throw new AssertionError("Undo must recalculate outstanding balances.");
        }
        trip = trip.removeManual(entered.id());
        if (!trip.manual().isEmpty() || trip.choices().containsKey(entered.id())) {
            throw new AssertionError("Removing a manual expense left a stale split.");
        }
        try {
            trip.choose(upiItem, new Trip.Choice(false, null, "You", List.of("You"), java.util.Map.of("You", 1L)));
            throw new AssertionError("An incomplete custom split was accepted.");
        } catch (IllegalArgumentException expected) {}
    }

    private static void checkSms(FinanceSms.Kind kind, String amount, String body) {
        var result = FinanceSms.parse(1, body);
        if (result == null || result.kind != kind || result.amount.compareTo(new BigDecimal(amount)) != 0) {
            throw new AssertionError("Unexpected financial classification: " + body);
        }
    }

    private static Ledger.Message message(String body, long date) {
        return new Ledger.Message("BANK", body, date, 1, false);
    }
}
