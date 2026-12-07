package app.smsworkbench;

import java.math.*;
import java.time.*;
import java.util.*;

public final class AwarenessCheck {
    public static void main(String[] args) {
        var zone=ZoneOffset.UTC;
        var today=LocalDate.of(2026,11,29);
        long midday=today.atTime(12,0).toInstant(zone).toEpochMilli();
        var first=new Ledger.Message("HDFCBK","INR 100 debited via UPI to Cafe.",midday-2000,1,false);
        var debit=new Ledger.Message("HDFCBK","INR 40 debited via UPI to Cafe.",midday,1,false);
        var october=new Ledger.Message(first.sender,first.body,today.minusMonths(1).atStartOfDay().toInstant(zone).toEpochMilli(),1,false);
        var journal=DailyLedger.EMPTY.budget(YearMonth.from(today),"Food",3100000);
        for (var rows:List.of(List.of(october,first),List.of(october,first,debit))) {
            var data=new WorkbenchData(new Archive.State(rows,Set.of()),List.of(),journal);
            assert Awareness.monthTotals(data,debit,zone).get("Food").intValueExact()==140;
            assert Awareness.totalLine(data,debit,zone).contains(" of ");
        }
        var corrected=new WorkbenchData(new Archive.State(List.of(first,debit),Set.of()),List.of(),
            journal.with("category:"+debit.fingerprint(),"Household"));
        assert Awareness.monthTotals(corrected,debit,zone).get("Household").intValueExact()==40;
        assert !Awareness.totalLine(corrected,debit,zone).contains(" of ");
        var plan=journal.with("payday:date",today.plusDays(10).toString()).with("payday:balance","7200")
            .with("payday:goal","1000").with("payday:since",Long.toString(midday-3000));
        var allowance=PaydayPlan.today(plan,List.of(first,debit),FinanceAdjustments.EMPTY,today,zone,List.of());
        assert allowance.dayBudget().intValueExact()==620;
        assert allowance.left().intValueExact()==480;
        assert !PaydayPlan.today(journal,List.of(),FinanceAdjustments.EMPTY,today,zone,List.of()).invitation().isEmpty();
        assert Awareness.comparison(new BigDecimal("500"),new BigDecimal("250"),new BigDecimal("40000")).contains("2 hours");
        assert Awareness.comparison(BigDecimal.ONE,BigDecimal.ZERO,BigDecimal.ZERO).isEmpty();
        assert DueReminder.shortfall(10005_00,new BigDecimal("4800")).intValueExact()==5205;
        assert DueReminder.shortfall(10005_00,null).signum()==0;
        var bill=new DueReminder("id","EMI",10005_00,today.atTime(9,0),debit);
        assert bill.notifyAt(journal.with("lead:id","7"),zone)==today.minusDays(7).atTime(9,0).toInstant(zone).toEpochMilli();
        assert bill.notifyAt(journal.with("snooze:id",Long.toString(midday)),zone)==midday;
        assert NotificationPolicy.allows(0,0,false) && !NotificationPolicy.allows(0,1,false);
        assert NotificationPolicy.allows(1,1,false) && !NotificationPolicy.allows(1,2,false);
        assert NotificationPolicy.allows(2,2,false) && !NotificationPolicy.allows(2,3,false);
        assert !NotificationPolicy.allows(2,1,true);
        var batch=new ReviewBatch(List.of(),journal,FinanceAdjustments.EMPTY);
        assert !batch.record("cafe","Food");
        assert !batch.record("other","Food");
        assert !batch.record("cafe","Household");
        assert batch.record("cafe","Food");
        assert !batch.record("cafe","Food");
        assert !batch.record("","Food");

        // 1. Daily amount & default 68/32 UPI/card split
        var emptySplit = PaydayPlan.split(
            journal.with("payday:date", today.plusDays(10).toString()).with("payday:balance", "6200"),
            List.of(), FinanceAdjustments.EMPTY, today, zone, List.of(), List.of(), null, null, null);
        assert emptySplit.upiSharePercent() == 68;
        assert emptySplit.upi().dayBudget().compareTo(new BigDecimal("421.60")) == 0;
        assert emptySplit.card().dayBudget().compareTo(new BigDecimal("198.40")) == 0;
        assert emptySplit.combinedDaily().compareTo(new BigDecimal("620.00")) == 0;

        // 2. Inferred 60-day UPI and card split (75% UPI / 25% Card)
        var cardDebit = new Ledger.Message("HDFCBK", "INR 100 spent on Credit Card XX9084 at Store.", midday - 86_400_000L, 1, false);
        var upiHistory = new Ledger.Message("HDFCBK", "INR 300 debited via UPI to Cafe.", midday - 86_400_000L, 1, false);
        int inferred = PaydayPlan.inferUpiShare(journal, List.of(upiHistory, cardDebit), FinanceAdjustments.EMPTY, today, zone, List.of());
        assert inferred == 75;

        // 3. Over-limit state: spending 500 on a 421.60 UPI budget -> overToday > 0, left == 0, tomorrow adjusted
        var bigUpi = new Ledger.Message("HDFCBK", "INR 500 debited via UPI to Mart.", midday, 1, false);
        var overPlan = journal.with("payday:date", today.plusDays(10).toString())
            .with("payday:balance", "6700").with("payday:upi_share", "68").with("payday:since", Long.toString(midday - 1000));
        var overSplit = PaydayPlan.split(overPlan, List.of(bigUpi), FinanceAdjustments.EMPTY,
            today, zone, List.of(), List.of(), null, null, null);
        assert overSplit.upi().left().signum() == 0;
        assert overSplit.upi().overToday().compareTo(BigDecimal.ZERO) > 0;
        assert overSplit.upi().tomorrow().compareTo(overSplit.upi().dayBudget()) < 0;

        // 4. Payday-day reset: payday == today -> "Set your payday" invitation
        var paydayReset = PaydayPlan.split(
            journal.with("payday:date", today.toString()).with("payday:balance", "5000"),
            List.of(), FinanceAdjustments.EMPTY, today, zone, List.of(), List.of(), null, null, null);
        assert "Set your payday".equals(paydayReset.invitation());

        // 5. Card billing cycle Safe to Spend: close 19, today Nov 29 -> 21 days left until Dec 19, max 30,000
        var ccMsg = new Ledger.Message("HDFCBK", "INR 100 spent on Credit Card XX9084 at Store.", midday - 86_400_000L * 20, 1, false);
        var ccAccount = CardAccounts.index(List.of(ccMsg), zone, FinanceAdjustments.EMPTY).get(0);
        var ccSummary = CardBillingSummary.from(ccAccount, today, zone, true, 19, 8, null);
        assert ccSummary.daysLeftInCycle() == 21;
        var ccPlan = PaydayPlan.cardToday(journal, ccAccount, ccSummary, new BigDecimal("200"),
            new BigDecimal("30000"), today, 10, "");
        assert ccPlan.hasCycle();
        assert ccPlan.dayBudget().compareTo(new BigDecimal("1428.57")) == 0;
        assert ccPlan.toPayday().compareTo(new BigDecimal("30000")) == 0;

        // 6. Widget state logic (over, locked, hidden, not set up, stale, empty, on track)
        assert WidgetState.classify(true, false, false, false, false, false) == WidgetState.Kind.LOCKED;
        assert WidgetState.classify(false, true, false, false, false, false) == WidgetState.Kind.HIDDEN;
        assert WidgetState.classify(false, false, true, false, false, false) == WidgetState.Kind.NOT_SET_UP;
        assert WidgetState.classify(false, false, false, true, false, false) == WidgetState.Kind.EMPTY;
        assert WidgetState.classify(false, false, false, false, true, false) == WidgetState.Kind.OVER_TODAY;
        assert WidgetState.classify(false, false, false, false, false, true) == WidgetState.Kind.STALE;
        assert WidgetState.classify(false, false, false, false, false, false) == WidgetState.Kind.ON_TRACK;
        assert "₹80 over today".equals(WidgetState.statusLabel(WidgetState.Kind.OVER_TODAY, "₹80", ""));
        assert "Tomorrow ₹412".equals(WidgetState.footerLabel(WidgetState.Kind.OVER_TODAY, "₹412", "", ""));
        assert "Updated 2:05 pm".equals(WidgetState.statusLabel(WidgetState.Kind.STALE, "", "2:05 pm"));

        // 7. Goals, challenges, streaks & quiet reset
        var threeDaysAgo = new Ledger.Message("HDFCBK", "INR 200 debited via UPI to Cafe.", midday - 3L * 86_400_000L, 1, false);
        assert MindfulGoals.noSpendStreak(List.of(threeDaysAgo), today, zone) == 3;
        var spentTodayMsg = new Ledger.Message("HDFCBK", "INR 100 debited via UPI to Mart.", midday, 1, false);
        assert MindfulGoals.noSpendStreak(List.of(threeDaysAgo, spentTodayMsg), today, zone) == 0;
        var challenge = new MindfulGoals.Challenge("week", today.minusDays(2), 7);
        assert MindfulGoals.challengeCompletedDays(challenge, List.of(threeDaysAgo), today, zone) == 3;
        assert MindfulGoals.challengeCompletedDays(challenge, List.of(spentTodayMsg), today, zone) == 0;
        assert MindfulGoals.milestoneLabel(1000_00L, 1000_00L, 1).contains("Goal reached");

        // 8. DerivedInsights: month comparison, top merchants, net worth, income, caps, habit time (>= 30d)
        var d1 = new ParsedSmsIndex.Row("f1", midday - 86_400_000L * 5, 1, true, 1, 1, 1, 500_00L, "UPI", "HDFC", null, false, "Food", "swiggy", null, false);
        var d2 = new ParsedSmsIndex.Row("f2", midday - 86_400_000L * 35, 1, true, 1, 1, 1, 250_00L, "UPI", "HDFC", null, false, "Food", "swiggy", null, false);
        var incRow = new ParsedSmsIndex.Row("f3", midday - 86_400_000L * 10, 1, true, 1, 1, 2, 50000_00L, "BANK", "HDFC", null, false, null, "salary", null, false);
        var cmp = DerivedInsights.compareMonths(List.of(d1, d2), YearMonth.from(today), zone);
        assert cmp.currentPaise() == 500_00L && cmp.previousPaise() == 250_00L && cmp.deltaPercent() == 100;
        var tops = DerivedInsights.topMerchants(List.of(d1, d2), YearMonth.from(today), zone, 5);
        assert tops.size() == 1 && "swiggy".equals(tops.get(0).merchant());
        assert DerivedInsights.detectIncome(List.of(incRow), zone).medianMonthlyPaise() == 50000_00L;
        var caps = DerivedInsights.merchantCaps(List.of(d1), journal.with("merchantcap:swiggy", "400"), YearMonth.from(today), zone);
        assert caps.size() == 1 && caps.get(0).over();
        assert DerivedInsights.habitTimeInsight(List.of(d1, d2), today, zone).isEmpty();
        var manyRows = new ArrayList<ParsedSmsIndex.Row>();
        for (int i = 0; i < 12; i++) {
            manyRows.add(new ParsedSmsIndex.Row("h" + i, midday - i * 3L * 86_400_000L, 1, true, 1, 1, 1, 100_00L, "UPI", "HDFC", null, false, "Food", "cafe", null, false));
        }
        assert !DerivedInsights.habitTimeInsight(manyRows, today, zone).isEmpty();

        // 9. Category move & reassignment
        var catLedger = journal.addCategory("Coffee Shops")
            .with("category:" + debit.fingerprint(), "Coffee Shops")
            .with("merchant:cafe", "Coffee Shops");
        var reassigned = catLedger.reassignCategory("Coffee Shops", "Food", List.of(debit), FinanceAdjustments.EMPTY, true);
        assert !reassigned.categories().contains("Coffee Shops");
        assert "Food".equals(reassigned.category(debit));
        assert "Food".equals(reassigned.get("merchant:cafe"));
        var hiddenBuiltIn = reassigned.reassignCategory("Subscriptions", "Other", List.of(), FinanceAdjustments.EMPTY, true);
        assert !hiddenBuiltIn.categories().contains("Subscriptions");
        assert hiddenBuiltIn.restoreHiddenCategories().categories().contains("Subscriptions");

        // 10. Uncategorized debits only (excludes credits, balances, transfers, duplicates)
        var uncatDebit1 = new Ledger.Message("BANK", "Rs. 485.50 debited from a/c XX10 via UPI to LOCALSHOP.", midday, 1, false);
        var uncatDup = new Ledger.Message("BANK", "Rs. 485.50 debited from a/c XX10 via UPI to LOCALSHOP.", midday + 10_000L, 1, false);
        var creditMsg = new Ledger.Message("BANK", "Your account has been credited with INR 3200.", midday, 1, false);
        var cardPayMsg = new Ledger.Message("BANK", "Payment of INR 2400 received towards HDFC Credit Card XX10.", midday, 1, false);
        var balMsg = new Ledger.Message("BANK", "Available balance in a/c XX10 is INR 50000.", midday, 1, false);
        var uncatBatch = new ReviewBatch(List.of(uncatDebit1, uncatDup, creditMsg, cardPayMsg, balMsg), journal, FinanceAdjustments.EMPTY);
        assert uncatBatch.pending.size() == 1 : "Expected 1 uncategorized debit, got " + uncatBatch.pending.size();
        assert ReviewBatch.uncategorizedTotal(uncatBatch.pending, journal, FinanceAdjustments.EMPTY).compareTo(new BigDecimal("485.50")) == 0;

        // 11. HDFC CC bill payment SMS, bank-account deduction, CardBillingSummary, and ReviewBatch.groups
        var hdfcStatement = new Ledger.Message("HDFCBK", "HDFC Bank Credit Card XX9084 statement generated. Total Amount Due: Rs. 60000.00. Min Due: Rs. 3000.00. Due Date: 10-12-2026.", midday - 86_400_000L, 1, false);
        var hdfcCcPay = new Ledger.Message("HDFCBK", "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 55161.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 9084 ON 30-11-2026.YOUR AVAILABLE LIMIT IS RS. 711999.77", midday, 1, false);
        var bankOpen = new Ledger.Message("HDFCBK", "Rs. 100.00 debited from a/c XX1234 via UPI to TEA. Avl bal Rs. 100000.00.", midday - 86_400_000L, 1, false);
        var bankCcPay = new Ledger.Message("HDFCBK", "Rs. 55161.00 paid towards HDFC Credit Card XX9084 from a/c XX1234.", midday, 1, false);
        var parsedCcPay = FinanceSms.parse(hdfcCcPay.type, hdfcCcPay.body);
        assert parsedCcPay.kind == FinanceSms.Kind.TRANSFER : "Expected CC payment to parse as TRANSFER, got " + parsedCcPay.kind;
        var cards = CardAccounts.index(List.of(hdfcStatement, hdfcCcPay), ZoneId.systemDefault(), FinanceAdjustments.EMPTY);
        assert cards.size() == 1 && "9084".equals(cards.get(0).id().lastFour()) : "Expected card 9084";
        var middayDate = Instant.ofEpochMilli(midday).atZone(ZoneId.systemDefault()).toLocalDate();
        var summary = CardBillingSummary.from(cards.get(0), middayDate, ZoneId.systemDefault(), true, 15, 5, "");
        assert summary.paid().compareTo(new BigDecimal("55161.00")) == 0 : "Expected paid 55161.00, got " + summary.paid();
        assert summary.remaining().compareTo(new BigDecimal("4839.00")) == 0 : "Expected remaining 4839.00, got " + summary.remaining();
        var banks = BankBalances.history(List.of(bankOpen, bankCcPay), ZoneId.systemDefault());
        assert banks.size() == 1 : "Expected 1 bank account";
        assert banks.get(0).estimate().amount().compareTo(new BigDecimal("44839.00")) == 0 : "Expected bank balance 44839.00, got " + banks.get(0).estimate().amount();

        // Linked payment bank account fallback for card confirmation SMSes without a bank-debit SMS
        var bpHdfcCcPay = new Ledger.Message("BP-HDFCBK-S", hdfcCcPay.body, midday, 1, false);
        var unlinkedBanks = BankBalances.history(List.of(bankOpen, bpHdfcCcPay), ZoneId.systemDefault(), DailyLedger.EMPTY);
        assert unlinkedBanks.get(0).estimate().amount().compareTo(new BigDecimal("100000.00")) == 0
            : "Unlinked card confirmation SMS must not deduct from bank balance";
        DailyLedger linkedDaily = DailyLedger.EMPTY.with("cardpayacct:HDFC Bank|9084", "HDFC Bank|1234");
        var linkedBanks = BankBalances.history(List.of(bankOpen, bpHdfcCcPay), ZoneId.systemDefault(), linkedDaily);
        assert linkedBanks.get(0).estimate().amount().compareTo(new BigDecimal("44839.00")) == 0
            : "Linked card payment confirmation must deduct 55161.00 when no bank-debit SMS exists, got " + linkedBanks.get(0).estimate().amount();
        assert "HDFC Bank · •••• 1234".equals(BankBalances.accountLabel(bpHdfcCcPay, linkedDaily))
            : "accountLabel with DailyLedger must resolve linked bank account";
        var dedupedBanks = BankBalances.history(List.of(bankOpen, bankCcPay, bpHdfcCcPay), ZoneId.systemDefault(), linkedDaily);
        assert dedupedBanks.get(0).estimate().amount().compareTo(new BigDecimal("44839.00")) == 0
            : "Must not double-deduct when both bank-debit SMS and card confirmation SMS exist, got " + dedupedBanks.get(0).estimate().amount();

        var maskedCards = CardAccounts.index(List.of(
            new Ledger.Message("HDFCBK", "Rs. 500 spent on HDFC Card A/c XX4321 at CAFE. Avl.Bal:Rs.1,45,000.00", midday, 1, false),
            new Ledger.Message("KOTAKB", "Rs. 600 spent on Card 43xx xxxx 9084 at MART. Avl Bal Rs. 82,000.00", midday, 1, false)
        ), ZoneId.systemDefault(), FinanceAdjustments.EMPTY);
        assert maskedCards.size() == 2 : "Expected 2 masked/card-ac cards, got " + maskedCards.size();
        assert "4321".equals(maskedCards.get(0).id().lastFour()) && "9084".equals(maskedCards.get(1).id().lastFour())
            : "Masked card suffixes must resolve accurately";
        assert maskedCards.get(0).available() != null && maskedCards.get(0).available().amount().compareTo(new BigDecimal("145000.00")) == 0
            : "Avl.Bal without space after dot must still parse card available credit";

        var groupBatch = new ReviewBatch(
            List.of(
                new Ledger.Message("BANK", "Rs. 250.00 debited from a/c XX1234 via UPI to LOCALALPHA.", midday - 1000L, 1, false),
                new Ledger.Message("BANK", "Rs. 300.00 debited from a/c XX1234 via UPI to LOCALALPHA.", midday, 1, false),
                new Ledger.Message("BANK", "Rs. 180.00 debited from a/c XX1234 via UPI to LOCALBETA.", midday, 1, false)
            ),
            DailyLedger.EMPTY, FinanceAdjustments.EMPTY
        );
        var groups = groupBatch.groups(DailyLedger.EMPTY, FinanceAdjustments.EMPTY);
        assert groups.size() == 2 : "Expected 2 groups, got " + groups.size();
        assert groups.get(0).items().size() == 2 : "Expected biggest group first with 2 items";

        System.out.println("Awareness checks passed");
    }
}
