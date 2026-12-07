package app.smsworkbench;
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
        System.out.println("CardProgrammeCheck: ALL PASSED");
    }
    private static Ledger.Message message(String body,LocalDate day,ZoneId zone) {
        return new Ledger.Message("HDFCBK",body,day.atTime(12,0).atZone(zone).toInstant().toEpochMilli(),1,false);
    }
}
