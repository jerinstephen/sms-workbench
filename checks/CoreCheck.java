package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;
import app.smsworkbench.domain.text.SmsLinks;
import app.smsworkbench.domain.text.SmsNumbers;
import java.util.Map;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import javax.crypto.AEADBadTagException;

public final class CoreCheck {
    private static void forecastChecks() throws Exception {
        var today = java.time.LocalDate.of(2028, 1, 31);
        var amounts = new java.util.HashMap<java.time.LocalDate, Double>();
        var model = ExpenseForecast.Model.read(new java.io.ByteArrayInputStream("SWB-SEASONAL-1 0.6 0.25".getBytes()));
        assert !new ExpenseForecast(amounts, today, model).sufficient();
        for (int i = 1; i <= 28; i++) amounts.put(today.minusDays(i), 100d);
        amounts.put(today, 90000d);
        var fitted = new ExpenseForecast(amounts, today, model);
        assert fitted.sufficient() && fitted.days == 28 && fitted.active == 28;
        assert Math.abs(fitted.monthly(java.time.YearMonth.of(2028, 2)) - 2900) < .001;
        for (int i = 1; i <= 28; i += 7) amounts.put(today.minusDays(i), 800d);
        fitted = new ExpenseForecast(amounts, today, model);
        assert fitted.daily(today.plusDays(6)) > fitted.daily(today.plusDays(7));
        try {
            ExpenseForecast.Model.read(new java.io.ByteArrayInputStream("SWB-SEASONAL-1 NaN 1".getBytes()));
            throw new AssertionError("Accepted invalid model weights.");
        } catch (java.io.IOException expected) { }
    }

    public static void main(String[] args) throws Exception {
        forecastChecks();
        senderHeaderChecks();
        vendorExtractorChecks();
        vendorRulesChecks();
        reviewGrouping5kChecks();
        cardBillPaymentChecks();
        bulkCategoryRemovalChecks();
        checkDailyWidget();
        checkCardWidget();
        checkWidgetInsights();
        checkWidgetComparison();
        if (ThemePalette.values().length != 8 || ThemePalette.saved(null) != ThemePalette.ROSE
                || ThemePalette.saved("PINE") != ThemePalette.EMERALD
                || ThemePalette.saved("LAVENDER") != ThemePalette.MIDNIGHT
                || ThemePalette.saved("AMBER") != ThemePalette.SUNSET)
            throw new AssertionError("Theme defaults or migration failed.");
        for (var palette : ThemePalette.values()) {
            for (String mode : new String[]{"system", "light", "dark", "amoled"}) {
                for (boolean deviceDark : new boolean[]{true, false}) {
                    var theme = ThemeTokens.resolve(palette, mode, deviceDark, palette.primary, palette.secondary);
                    if (ThemeTokens.contrast(theme.ink(), theme.surface()) < 4.5
                            || ThemeTokens.contrast(theme.accent(), theme.tint()) < 4.5
                            || ThemeTokens.contrast(theme.muted(), theme.tint()) < 4.5
                            || ThemeTokens.contrast(theme.onHero(), theme.hero()) < 4.5
                            || ThemeTokens.contrast(theme.income(), theme.surface()) < 4.5
                            || ThemeTokens.contrast(theme.expense(), theme.surface()) < 4.5
                            || "amoled".equals(mode) && theme.background() != 0xFF000000)
                        throw new AssertionError("Theme contrast failed for " + palette + " " + mode);
                }
            }
        }
        long exampleReceipt = Instant.parse("2026-11-25T05:45:00Z").toEpochMilli();
        var debit = new Ledger.Message("VM-HDFCBK",
            "Sent Rs.40.00\nFrom HDFC Bank A/C *7642\nTo SAMPLE CAFE\nOn 24/11/26\nRef 123456780001\nSMS BLOCK UPI",
            exampleReceipt, 1, false);
        var exampleCredit = new Ledger.Message("VM-HDFCBK",
            "Rs.154 credited to A/c XX7642 from Asha Rao on 25/11/26 at 09:30 AM via UPI.", exampleReceipt, 1, false);
        var cardDebit = new Ledger.Message("VM-HDFCBK",
            "INR 500 spent on credit card ending 9876 at SAMPLE MART on 2026-11-25 12:45.",
            exampleReceipt, 1, false);
        var unknown = new Ledger.Message("VM-HDFCBK", "Rs.100 credited to A/c XX7642 via UPI.", exampleReceipt, 1, false);
        var detailZone = java.time.ZoneOffset.UTC;
        if (!TransactionParties.from(debit, false).equals(new TransactionParties("HDFC Bank · •••• 7642", "SAMPLE CAFE"))
                || !TransactionParties.from(exampleCredit, true).equals(new TransactionParties("Asha Rao", "HDFC Bank · •••• 7642"))
                || !TransactionParties.from(cardDebit, false).equals(new TransactionParties("Card · •••• 9876", "SAMPLE MART"))
                || !"Unknown".equals(TransactionParties.from(unknown, true).fromLabel())
                || !Trip.time(debit, detailZone).received() || Trip.time(debit, detailZone).instant().toEpochMilli() != exampleReceipt
                || Trip.time(exampleCredit, detailZone).received()
                || !Trip.time(exampleCredit, detailZone).instant().equals(Instant.parse("2026-11-25T09:30:00Z")))
            throw new AssertionError("Transaction details must preserve direction, masking and timestamp provenance.");
        var compactCard = new Ledger.Message("VM-HDFCBK",
            "Spent Rs.15.50 On HDFC Bank Card 7642 At SAMPLE CAFE On 2026-11-25:10:22:12. Not You?",
            exampleReceipt, 1, false);
        if (!TransactionParties.hasCardDetails(compactCard.body) || TransactionParties.hasCardDetails(debit.body)
                || compactCard.transaction() == null || Trip.time(compactCard, detailZone).received()
                || !Trip.time(compactCard, detailZone).instant().equals(Instant.parse("2026-11-25T10:22:12Z")))
            throw new AssertionError("Bank-card details should recognize inline card numbers and timestamps.");
        var bankNotice = new Ledger.Message("VM-HDFCBK", "Available Bal in HDFC Bank A/c XX7642 as on yesterday:24-NOV-26 is INR 304.25.", exampleReceipt, 1, false);
        var promo = new Ledger.Message("VM-HDFCBK", "Exclusive offer. INR 100 credited to your A/c XX7642. Apply now.", exampleReceipt, 1, false);
        var bankOtp = new Ledger.Message("VM-HDFCBK", "Your OTP is 728493 for a card transaction.", exampleReceipt, 1, false);
        var personalAlert = new Ledger.Message("+919000000001", exampleCredit.body, exampleReceipt, 1, false);
        var outgoing = new Ledger.Message(debit.sender, debit.body, exampleReceipt, 2, false);
        var allowed = BankSmsScope.filter(new Archive.State(List.of(debit, exampleCredit, bankNotice, promo, bankOtp, personalAlert, outgoing), Set.of()));
        if (!allowed.messages().equals(List.of(debit, exampleCredit, bankNotice)))
            throw new AssertionError("Finance-only import must filter offers, OTPs, personal and sent SMS.");
        var journal = DailyLedger.EMPTY.budget(YearMonth.of(2026,11), "Food", 5000)
            .annotate(personalAlert, "Personal note", "", "").annotate(debit, "Bank note", "", "");
        var scopedJournal = journal.withMessageDetailsFor(allowed.messages());
        if (!scopedJournal.note(personalAlert).isEmpty() || !"Bank note".equals(scopedJournal.note(debit))
                || scopedJournal.budget(YearMonth.of(2026,11), "Food") != 5000)
            throw new AssertionError("Filtering an imported journal must keep budgets and only retained message details.");
        var oldCardLimit = new Ledger.Message("VM-HDFCBK", "Available credit limit on Credit Card XX7642: INR 12,000.", exampleReceipt - 1, 1, false);
        var currentCardLimit = new Ledger.Message("VM-HDFCBN", "Available credit limit on Credit Card XX7642: INR 7,500.", exampleReceipt + 1, 1, false);
        var statement = new Ledger.Message("VM-HDFCBK", "Statement for Credit Card XX7642. Total amount due INR 325.10.", exampleReceipt + 2, 1, false);
        var debitCard = new Ledger.Message("VM-HDFCBK", "Spent Rs.20 on debit card 7642 at SAMPLE SHOP.", exampleReceipt + 3, 1, false);
        var dcFooter = new Ledger.Message("VM-HDFCBK", "Spent Rs.1000 From HDFC Bank Card x2179 At ..HIS GRACE AGENCI_ On 2026-09-16:22:07:30 Bal Rs.6491.45 Not You? Call 18002586161/SMS BLOCK DC  2179 to 7308080808", exampleReceipt, 1, false);
        if (Trip.classify(dcFooter.body) != Trip.Method.DEBIT_CARD
                || Ledger.expense(dcFooter).compareTo(new BigDecimal("1000")) != 0
                || !CardAccounts.index(List.of(dcFooter), detailZone, FinanceAdjustments.EMPTY).isEmpty()
                || CardAccounts.isDebitCard(dcFooter.body.replace("DC  2179", "DC  9999")))
            throw new AssertionError("HDFC matching debit card footer must classify the purchase as debit card");
        var cardData = CardAccounts.index(List.of(oldCardLimit, statement, compactCard, debitCard, currentCardLimit, exampleCredit),
            detailZone, FinanceAdjustments.EMPTY);
        if (cardData.size() != 1 || !cardData.get(0).credit() || cardData.get(0).available().source() != currentCardLimit
                || cardData.get(0).outstanding() != null || cardData.get(0).statement().amount().compareTo(new BigDecimal("325.10")) != 0
                || cardData.get(0).spending().get(YearMonth.of(2026, 11)).compareTo(new BigDecimal("15.50")) != 0
                || BankBalances.latest(List.of(statement, currentCardLimit), detailZone).size() != 0
                || !BankSmsScope.includes(currentCardLimit))
            throw new AssertionError("Credit card SMS totals and reported balances must stay separate from bank accounts.");
        var vpaDebit = new Ledger.Message("VM-HDFCBK", "HDFC Bank: Rs 3000.00 debited from a/c **6897 on 31-08-23 to VPA cc.1234567890123456@axisbank(UPI Ref No 123456789012). Not you? Call on 18002586161 to report", exampleReceipt, 1, false);
        if (vpaDebit.transaction() == null || vpaDebit.transaction().kind != FinanceSms.Kind.EXPENSE
            || vpaDebit.transaction().amount.compareTo(new BigDecimal("3000.00")) != 0
            || Trip.classify(vpaDebit.body) != Trip.Method.UPI || TransactionParties.hasCardDetails(vpaDebit.body)
            || !CardAccounts.index(List.of(vpaDebit), detailZone, FinanceAdjustments.EMPTY).isEmpty())
            throw new AssertionError("A cc-prefixed payee VPA must stay a UPI debit and cannot identify a card");
        String offer = "HDFC Bank Credit Card 9084 bill of Rs. %s can be paid in parts. Convert txns into EMIs. Check\neligibility:https://1.hdfc.bank.in/HDFCBK/s/example";
        var firstBill = new Ledger.Message("VM-HDFCBK", String.format(offer, "54537.43"), exampleReceipt, 1, false);
        var newerBill = new Ledger.Message("VM-HDFCBK", String.format(offer, "60085.28"), exampleReceipt+1, 1, false);
        var offered = CardAccounts.index(List.of(newerBill, firstBill), detailZone, FinanceAdjustments.EMPTY).get(0);
        if (offered.statement().source() != newerBill || !offered.spending().isEmpty() || newerBill.transaction() != null
            || !offered.id().lastFour().equals("9084") || !BankSmsScope.includes(newerBill))
            throw new AssertionError("Bill reminders must show the latest reported amount without recording a charge");
        var cycle = CardAccounts.cycle(java.time.LocalDate.of(2026, 11, 19), 19, 8);
        if (!cycle.start().toString().equals("2026-10-20") || !cycle.end().toString().equals("2026-11-19")
            || !cycle.due().toString().equals("2026-12-08")
            || !CardAccounts.cycle(cycle.end().plusDays(1),19,8).start().equals(cycle.end().plusDays(1)))
            throw new AssertionError("Statement cycles must not overlap");
        var closing = java.time.LocalDate.of(2026,11,19);
        var billSms = new Ledger.Message("VM-HDFCBK", String.format(offer, "54537.43"),
            closing.plusDays(4).atStartOfDay(detailZone).toInstant().toEpochMilli(), 1, false);
        var estimateCard = new CardAccounts.Account(offered.id(), true, null, null,
            new CardAccounts.Balance(new BigDecimal("54537.43"), billSms), Map.of(),
            Map.of(closing, new BigDecimal("900"), closing.plusDays(1), new BigDecimal("1000")), List.of(), List.of(), List.of(new CardAccounts.Charge(billSms, new BigDecimal("-1000"))), null);
        var estimate = CardAccounts.estimate(estimateCard, new BigDecimal("732000"), 19, detailZone, closing.plusDays(6));
        if (!estimate.closing().equals(closing) || estimate.available().compareTo(new BigDecimal("676462.57")) != 0)
            throw new AssertionError("Subtract only purchases after statement close, including those before the reminder");
        var purchase = new Ledger.Message("VM-HDFCBK", "Spent Rs.5000 on HDFC Bank Credit Card 9084 at TEST SHOP", exampleReceipt, 1, false);
        var repayment = new Ledger.Message("VM-HDFCBK", "Payment of Rs.5000 received towards your HDFC Bank Credit Card 9084", exampleReceipt+1, 1, false);
        var receipt = new Ledger.Message("HDFCBK", "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 321.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 1234 ON 30-11-2026.YOUR AVAILABLE LIMIT IS RS. 9800.77", 1L, 1, false);
        var receiptCard = CardAccounts.index(List.of(receipt), detailZone, FinanceAdjustments.EMPTY).get(0);
        assert receiptCard.id().lastFour().equals("1234");
        assert receiptCard.payments().get(0).amount().compareTo(new BigDecimal("321.00")) == 0;
        assert receiptCard.available().amount().compareTo(new BigDecimal("9800.77")) == 0;
        assert receiptCard.spending().isEmpty();
        var center = CardAccounts.index(List.of(purchase, repayment, firstBill), detailZone, FinanceAdjustments.EMPTY).get(0);
        if (center.recent().size() != 1 || center.recent().get(0).amount().intValueExact() != 5000
            || center.payments().size() != 1 || center.payments().get(0).amount().intValueExact() != 5000
            || Ledger.expense(repayment) != null || Ledger.expense(firstBill) != null)
            throw new AssertionError("Card repayment and EMI offer must not duplicate purchase spending.");
        long anchor = billSms.date;
        var partial = new Ledger.Message("VM-HDFCBK", "Payment of Rs.2000 received towards your HDFC Bank Credit Card 9084 Ref 123456789012", anchor+1000, 1, false);
        var secondNotice = new Ledger.Message("AD-HDFCBK", partial.body, anchor+2000, 1, false);
        var refund = new Ledger.Message("VM-HDFCBK", "Refund of Rs.200 credited to HDFC Bank Credit Card 9084", anchor+3000, 1, false);
        var other = new Ledger.Message("VM-HDFCBK", partial.body.replace("9084","4444"), anchor+4000, 1, false);
        var bought = new Ledger.Message("VM-HDFCBK", purchase.body, anchor+500, 1, false);
        var issued = new Ledger.Message("VM-HDFCBK", "Statement for Credit Card 9084 has been generated. Total amount due INR 1000.", anchor, 1, false);
        var beforeIssue = new Ledger.Message("VM-HDFCBK", "Spent Rs.900 on HDFC Bank Credit Card 9084 at EARLY SHOP", anchor-1000, 1, false);
        var laterOffer = new Ledger.Message("VM-HDFCBK", firstBill.body, anchor+2000, 1, false);
        var tracked = CardAccounts.index(List.of(beforeIssue, issued, bought, partial, laterOffer), detailZone, FinanceAdjustments.EMPTY).get(0);
        var afterBill = new PostStatementSpend();
        afterBill.add(tracked, closing.plusDays(6), detailZone, null, FinanceAdjustments.EMPTY);
        if (afterBill.amount().compareTo(new BigDecimal("5000")) != 0 || !afterBill.label(2).contains("1/2"))
            throw new AssertionError("Count only purchases after issuance, even on the same day");
        var untracked = new PostStatementSpend();
        untracked.add(offered, closing.plusDays(6), detailZone, null, FinanceAdjustments.EMPTY);
        if (untracked.amount() != null) throw new AssertionError("An offer alone cannot date bill generation");
        var scheduledSpend = new PostStatementSpend();
        scheduledSpend.add(estimateCard, closing.plusDays(6), detailZone, 19, FinanceAdjustments.EMPTY);
        if (scheduledSpend.amount().intValueExact()!=1000 || !scheduledSpend.label(1).contains("estimated"))
            throw new AssertionError("Scheduled cutoff excludes purchases on closing day");
        var events = new java.util.ArrayList<>(List.of(billSms, partial, secondNotice, refund, other, bought));
        for (boolean snapshot : new boolean[]{false,true}) {
            if (snapshot) events.add(new Ledger.Message("VM-HDFCBK", "Available credit limit on Credit Card XX9084: INR 690000.",anchor+2500,1,false));
            var cards = CardAccounts.index(events,detailZone,FinanceAdjustments.EMPTY);
            var card = cards.stream().filter(c -> c.id().lastFour().equals("9084")).findFirst().orElseThrow();
            var result = CardAccounts.estimate(card,new BigDecimal("732000"),19,detailZone,closing.plusDays(6));
            if (cards.size()!=2 || result.payments().intValueExact()!=2000 || result.purchases().intValueExact()!=5000 ||
                result.available().compareTo(new BigDecimal(snapshot ? "690200" : "674662.57"))!=0)
                throw new AssertionError("Incorrect per-card estimate " + result);
        }
        {
        var csv = "date,merchant,debit,credit,reference\n2026-11-20,Example store,123.00,,ref-1\n";
        var imported = StatementCsv.preview(new java.io.StringReader(csv),List.of(),detailZone).get(0);
        if (!imported.status().equals("Missing") || !BankSmsScope.includes(imported.entry()) ||
            !StatementCsv.preview(new java.io.StringReader(csv),List.of(imported.entry()),detailZone).get(0).status().equals("Existing reference"))
            throw new AssertionError("CSV preview and re-import protection");
        var peer = new Ledger.Message("AD-HDFCBK",bought.body, bought.date+100,1,false);
        var original = new Ledger.Message("VM-HDFCBK",bought.body+" Ref 123456789999",bought.date,1,false);
        peer = new Ledger.Message("AD-HDFCBK",peer.body+" Ref 123456789999",peer.date,1,false);
        var pair = List.of(original,peer);
        var duplicate = SpendingReview.scan(pair,YearMonth.of(2026,11),detailZone).stream().filter(m->m.type().equals("Duplicate")).findFirst().orElseThrow();
        var state = new WorkbenchData(new Archive.State(pair,Set.of()),List.of(),DailyLedger.EMPTY.with(duplicate.key(),"confirmed"));
        var restored = WorkbenchData.decode(Vault.decrypt(Vault.encrypt(state.encode(),"review round trip".toCharArray()),"review round trip".toCharArray()));
        if(restored.adjustments().duplicates().size()!=1 || !restored.daily().withMessageDetailsFor(pair).get(duplicate.key()).equals("confirmed")
            || !new WorkbenchData(restored.inbox(),List.of(),restored.daily().with(duplicate.key(),"")).adjustments().duplicates().isEmpty())
            throw new AssertionError("Review decision and undo after encrypted restore");
        }
        var links = SmsLinks.find("Pay at (https://example.com/pay?ref=3), or visit www.example.org/path! "
            + "Avoid https://user@example.com and intent://example.com. Ignore id@www.example.net.");
        if (!links.toString().equals("[https://example.com/pay?ref=3, https://www.example.org/path]"))
            throw new AssertionError("SMS links must preserve HTTP(S) links and reject unsupported or misleading addresses: " + links);
        estimatedBalances();
        var balances = BankBalances.latest(java.util.Arrays.asList(
            new Ledger.Message("VM-HDFCBK-S", "A/c XX1234 Avl Bal: INR 1,000.50", 3, 1, false),
            new Ledger.Message("AX-HDFCBK", "A/c XX1234 Avl Bal INR 500", 1, 1, false),
            new Ledger.Message("VM-KOTAKB", "Account XX9876 Available balance is Rs. 2,500", 4, 1, false),
            new Ledger.Message("VM-HDFCBK", "Credit card X1234 Avl Bal INR 90000", 5, 1, false),
            new Ledger.Message("1234567890", "HDFC account XX1234 Avl Bal INR 99999", 6, 1, false)), java.time.ZoneOffset.UTC);
        var hdfcDaily = BankBalances.latest(java.util.Arrays.asList(
            new Ledger.Message("VM-HDFCBK-S", "Available Bal in HDFC Bank A/c XX7642 as on yesterday:24-NOV-26 is INR 12,345.67. Cheques are subject to clearing.For updated A/C Bal dial 18000000000.",
                java.time.Instant.parse("2026-11-25T05:00:00Z").toEpochMilli(), 1, false)), java.time.ZoneOffset.UTC);
        var trend = BankBalances.history(java.util.Arrays.asList(
            new Ledger.Message("VM-HDFCBK", "UPDATE: INR 123.00 debited from HDFC Bank XX7642 on 07-AUG-26. Info: EMI. Avl bal:INR 879.31",
                java.time.Instant.parse("2026-11-25T06:00:00Z").toEpochMilli(), 1, false),
            new Ledger.Message("VM-HDFCBK-S", "Available Bal in HDFC Bank A/c XX7642 as on yesterday:24-NOV-26 is INR 12,345.67.",
                java.time.Instant.parse("2026-11-25T05:00:00Z").toEpochMilli(), 1, false)), java.time.ZoneOffset.UTC);
        if (trend.size() != 1 || trend.get(0).points().size() != 2 || !trend.get(0).latest().amount().toPlainString().equals("12345.67")
                || !trend.get(0).points().get(0).day().equals(java.time.LocalDate.of(2026, 8, 7)))
            throw new AssertionError("HDFC debit and daily SMS must share one account and respect their balance dates.");
        if (hdfcDaily.size() != 1 || !hdfcDaily.get(0).amount().toPlainString().equals("12345.67")
                || !hdfcDaily.get(0).account().equals("7642") || !hdfcDaily.get(0).asOf().equals(java.time.LocalDate.of(2026, 11, 24)))
            throw new AssertionError("HDFC daily balance format failed.");
        if (balances.size() != 2 || balances.get(0).received() != 3 || !balances.get(0).account().equals("1234")
                || !balances.get(0).amount().toPlainString().equals("1000.50")
                || !balances.get(1).amount().toPlainString().equals("2500"))
            throw new AssertionError("Latest bank balance, sender filtering or card exclusion failed.");
        if (!"Promotions".equals(Ledger.label(new Ledger.Message("SHOP", "Weekend offers and coupons", 1, 1, false)))
                || !"OTP".equals(Ledger.label(new Ledger.Message("SHOP", "Your OTP is 839214. See our offers.", 1, 1, false))))
            throw new AssertionError("Offer classification must recognize plurals and preserve OTP precedence.");
        if (!"002854".equals(OtpCode.fromSms("Your verification code is 002854. Do not share."))
                || !"0912".equals(OtpCode.fromSms("0912 is your OTP. Ref 12345678."))
                || !"123456".equals(OtpCode.fromSms("OTP: 123456 for card ending 4824."))
                || !"4682".equals(OtpCode.fromSms("Your OTP is: 4682.@www.zee5.com 4682 - ZEE5"))
                || !"A4J9Q".equals(OtpCode.fromSms("Your security code is: A4J9Q."))
                || !"001234".equals(OtpCode.fromSms("OTP: #001234."))
                || !"6412".equals(OtpCode.fromSms("Sign in to Example.\n@example.com #6412"))
                || !List.of("123456", "987654").equals(OtpCode.candidates("OTP: 123456 and new OTP: 987654"))
                || OtpCode.fromSms("OTP: 123456 and new OTP: 987654") != null
                || OtpCode.fromSms("Invoice 123456 is due tomorrow.") != null
                || OtpCode.fromSms("Your OTP is 123456789.") != null
                || FinanceSms.parse(1, "Your login code is 123456. INR 600 debited from account.") != null) {
            throw new AssertionError("Verification code extraction must preserve leading zeroes and reject ambiguous or unrelated numbers.");
        }
        if (!OtpCode.isFresh("001234", 500, 500)
                || !OtpCode.isFresh("001234", 500, 120499)
                || OtpCode.isFresh("001234", 500, 120500)
                || OtpCode.isFresh("001234", 500, 499)
                || OtpCode.isFresh("001234", -1, 500)
                || OtpCode.isFresh("not-a-code", 500, 500)) {
            throw new AssertionError("Notification copy must reject stale, future, and invalid codes.");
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
        CategorySplit.validate(List.of(new CategorySplit.Part("Food", 1),
            new CategorySplit.Part("Food", 1)), new BigDecimal("0.02"));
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
        checkUpiTrip(zone);
        checkHdfcTrip(zone);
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

    private static void checkCardWidget() {
        var day = LocalDate.of(2026, 11, 26);
        var zone = ZoneId.of("Asia/Kolkata");
        long now = day.atStartOfDay(zone).toInstant().toEpochMilli();
        var oldBill = new Ledger.Message("VM-HDFCBK", "HDFC Bank Credit Card 9084 statement generated. Total amount due Rs.36342.", now - 8 * 86_400_000L, 1, false);
        var offer = new Ledger.Message("VM-HDFCBK", "HDFC Bank Credit Card 9084 bill of Rs. 54537.43 can be paid in parts. Convert txns into EMIs.", now - 5 * 86_400_000L, 1, false);
        var purchase = new Ledger.Message("VM-HDFCBK", "INR 16481.28 spent on HDFC Bank credit card ending 9084 at SAMPLE MART.", now - 86_400_000L, 1, false);
        var accounts = CardAccounts.index(List.of(oldBill, offer, purchase), zone, FinanceAdjustments.EMPTY);
        var account = accounts.get(0);
        var billing = CardBillingSummary.from(account, day, zone, true, 19, 8);
        var builder = new CardWidgetSummary.Builder();
        builder.add(account, billing, day);
        var totals = builder.build();
        if (totals.cards() != 1 || totals.bills() != 1 || !totals.quoted()
                || new BigDecimal("16481.28").compareTo(totals.cycleSpend()) != 0
                || BigDecimal.ZERO.compareTo(totals.todaySpend()) != 0
                || new BigDecimal("54537.43").compareTo(totals.remaining()) != 0
                || !LocalDate.of(2026, 12, 19).equals(totals.nextBill())
                || !LocalDate.of(2026, 12, 8).equals(totals.paymentDue())) {
            throw new AssertionError("Card widget must match Accounts and use the configured dates: " + totals);
        }
        var repayment = new Ledger.Message("VM-HDFCBK", "Payment of Rs.100 received for HDFC Bank Credit Card 9084.", now, 1, false);
        var paidAccount = CardAccounts.index(List.of(oldBill, offer, purchase, repayment), zone, FinanceAdjustments.EMPTY).get(0);
        var paid = CardBillingSummary.from(paidAccount, day, zone, true, 19, 8);
        if (paid.remaining().compareTo(new BigDecimal("54437.43")) != 0 || paid.spending().compareTo(billing.spending()) != 0)
            throw new AssertionError("Repayments reduce the bill and leave spending unchanged.");
        var unconfigured = CardBillingSummary.from(account, day, zone, false, 19, 8);
        if (unconfigured.paymentDue() != null || unconfigured.cycle() != null || unconfigured.paid() != null)
            throw new AssertionError("Unconfigured cards must not invent a payment date.");
    }

    private static void checkWidgetComparison() {
        var total = new BigDecimal("25405.41");
        var previous = SpendingComparison.from(total, new BigDecimal("9700.63"));
        var average = SpendingComparison.from(total, new BigDecimal("3954.64"));
        var zero = SpendingComparison.from(total, BigDecimal.ZERO);
        var lower = SpendingComparison.from(new BigDecimal("50"), new BigDecimal("200"));
        if (previous.change().compareTo(new BigDecimal("15704.78")) != 0
                || previous.percent().compareTo(new BigDecimal("161.9")) != 0
                || average.change().compareTo(new BigDecimal("21450.77")) != 0
                || average.percent().compareTo(new BigDecimal("542.4")) != 0
                || zero.change().compareTo(total) != 0 || zero.percent() != null
                || lower.percent().compareTo(new BigDecimal("-75.0")) != 0)
            throw new AssertionError("Widget comparisons must use each reference amount as its own baseline.");
    }

    private static void checkWidgetInsights() {
        var day = LocalDate.of(2026, 12, 1);
        var zone = ZoneId.of("Asia/Kolkata");
        long start = day.atStartOfDay(zone).toInstant().toEpochMilli();
        var today = message("Rs. 85.50 debited from a/c XX10 via UPI to SWIGGY.", start);
        var yesterday = message("Rs. 30 debited from a/c XX10 via UPI to SWIGGY.", start - 1);
        var category = Ledger.category(today);
        var journal = DailyLedger.EMPTY.budget(YearMonth.from(day), category, 8000);
        var data = new WorkbenchData(new Archive.State(List.of(today, yesterday), Set.of()), List.of(), journal);
        String planKey = "plan:" + YearMonth.from(day) + ":";
        var plan = journal.with(planKey+"income", "10000").with(planKey+"emi","1000")
            .with(planKey+"bills","500").with(planKey+"utilities","200");
        var outlook = MonthlyOutlook.from(new WorkbenchData(data.inbox(), List.of(), plan), day, zone, new ExpenseForecast.Model(0,0));
        if (outlook.available().compareTo(new BigDecimal("8214.50")) != 0 || outlook.emi().intValueExact() != 1000
                || outlook.nextSpend() != null || outlook.points() != 0)
            throw new AssertionError("Live savings deduct fixed reserves and everyday spending once");
        var electric = message("Rs. 125 debited from a/c XX10 via UPI to utility.", start+1000);
        var tagged = plan.annotate(electric, "", "", "Utilities");
        var withBill = new WorkbenchData(new Archive.State(List.of(today, yesterday, electric), Set.of()), List.of(), tagged);
        var updated = MonthlyOutlook.from(withBill, day.plusDays(2), zone, new ExpenseForecast.Model(0,0));
        if (updated.available().compareTo(outlook.available()) != 0 || updated.points() != 1)
            throw new AssertionError("Covered utilities must not reduce savings twice; one completed quiet day earns one point");
        var info = WidgetSpendingInsights.from(data, FinanceAdjustments.EMPTY, day, zone);
        if (info.today().compareTo(new BigDecimal("85.50")) != 0
                || info.yesterday().compareTo(new BigDecimal("30")) != 0
                || info.categoryBudget().compareTo(new BigDecimal("80")) != 0
                || info.budgetedSpend().compareTo(info.today()) != 0
                || info.monthAverage().compareTo(info.today()) != 0
                || info.daily().size() != 1 || info.monthly().size() != 1 || info.overBudget().size() != 1
                || info.overBudget().get(0).amount().compareTo(new BigDecimal("5.50")) != 0)
            throw new AssertionError("Widget spending insights must respect month boundaries and budgets: " + info);
    }

    private static void checkDailyWidget() {
        var zone = ZoneId.of("Asia/Kolkata");
        var day = LocalDate.of(2026, 11, 26);
        long start = day.atStartOfDay(zone).toInstant().toEpochMilli();
        var card = message("INR 500 spent on credit card ending 9876 at SAMPLE MART.", start);
        var duplicate = message("INR 500 spent on credit card ending 9876 at SAMPLE MART.", start + 1);
        var upi = message("Rs. 85.50 debited from a/c XX10 via UPI to SAMPLE CAFE.", start);
        var corrected = message("Rs. 40 debited from a/c XX10.", start);
        var repayment = message("Rs.500 debited towards your credit card bill via UPI.", start);
        var credit = message("Rs.60 credited to A/c XX10 via UPI.", start);
        var debit = message("INR 200 spent on debit card ending 1234 at SAMPLE MART.", start);
        var yesterday = message("Rs. 100 debited from a/c XX10 via UPI to SAMPLE CAFE.", start - 1);
        var tomorrow = message("Rs. 200 debited from a/c XX10 via UPI to SAMPLE CAFE.", start + 86_400_000);
        var data = new WorkbenchData(new Archive.State(
            List.of(card, duplicate, upi, corrected, repayment, credit, debit, yesterday, tomorrow), Set.of()), List.of());
        var changes = new FinanceAdjustments(Set.of(duplicate.fingerprint()), Map.of(card.fingerprint(), 2500L),
            Set.of(), Map.of(corrected.fingerprint(), Trip.Method.UPI));
        var totals = DailyWidgetTotals.from(data, day, zone, changes);
        if (totals.card().compareTo(new BigDecimal("475")) != 0
                || totals.upi().compareTo(new BigDecimal("125.50")) != 0) {
            throw new AssertionError("Daily widget totals crossed date or payment boundaries: " + totals);
        }
        var empty = DailyWidgetTotals.from(data, day.minusDays(2), zone, changes);
        if (empty.card().signum() != 0 || empty.upi().signum() != 0) {
            throw new AssertionError("Empty daily widget must show zero for both methods.");
        }
    }

    private static void checkHdfcTrip(ZoneId zone) {
        var day = LocalDate.of(2026, 11, 24);
        long stamp = day.atTime(15, 0).atZone(zone).toInstant().toEpochMilli();
        // Synthetic account suffix, payee and reference reproduce the multiline HDFC layout.
        String payment = "Sent Rs.40.00\nFrom HDFC Bank A/C *1234\nTo SAMPLE CAFE\nOn 24/11/26\nRef 123456789012"
            + "\nNot You?\nCall support/SMS BLOCK UPI to the bank";
        for (String text : List.of(payment, payment.replace("\n", "\r\n"))) {
            var sms = message(text, stamp);
            if (sms.transaction() == null || sms.transaction().kind != FinanceSms.Kind.EXPENSE
                    || CategorySplit.paise(sms.transaction().amount) != 4000 || Trip.classify(text) != Trip.Method.UPI) {
                throw new AssertionError("The multiline HDFC alert was not recognized as a ₹40 UPI debit.");
            }
            var trip = Trip.create("HDFC example", day, day, zone);
            var scan = trip.scan(List.of(sms));
            if (scan.entries().size() != 1 || !scan.entries().get(0).display().equals("SAMPLE CAFE")
                    || trip.summarize(scan.entries()).byMethod().get(Trip.Method.UPI).longValueExact() != 4000) {
                throw new AssertionError("The HDFC UPI debit did not reach the trip and its UPI subtotal.");
            }
        }
        for (String text : List.of(payment.replace("Sent", "Received"), payment.replace("BLOCK UPI", "BLOCK CARD"),
                payment.replace("Not You?", "Payment failed. Not You?"))) {
            var transaction = FinanceSms.parse(1, text);
            if (transaction != null && transaction.kind == FinanceSms.Kind.EXPENSE && FinanceSms.isUpi(text)) {
                throw new AssertionError("A credit, failed alert or unrelated HDFC rail was identified as UPI spending.");
            }
        }
    }

    private static void checkUpiTrip(ZoneId zone) throws Exception {
        var first = LocalDate.of(2026, 11, 10);
        long start = first.atStartOfDay(zone).toInstant().toEpochMilli();
        var outgoing = new String[] {
            "UPI/DR/123456789012/CAFE. Amount INR: 80.50. Avl Amt Rs. 1800.",
            "Rs75.25 sent to cafe@ybl. If not initiated by you, call the bank.",
            "UPI payment of Rs 35 to CAFE completed. UTR 123456789014.",
            "Account XX402 DR by INR40. UPI ref 123456789015.",
            "INR 10.00 debited from your A/c and credited to VPA cafe@okaxis on UPI.",
            "INR 20 paid towards the cafe bill via UPI. Not you?"
        };
        var inbox = new java.util.ArrayList<Ledger.Message>();
        long[] paise = {8050, 7525, 3500, 4000, 1000, 2000};
        long sum = 0;
        for (int i = 0; i < outgoing.length; i++) {
            // The final fixture uses the bank phrasing that used to select the transfer branch.
            String raw = i == 5 ? outgoing[i].replace("paid towards", "debited for payment towards") : outgoing[i];
            var item = message(raw, start + i * 1000);
            if (item.transaction() == null || item.transaction().kind != FinanceSms.Kind.EXPENSE
                    || CategorySplit.paise(item.transaction().amount) != paise[i] || Trip.classify(raw) != Trip.Method.UPI) {
                throw new AssertionError("An outgoing UPI notice was missed: " + raw);
            }
            inbox.add(item);
            sum += paise[i];
        }
        for (String raw : List.of(
                "UPI/CR/123456789099 Amount INR 90.",
                "UPI: INR 75 sent to cafe@ybl. Payment failed.",
                "UPI payment of INR 50 to cafe@ybl was not successful.",
                "UPI collect request for INR 25 to cafe@ybl.",
                "INR 500 debited for credit card payment via UPI.",
                "A refund of INR 45 was credited to your account by UPI.",
                "UPI notification sent to your mobile. Reward INR 20.")) {
            var item = message(raw, start);
            if (item.transaction() != null && item.transaction().kind == FinanceSms.Kind.EXPENSE) {
                throw new AssertionError("An ineligible UPI notice was counted as spending: " + raw);
            }
            inbox.add(item);
        }
        var trip = Trip.create("UPI trip", first, first, zone);
        var tripSum = trip.summarize(trip.scan(inbox).entries());
        if (tripSum.included().size() != outgoing.length || tripSum.byMethod().get(Trip.Method.UPI).longValueExact() != sum) {
            throw new AssertionError("Trip must show all outgoing UPI fixtures and total them in the UPI filter.");
        }
        var manual = Trip.ManualExpense.create("Cash", 1000L, Instant.ofEpochMilli(start), Trip.Method.CASH);
        trip = trip.saveManual(manual).choose(trip.scan(inbox).entries().get(0), Trip.Choice.DEFAULT.included(false));
        var later = trip.withDates(first.plusDays(1), first.plusDays(1));
        later = TripBook.decode(TripBook.encode(List.of(later))).get(0);
        if (!later.id().equals(trip.id()) || !later.choices().equals(trip.choices()) || !later.manual().containsKey(manual.id())
                || !later.scan(inbox).entries().isEmpty()
                || later.withDates(first, first).scan(inbox).entries().size() != outgoing.length + 1) {
            throw new AssertionError("Changing trip dates must preserve edits and refresh the shown date range.");
        }
        try {
            later.withDates(first.plusDays(1), first);
            throw new AssertionError("An inverted trip date range was accepted.");
        } catch (IllegalArgumentException expected) {}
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
                || !original.byMethod().get(Trip.Method.CARD).equals(java.math.BigInteger.valueOf(30_002))
                || !"Food".equals(trip.category(cardItem)) || !"Other".equals(trip.category(upiItem))
                || !"Petrol".equals(TripCategory.forVendor("Bharat Petroleum"))
                || !"Hotel".equals(TripCategory.forVendor("Lakeside Resort"))) {
            throw new AssertionError("Payment subtotals and automatic trip categories must use the included expenses.");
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
        var percent = new Trip.Choice(false, null, Trip.YOU, trip.travelers(),
            java.util.Map.of(trip.travelers().get(0), 3333L, trip.travelers().get(1), 3333L, trip.travelers().get(2), 3334L), true);
        var percentTrip = TripBook.decode(TripBook.encode(List.of(trip.choose(upiItem, percent)))).get(0);
        if (!percentTrip.choice(upiItem).equals(percent) ||
            percentTrip.shares(upiItem, percent).values().stream().mapToLong(Long::longValue).sum() != upiItem.amount())
            throw new AssertionError("Percentage split must survive restore and reconcile to the paise.");
        if (!percentTrip.reportShares(upiItem).get(2).endsWith("33.34%"))
            throw new AssertionError("Export must display the saved percentage.");
        var equalTrip = percentTrip.choose(upiItem, Trip.Choice.DEFAULT);
        if (!equalTrip.reportShares(upiItem).isEmpty())
            throw new AssertionError("Equal shares must omit export detail, including paise rounding.");
        byte[] currentBook = TripBook.encode(List.of(trip));
        byte[] versionFour = java.util.Arrays.copyOf(currentBook, currentBook.length - 5);
        java.nio.ByteBuffer.wrap(versionFour).putInt(4);
        if (!TripBook.decode(versionFour).get(0).extras().categories().isEmpty()) {
            throw new AssertionError("An existing trip must start with automatic categories.");
        }
        byte[] oldBook = java.util.Arrays.copyOf(currentBook, currentBook.length - 42);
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
                || !trip.report(manualSummary).contains("Roadside Café | Food | Cash | ₹125.50 | Manual")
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
        reconciled = reconciled.withExtras(reconciled.extras().category(upiItem.id(), "Petrol"));
        reconciled = TripBook.decode(TripBook.encode(List.of(reconciled))).get(0);
        var refundSms = message("Refund of INR 40.00 credited to your account.", end + 86_400_000);
        var creditSms = message("INR 40.00 credited to your account from Ravi via UPI.", end + 90_000_000);
        reconciled = reconciled.reconciled(reconciled.reconciliation().refund(upiItem, refundSms));
        var payment = new TripReconciliation.Payment("Ravi", "You", 4_000L, java.time.Instant.ofEpochMilli(creditSms.date),
            "Local note", CategoryReview.fingerprint(creditSms));
        reconciled = reconciled.reconciled(reconciled.reconciliation().payment(payment));
        var reconciledSummary = reconciled.summarize(reconciled.scan(inbox).entries());
        if (!reconciledSummary.total().equals(java.math.BigInteger.valueOf(36_003))
                || !reconciledSummary.refunded().equals(java.math.BigInteger.valueOf(4_000))
                || !reconciledSummary.byCategory().equals(java.util.Map.of("Petrol", java.math.BigInteger.valueOf(6_001),
                    "Food", java.math.BigInteger.valueOf(30_002)))
                || !reconciled.report(reconciledSummary).contains("Petrol: ₹60.01")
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
        byte[] previousRelease = java.util.Arrays.copyOf(observed, observed.length - 38);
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
        LocalDate snoozedDay = LocalDate.of(2026, 11, 26);
        var snoozed = daily.with("snooze:" + due.id(), Long.toString(snoozedDay.atTime(11, 0).atZone(zone).toInstant().toEpochMilli()));
        var calendar = ReminderMonth.index(List.of(bill, bill, train), snoozed, zone);
        if (calendar.get(snoozedDay).size() != 1 || calendar.containsKey(due.at().toLocalDate())
                || ReminderMonth.effective(due, snoozed, zone).getHour() != 11
                || !calendar.containsKey(appointment.at().toLocalDate())) {
            throw new AssertionError("Reminder calendar must group by local effective date and deduplicate alerts.");
        }
        var done = snoozed.with("paid:" + due.id(), "1");
        if (!ReminderMonth.index(List.of(bill), done, zone).containsKey(due.at().toLocalDate())) {
            throw new AssertionError("Completed bills must remain visible on their original due dates.");
        }
        var emptyTrip = Trip.create("New weekend", first, first, zone);
        if (!emptyTrip.summarize(emptyTrip.scan(List.of()).entries()).included().isEmpty()
                || emptyTrip.scan(List.of(upi)).entries().size() != 1) {
            throw new AssertionError("A trip can be created with or without matching SMS.");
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

    private static void estimatedBalances() {
        var india = ZoneId.of("Asia/Kolkata");
        var morning = bankAlert("Available Bal in HDFC Bank A/c XX7642 as on yesterday:24-NOV-26 is INR 10,000.00.", "02:45:00");
        var debit = bankAlert("Sent Rs.120.50\nFrom HDFC Bank A/C *7642\nTo SAMPLE CAFE\nOn 25/11/26\nRef 123456789012\nNot You? SMS BLOCK UPI", "03:01:00");
        var repeat = bankAlert("UPI Rs.120.50 debited from A/c XX7642 to SAMPLE CAFE. UPI Ref 123456789012.", "03:38:00");
        var sameAmount = bankAlert("UPI Rs.120.50 debited from A/c XX7642 to SAMPLE CAFE. UPI Ref 123456789013.", "03:39:00");
        var credit = bankAlert("Rs.400 credited to A/c XX7642 from SAMPLE CUSTOMER via UPI.", "03:40:00");
        var earlierToday = bankAlert("UPI Rs.9 debited from A/c XX7642 to SAMPLE MART.", "02:00:00");
        var lateYesterday = bankAlert("UPI Rs.50 debited from A/c XX7642 to SAMPLE MART on 24/11/26.", "04:00:00");
        var otherAccount = bankAlert("UPI Rs.999 debited from A/c XX3456.", "04:01:00");
        var recipientOnly = bankAlert("UPI Rs.300 debited and sent to A/c XX7642.", "04:02:00");
        var noAccount = bankAlert("UPI Rs.700 debited.", "04:02:00");
        var card = bankAlert("Rs.700 spent on credit card XX7642.", "04:03:00");
        var pending = bankAlert("Refund of INR 900 will be credited to A/c XX7642.", "04:04:00");
        var alerts = new java.util.ArrayList<>(List.of(credit, repeat, lateYesterday, morning, otherAccount, debit,
            earlierToday, noAccount, card, sameAmount, pending, recipientOnly));
        var history = BankBalances.history(alerts, india).get(0);
        if (history.latest().amount().compareTo(new BigDecimal("10000")) != 0 || history.points().size() != 1
                || history.estimate().amount().compareTo(new BigDecimal("10150")) != 0 || history.estimate().movements() != 4
                || history.estimate().updated() != credit.date)
            throw new AssertionError("Balance estimate must apply only later same-account movements once: " + history);
        var newReport = bankAlert("INR 400 credited to A/c XX7642 via UPI. Avl Bal: INR 10150.00.", "03:41:00");
        var delayed = bankAlert("UPI Rs.111 debited from A/c XX7642 on 25/11/26 at 08:00.", "04:20:00");
        var newDebit = bankAlert("UPI Rs.25.25 debited from A/c XX7642.", "04:25:00");
        var freshRefund = bankAlert("Refund of INR 5.10 credited to A/c XX7642.", "04:26:00");
        alerts.addAll(List.of(newReport, delayed, newDebit, freshRefund));
        history = BankBalances.history(alerts, india).get(0);
        if (history.latest().received() != newReport.date
                || history.estimate().amount().compareTo(new BigDecimal("10129.85")) != 0 || history.estimate().movements() != 2)
            throw new AssertionError("New bank balance must absorb prior movements and exclude old delayed alerts: " + history);
    }

    private static void cardBillPaymentChecks() {
        var india = ZoneId.of("Asia/Kolkata");
        long ts = Instant.parse("2026-11-30T08:00:00Z").toEpochMilli();
        var cardPay = new Ledger.Message("HDFCBK",
            "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 55161.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 9084 ON 30-11-2026. YOUR AVAILABLE LIMIT IS RS. 711999.77",
            ts, 1, false);
        var bankPay = new Ledger.Message("HDFCBK",
            "Rs. 55161.00 debited from a/c XX1234 towards credit card XX9084.",
            ts - 60_000L, 1, false);
        var cardPurchase = new Ledger.Message("HDFCBK",
            "Rs. 1250.00 spent on HDFC Credit Card XX9084 at SWIGGY.",
            ts - 120_000L, 1, false);

        if (cardPay.transaction() == null || cardPay.transaction().kind != FinanceSms.Kind.TRANSFER
                || !FinanceSms.cardPayment(cardPay.body) || Ledger.expense(cardPay) != null
                || !"Payments".equals(Ledger.category(cardPay))
                || !"9084".equals(TransactionParties.cardSuffix(cardPay.body))
                || CardAccounts.availableLimit(cardPay.body).compareTo(new BigDecimal("711999.77")) != 0
                || CategoryReview.eligible(cardPay)) {
            throw new AssertionError("Card payment SMS must classify as non-expense card repayment");
        }
        if (bankPay.transaction() == null || bankPay.transaction().kind != FinanceSms.Kind.TRANSFER
                || !FinanceSms.cardPayment(bankPay.body) || Ledger.expense(bankPay) != null
                || !"Payments".equals(Ledger.category(bankPay)) || CategoryReview.eligible(bankPay)) {
            throw new AssertionError("Bank debit paying credit card must classify as non-expense card repayment");
        }
        if (cardPurchase.transaction() == null || cardPurchase.transaction().kind != FinanceSms.Kind.EXPENSE
                || Ledger.expense(cardPurchase).compareTo(new BigDecimal("1250.00")) != 0) {
            throw new AssertionError("Real card purchase must remain an expense");
        }
        var batch = new ReviewBatch(List.of(cardPay, bankPay, cardPurchase), DailyLedger.EMPTY, FinanceAdjustments.EMPTY);
        if (!batch.pending.isEmpty() || !batch.groups(DailyLedger.EMPTY, FinanceAdjustments.EMPTY).isEmpty()
                || ReviewBatch.uncategorizedTotal(batch.pending, DailyLedger.EMPTY, FinanceAdjustments.EMPTY).signum() != 0) {
            throw new AssertionError("Card repayments must not enter uncategorized review queue");
        }
        var analytics = MonthAnalytics.index(List.of(cardPay, bankPay), india).get(YearMonth.of(2026, 11));
        if (analytics != null && analytics.total.expenses.signum() != 0
                || !"Card Bill Payment".equals(VendorExtractor.extract(cardPay.body).name())) {
            throw new AssertionError("Card repayments must be excluded from MonthAnalytics expenses and labeled Card Bill Payment");
        }
        var reviewMatches = SpendingReview.scan(List.of(cardPay, bankPay, cardPurchase), YearMonth.of(2026, 11), india);
        for (var m : reviewMatches) {
            if ("Category".equals(m.type()) && (m.first() == cardPay || m.first() == bankPay)) {
                throw new AssertionError("Card repayments must not trigger Category review match");
            }
        }
    }

    private static void bulkCategoryRemovalChecks() throws Exception {
        long ts = Instant.parse("2026-11-30T08:00:00Z").toEpochMilli();
        var ym = YearMonth.of(2026, 11);
        var groceryMsg = new Ledger.Message("BANK", "Rs. 450.00 debited from a/c XX1234 via UPI to ZEPTO.", ts, 1, false);
        var customMsg = new Ledger.Message("BANK", "Rs. 300.00 debited from a/c XX1234 via UPI to HOBBYSHOP.", ts + 1000, 1, false);
        var foodMsg = new Ledger.Message("BANK", "Rs. 200.00 debited from a/c XX1234 via UPI to LOCALCAFE.", ts + 2000, 1, false);
        var splitMsg = new Ledger.Message("BANK", "Rs. 500.00 debited from a/c XX1234 via UPI to BIGMART.", ts + 3000, 1, false,
            null, List.of(new CategorySplit.Part("Groceries", 30000L), new CategorySplit.Part("Food", 20000L)));
        var excludedMsg = new Ledger.Message("BANK", "Rs. 100.00 debited from a/c XX1234 via UPI to INTERNAL.", ts + 4000, 1, false,
            Ledger.EXCLUDED, null);
        var msgs = List.of(groceryMsg, customMsg, foodMsg, splitMsg, excludedMsg);

        DailyLedger before = DailyLedger.EMPTY
            .addCategory("Hobbies")
            .annotate(customMsg, "", "", "Hobbies")
            .annotate(foodMsg, "", "", "Food")
            .budget(ym, "Groceries", 100000L)
            .budget(ym, "Hobbies", 50000L)
            .budget(ym, "Other", 25000L);

        DailyLedger after = before;
        for (String from : List.of("Groceries", "Hobbies", "Other")) {
            if ("Other".equals(from)) {
                // Calling with from == toId throws; "Other" is always protected
                continue;
            }
            after = after.reassignCategory(from, "Other", msgs, FinanceAdjustments.EMPTY, true);
        }
        // Built-in Groceries hidden via hidecat:, custom Hobbies deleted from name:
        if (!"1".equals(after.get("hidecat:Groceries")) || after.categories().contains("Groceries"))
            throw new AssertionError("Built-in removed category must be hidden via hidecat:");
        if (after.categories().contains("Hobbies") || !after.get("name:hobbies").isEmpty() || !after.get("hidecat:Hobbies").isEmpty())
            throw new AssertionError("Custom removed category must be deleted without hidecat:");
        if (!after.categories().contains("Other"))
            throw new AssertionError("Other must always be kept");
        // Budgets merged into Other
        if (after.budget(ym, "Other") != 175000L || after.budget(ym, "Groceries") != 0 || after.budget(ym, "Hobbies") != 0)
            throw new AssertionError("Budgets of removed categories must merge into target: " + after.budget(ym, "Other"));
        // Moved items & preserved manual/split/excluded items
        if (!"Other".equals(after.category(groceryMsg)) || !"Other".equals(after.category(customMsg)))
            throw new AssertionError("Removed categories' items must move to Other");
        if (!"Food".equals(after.category(foodMsg)))
            throw new AssertionError("Kept manual categories must not change");
        if (!splitMsg.hasSplit() || after.allocations(FinanceAdjustments.EMPTY, splitMsg).size() != 2)
            throw new AssertionError("Split allocations must be preserved");
        if (!Ledger.EXCLUDED.equals(excludedMsg.categoryOverride) || Ledger.expense(excludedMsg) != null)
            throw new AssertionError("Excluded messages must stay excluded");
        // Undo restores exact previous state
        DailyLedger restored = DailyLedger.decode(before.encode());
        if (!restored.categories().contains("Groceries") || !restored.categories().contains("Hobbies")
                || restored.budget(ym, "Groceries") != 100000L || restored.budget(ym, "Other") != 25000L
                || !"Hobbies".equals(restored.category(customMsg)))
            throw new AssertionError("Undo must restore previous DailyLedger state");
        if (!DailyLedger.isDefaultUsualCategory("Households") || !DailyLedger.isDefaultUsualCategory("utils")
                || !DailyLedger.isDefaultUsualCategory("EMI") || !DailyLedger.isDefaultUsualCategory("Subscription"))
            throw new AssertionError("Default usual category matcher must match case-insensitively");
    }

    private static void senderHeaderChecks() {
        if (!"HDFCBK".equals(SenderHeader.normalize("JX-HDFCBK-S"))
                || !"HDFCBK".equals(SenderHeader.normalize("VM-HDFCBK"))
                || !"HDFCBK".equals(SenderHeader.normalize("AD-HDFCBK-T"))
                || !"HDFCBN".equals(SenderHeader.normalize("BP-HDFCBN"))
                || !"KOTAKB".equals(SenderHeader.normalize("AX-KOTAKB-S"))) {
            throw new AssertionError("SenderHeader normalization failed");
        }
    }

    private static void vendorExtractorChecks() {
        // 1. HDFC UPI multi-line -> NAME
        var p1 = VendorExtractor.extract("Sent Rs.150.00\nFrom HDFC Bank A/C *1234\nTo SAMPLE ROASTERY\nOn 24/11/26\nRef 987654321098");
        if (p1.kind() != VendorExtractor.Kind.NAME || !"SAMPLE ROASTERY".equals(p1.name())) {
            throw new AssertionError("Template 1 failed: " + p1);
        }
        // 2. VPA debit -> VPA (lowercased prefix before @)
        var p2 = VendorExtractor.extract("Rs. 320.00 debited from a/c **1234 on 24-11-26 to VPA Bakery.Shop@okaxis (UPI Ref No 123456789012)");
        if (p2.kind() != VendorExtractor.Kind.VPA || !"bakery.shop".equals(p2.name())) {
            throw new AssertionError("Template 2 failed: " + p2);
        }
        // 3. Account-to-account -> ACCOUNT_ONLY
        var p3 = VendorExtractor.extract("Rs. 5000.00 debited from HDFC Bank A/c **1234 on 24-11-26 to A/c **5678 (UPI Ref 123456789012)");
        if (p3.kind() != VendorExtractor.Kind.ACCOUNT_ONLY) {
            throw new AssertionError("Template 3 failed: " + p3);
        }
        // 4. Kotak UPI -> VPA
        var p4 = VendorExtractor.extract("Sent Rs.210.00 from Kotak Bank AC X1234 to cornercafe@ybl on 24-11-26. UPI Ref 123456789012.");
        if (p4.kind() != VendorExtractor.Kind.VPA || !"cornercafe".equals(p4.name())) {
            throw new AssertionError("Template 4 failed: " + p4);
        }
        // 5. Card bill payment -> CARD_PAYMENT
        var p5a = VendorExtractor.extract("Paid Rs. 10000.00 For: Credit Card payment From HDFC Bank A/c XX1234.");
        var p5b = VendorExtractor.extract("DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 55161.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 9084 ON 30-11-2026.");
        if (p5a.kind() != VendorExtractor.Kind.CARD_PAYMENT || p5b.kind() != VendorExtractor.Kind.CARD_PAYMENT) {
            throw new AssertionError("Template 5 failed: " + p5a + " / " + p5b);
        }
        // 6. ATM withdrawal -> ATM
        var p6 = VendorExtractor.extract("Withdrawn Rs.2000 From HDFC Bank Card x1234 At NORTH PLAZA ATM On 24-11-26.");
        if (p6.kind() != VendorExtractor.Kind.ATM || !p6.name().startsWith("ATM: NORTH PLAZA")) {
            throw new AssertionError("Template 6 failed: " + p6);
        }
        // 7. Mandate -> NAME
        var p7 = VendorExtractor.extract("INR 2500.00 debited to HDFC Bank A/C No XX1234 towards ACME HOUSING FINANCE / 987654 with UMRN HDFC00001234.");
        if (p7.kind() != VendorExtractor.Kind.NAME || !"ACME HOUSING FINANCE".equals(p7.name())) {
            throw new AssertionError("Template 7 failed: " + p7);
        }
        // 8. Card mandate -> NAME
        var p8 = VendorExtractor.extract("INR 499.00 will be debited on 01/12/26 from HDFC Bank Card 1234 for STREAMING PLUS | ID:SUB12345");
        if (p8.kind() != VendorExtractor.Kind.NAME || !"STREAMING PLUS".equals(p8.name())) {
            throw new AssertionError("Template 8 failed: " + p8);
        }
        // 9. Card spend -> NAME (strip leading dots)
        var p9 = VendorExtractor.extract("Rs. 640.00 spent on HDFC Card XX9084 at ..FRESH GROCERIES on 24-11-26.");
        if (p9.kind() != VendorExtractor.Kind.NAME || !"FRESH GROCERIES".equals(p9.name())) {
            throw new AssertionError("Template 9 failed: " + p9);
        }
    }

    private static void vendorRulesChecks() {
        // High vs medium confidence & built-in dictionary mapping
        var foodMatch = VendorRules.match("SAMPLE CAFE", DailyLedger.EMPTY);
        if (foodMatch == null || !"Food".equals(foodMatch.category()) || !"high".equals(foodMatch.confidence())) {
            throw new AssertionError("Expected Food high match: " + foodMatch);
        }
        var shopMatch = VendorRules.match("FLIPKART PAYMENTS", DailyLedger.EMPTY);
        if (shopMatch == null || !"Shopping".equals(shopMatch.category()) || !"medium".equals(shopMatch.confidence())) {
            throw new AssertionError("Expected Shopping medium match: " + shopMatch);
        }
        // User-category-matched rules ("Entertainment") unsuggested if absent, matched if present
        if (VendorRules.match("PVR CINEMAS", DailyLedger.EMPTY) != null) {
            throw new AssertionError("Entertainment should stay unsuggested when user has no Entertainment category");
        }
        var withEnt = DailyLedger.EMPTY.addCategory("Entertainment");
        var entMatch = VendorRules.match("PVR CINEMAS", withEnt);
        if (entMatch == null || !"Entertainment".equals(entMatch.category())) {
            throw new AssertionError("Entertainment should match user's Entertainment category: " + entMatch);
        }
        // Non-spending outcomes: Investments & user-configured self_ids
        var invMatch = VendorRules.match("GROWW INVEST TECH", DailyLedger.EMPTY);
        if (invMatch == null || invMatch.outcome() != VendorRules.Outcome.EXCLUDE_NON_SPENDING || !Ledger.EXCLUDED.equals(invMatch.category())) {
            throw new AssertionError("Investments must be excluded: " + invMatch);
        }
        var selfJournal = DailyLedger.EMPTY.with("self_ids", "Alex Mercer, alex.self@okaxis");
        if (!VendorRules.matchesSelfId("Alex Mercer", selfJournal) || !VendorRules.matchesSelfId("alex.self", selfJournal)
                || VendorRules.matchesSelfId("Sample Bakery", selfJournal)) {
            throw new AssertionError("Self ID matching failed");
        }
        // Manual override is never overwritten
        long ts = Instant.parse("2026-11-30T08:00:00Z").toEpochMilli();
        var manualMsg = new Ledger.Message("BANK", "Rs. 450.00 spent on Card XX1234 at SAMPLE CAFE on 30-11-26.", ts, 1, false, "Gifts");
        var autoRes = AutoCategorizer.classify(manualMsg, DailyLedger.EMPTY, java.util.Collections.emptyMap(), true);
        if (!"Gifts".equals(autoRes.category()) || !AutoCategorizer.SOURCE_USER.equals(autoRes.source())) {
            throw new AssertionError("Manual category must never be overwritten: " + autoRes);
        }
    }

    private static void reviewGrouping5kChecks() {
        long ts = Instant.parse("2026-11-30T08:00:00Z").toEpochMilli();
        String[] headers = {"JX-HDFCBK-S", "VM-HDFCBK", "AD-HDFCBK-T", "AX-KOTAKB-S"};
        String[] merchants = {"LOCAL CAFE", "CORNER BAKERY", "CITY ROASTERY", "TECH MART", "NORTH PHARMACY", "Alex Mercer"};
        var rows = new java.util.ArrayList<Ledger.Message>(5200);
        for (int i = 0; i < 5200; i++) {
            String h = headers[i % headers.length];
            long t = ts - i * 120_000L;
            if (i % 10 == 0) {
                rows.add(new Ledger.Message(h, "Rs. " + (100 + (i % 50)) + ".00 debited from HDFC Bank A/c **1234 on 30-11-26 to A/c **5678 (UPI Ref " + (100000000000L + i) + ")", t, 1, false));
            } else {
                String m = merchants[i % merchants.length];
                rows.add(new Ledger.Message(h, "Sent Rs." + (50 + (i % 90)) + ".00\nFrom HDFC Bank A/C *1234\nTo " + m + "\nOn 30/11/26\nRef " + (200000000000L + i) + "\nSMS BLOCK UPI", t, 1, false));
            }
        }
        long startNs = System.nanoTime();
        var batch = new ReviewBatch(rows, DailyLedger.EMPTY, FinanceAdjustments.EMPTY);
        var groups = batch.groups(DailyLedger.EMPTY, FinanceAdjustments.EMPTY);
        long elapsedMs = Math.round((System.nanoTime() - startNs) / 1e6);
        System.out.println("5k ReviewBatch: " + groups.size() + " groups in " + elapsedMs + " ms (pending=" + batch.pending.size() + ")");
        if (groups.size() < 5 || groups.size() > 15) {
            throw new AssertionError("Expected payee-grouped review (not 1 giant sender group), got " + groups.size());
        }
        if (!groups.get(groups.size() - 1).noNameGroup()) {
            throw new AssertionError("No Name in SMS groups must sort last");
        }
        boolean foundPerson = false;
        for (var g : groups) {
            if ("Alex Mercer".equals(g.title()) && g.personLike() && g.suggestedCategory().isEmpty()) foundPerson = true;
        }
        if (!foundPerson) throw new AssertionError("Person payee must be flagged as Person and never auto-categorized");
    }

    private static Ledger.Message bankAlert(String body, String utcTime) {
        return new Ledger.Message("VM-HDFCBK", body, Instant.parse("2026-11-25T" + utcTime + "Z").toEpochMilli(), 1, false);
    }
}
