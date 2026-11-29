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
        assert NotificationPolicy.allows(1,2,false) && !NotificationPolicy.allows(2,3,false);
        assert !NotificationPolicy.allows(2,1,true);
        var batch=new ReviewBatch(List.of(),journal,FinanceAdjustments.EMPTY);
        assert !batch.record("cafe","Food");
        assert !batch.record("other","Food");
        assert !batch.record("cafe","Household");
        assert batch.record("cafe","Food");
        assert !batch.record("cafe","Food");
        assert !batch.record("","Food");
        System.out.println("Awareness checks passed");
    }
}
