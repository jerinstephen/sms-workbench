package app.smsworkbench;
import app.smsworkbench.core.format.MoneyMasking;
import java.math.*;
import java.time.*;
import java.util.*;
public final class CardProgrammeCheck {
    public static void main(String[] args) {
        var zone = ZoneId.of("Asia/Kolkata");
        var today = LocalDate.of(2026,12,5);
        for (String issuer : List.of("HDFC", "SBI", "ICICI", "AXIS", "KOTAK")) {
            var statement = message("Total amount due INR 42380.00 Minimum amount due INR 2120.00", LocalDate.of(2026,11,28), zone);
            var purchase = message("INR 15920 spent on credit card", LocalDate.of(2026,12,1), zone);
            var payment = message("Payment received INR 2120", LocalDate.of(2026,12,4), zone);
            var refund = message("Refund INR 1000", today, zone);
            var id = new CardAccounts.Id(issuer,"9084");
            var card = new CardAccounts.Account(id,true,null,null,new CardAccounts.Balance(new BigDecimal("42380"),statement),
                Map.of(YearMonth.from(today),new BigDecimal("15920")), Map.of(LocalDate.of(2026,12,1),new BigDecimal("15920")),
                List.of(),List.of(),List.of(new CardAccounts.Charge(purchase,new BigDecimal("-15920"))), statement);
            var before = CardBillingSummary.from(card,today,zone,true,28,18,"150000");
            var out = CardAccounts.totalOutstanding(card,new BigDecimal("150000"),28,zone,today);
            assert out.amount().compareTo(new BigDecimal("58300"))==0;
            assert out.available().compareTo(new BigDecimal("91700"))==0;
            var events = new ArrayList<>(card.events());
            events.add(new CardAccounts.Charge(payment,new BigDecimal("2120")));
            events.add(new CardAccounts.Charge(refund,new BigDecimal("1000")));
            var paid = new CardAccounts.Account(id,true,null,null,card.statement(),card.spending(),card.daily(),List.of(),
                List.of(new CardAccounts.Charge(payment,new BigDecimal("2120"))),events,statement);
            var after = CardBillingSummary.from(paid,today,zone,true,28,18,"150000");
            assert after.spending().compareTo(before.spending())==0;
            assert after.remaining().compareTo(new BigDecimal("40260"))==0;
            assert CardAccounts.totalOutstanding(paid,new BigDecimal("150000"),28,zone,today).amount().compareTo(new BigDecimal("55180"))==0;
            assert CardAccounts.totalOutstanding(paid,null,28,zone,today)==null;
            var view = CardDetailModel.prepare(paid,true,28,18,"150000",30,new BigDecimal("42"),zone,today);
            assert view.partPaid() && view.aboveMarker();
            assert !view.minimumDue().equals("Unavailable");
        }
        assert CardChargeInsights.explicitPostedFee("Annual fee INR 500 debited on your credit card");
        assert CardChargeInsights.explicitPostedFee("INR 180 GST charged on your credit card");
        assert !CardChargeInsights.explicitPostedFee("INR 500 spent at CAFE including GST");
        assert !CardChargeInsights.explicitPostedFee("INR 500 EMI 1 of 12 interest charged");
        realBankFormatsAndInvariants(zone,today);
        reminderPrivacyAndBackup(zone,today);
        System.out.println("CardProgrammeCheck: ALL PASSED");
    }
    static List<Ledger.Message> bankFixture(String sender,String issuer,ZoneId zone) {
        try {
            var rows=new ArrayList<Ledger.Message>();
            for(String line:java.nio.file.Files.readAllLines(java.nio.file.Path.of("checks/fixtures/card_programme.tsv"),java.nio.charset.StandardCharsets.UTF_8)) {
                String[] parts=line.split("\\t",4);if(!parts[0].equals(sender))continue;
                rows.add(new Ledger.Message(parts[0],parts[3],LocalDateTime.parse(parts[2]).atZone(zone).toInstant().toEpochMilli(),1,false));
            }
            return rows;
        }catch(java.io.IOException error){throw new AssertionError(error);}
    }
    private static void realBankFormatsAndInvariants(ZoneId zone,LocalDate today) {
        String[] senders={"HDFCBK","SBIINB","ICICIB","AXISBK","KOTAKB"};String[] banks={"HDFC Bank","SBI","ICICI Bank","Axis Bank","Kotak Bank"};
        for(int i=0;i<senders.length;i++) {
            var rows=bankFixture(senders[i],banks[i],zone);
            var indexed=CardAccounts.index(rows,zone,FinanceAdjustments.EMPTY,DailyLedger.EMPTY);
            assert indexed.size()==1 : senders[i]+" card identity";
            var account=indexed.get(0);
            var legacy=CardBillingSummary.from(account,today,zone,true,28,18,"150000");
            assert legacy.spending().compareTo(new BigDecimal("15920"))==0 : senders[i]+" legacy spending";
            assert legacy.remaining().compareTo(new BigDecimal("40260"))==0 : senders[i]+" legacy remaining";
            var out=CardAccounts.totalOutstanding(account,new BigDecimal("150000"),28,zone,today);
            assert out.amount().compareTo(new BigDecimal("55180"))==0 : senders[i]+" liability";
            assert out.amount().compareTo(legacy.remaining().add(legacy.spending()).subtract(new BigDecimal("1000")))==0;
            var linked=new FinanceAdjustments(Set.of(),Map.of(rows.get(1).fingerprint(),100000L),Set.of(),Map.of());
            var netCard=CardAccounts.index(rows,zone,linked,DailyLedger.EMPTY).get(0);
            var netBill=CardBillingSummary.from(netCard,today,zone,true,28,18,"150000");
            assert netBill.spending().compareTo(new BigDecimal("14920"))==0;
            assert CardAccounts.totalOutstanding(netCard,new BigDecimal("150000"),28,zone,today).amount().compareTo(netBill.remaining().add(netBill.spending()))==0 : "Linked refund is counted once";
            var metadata=CardDetailModel.statement(account,zone);
            assert metadata.minimum().compareTo(new BigDecimal("2120"))==0;
            assert metadata.dueDate().equals(LocalDate.of(2026,12,18));
            var view=CardDetailModel.prepare(account,true,28,18,"150000","30000",30,new BigDecimal("42"),zone,today);
            assert view.estimatedInterest().compareTo(new BigDecimal("1409.10"))==0;
            var impact=CardPurchaseImpact.from(view,new BigDecimal("8499"));
            assert impact.cycleAfter().compareTo(new BigDecimal("24419"))==0;
            assert impact.creditAfter().compareTo(out.available().subtract(new BigDecimal("8499")))==0;
            var oldWidget=PaydayPlan.cardToday(DailyLedger.EMPTY,account,legacy,new BigDecimal("500"),new BigDecimal("30000"),today,20,"");
            var newWidget=oldWidget.withFigures(out,legacy.paid(),account.statement().amount(),legacy.paymentDue());
            assert newWidget.left().equals(oldWidget.left())&&newWidget.dayBudget().equals(oldWidget.dayBudget())&&newWidget.estimatedBill().equals(oldWidget.estimatedBill());
            var model=CardWidgetPresentation.from(newWidget);
            assert model.leftToday().equals(oldWidget.left())&&model.bill().equals(legacy.remaining());
        }
        assert CardWidgetPresentation.from(new CardWidgetSummary(BigDecimal.ZERO,BigDecimal.ZERO,null,null,null,0,0,0,false,false,null),today)==null;
        var partialSummary=new CardWidgetSummary(new BigDecimal("1200"),BigDecimal.ZERO,new BigDecimal("5000"),null,today.plusDays(5),2,1,1,false,false,new BigDecimal("6200"));
        assert CardWidgetPresentation.from(partialSummary,today).configured() : "Partial card configuration with spend/bill data must stay active";
    }
    private static void reminderPrivacyAndBackup(ZoneId zone,LocalDate today) {
        var journal=CardJournalData.reminders(DailyLedger.EMPTY,"card1","HDFC",today.plusDays(13),new BigDecimal("42380"),Set.of(0,1,3,7));
        var reminders=DueReminder.all(List.of(),journal);
        assert reminders.size()==4;
        assert reminders.stream().allMatch(r->r.paise()==0) : "Payment reminders must never introduce a second reserve";
        var closed=CardJournalData.closeCardReminders(journal,"card1");
        assert DueReminder.all(List.of(),closed).stream().allMatch(r->r.closed(closed));
        long at=today.atTime(23,30).atZone(zone).toInstant().toEpochMilli();
        assert Instant.ofEpochMilli(NotificationPolicy.nextAllowed(at,zone,true,23*60,7*60)).atZone(zone).equals(today.plusDays(1).atTime(7,0).atZone(zone));
        assert NotificationPolicy.nextAllowed(at,zone,true,0,0)==Long.MAX_VALUE;
        assert !MoneyMasking.hide("Bill \u20b942,380.00; INR 2,120; USD 10.00").contains("42,380");
        try {
            var item=new PauseItemBackup.Item("fixture","Fictional Laptop",849900,1,2,"WAITING");
            var encoded=PauseItemBackup.encode(item);assert PauseItemBackup.decode(encoded).equals(item);
            var data=new WorkbenchData(new Archive.State(List.of(),Set.of()),List.of(),journal.with("aux:pause-version","1").with("aux:pause:fixture",encoded));
            var roundtrip=WorkbenchData.decode(data.encode());assert roundtrip.daily().get("aux:pause:fixture").equals(encoded);
            try {new WorkbenchData(data.inbox(),List.of(),data.daily().with("aux:pause:fixture","broken")).encode();throw new AssertionError("Malformed pause backup accepted");}catch(java.io.IOException expected){}
            var cache=new PreparedCache<String,String>();long epoch=PreparedCache.clearEpoch();PreparedCache.clearAll();assert !cache.putIfCurrentEpoch("card","private",epoch);assert cache.size()==0;
        } catch(Exception error) { throw new AssertionError(error); }
    }
    private static Ledger.Message message(String body,LocalDate day,ZoneId zone) {
        return new Ledger.Message("HDFCBK",body,day.atTime(12,0).atZone(zone).toInstant().toEpochMilli(),1,false);
    }
}
