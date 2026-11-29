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

        System.out.println("Awareness checks passed");
    }
}
