package app.smsworkbench;

import java.io.*;
import java.time.*;
import java.util.*;

public final class MockupFlowCheck {
    public static void main(String[] args) throws Exception {
        var people=List.of("You","Asha","Rahul");
        var lines=List.of(new TripExtras.Line("Fish thali",84000,List.of("You","Asha"),false),
            new TripExtras.Line("Prawn curry",76000,List.of("You"),false),
            new TripExtras.Line("Paneer tikka",42000,List.of("You","Asha"),false),
            new TripExtras.Line("Beer",90000,List.of("You"),false),
            new TripExtras.Line("Tax and service",68000,List.of(),true));
        var shares=ReceiptSplits.shares(lines,people,360000);
        assert shares.equals(Map.of("You",282329L,"Asha",77671L)) : shares;
        assert shares.values().stream().mapToLong(Long::longValue).sum()==360000;
        assert !shares.containsKey("Rahul");
        var rounded=ReceiptSplits.shares(List.of(new TripExtras.Line("Dinner",101,people,false),
            new TripExtras.Line("Service",1,List.of(),true)),people,102);
        assert rounded.values().stream().mapToLong(Long::longValue).sum()==102;
        rejects(() -> ReceiptSplits.shares(lines,people,359999));
        rejects(() -> ReceiptSplits.shares(List.of(new TripExtras.Line("Unassigned",100)),people,100));
        rejects(() -> ReceiptSplits.shares(List.of(new TripExtras.Line("Tax",100,List.of(),true)),people,100));
        var date=LocalDate.of(2026,11,28);
        var expense=Trip.ManualExpense.create("Beach shack",360000,date.atStartOfDay(ZoneOffset.UTC).toInstant(),Trip.Method.CASH);
        var trip=Trip.create("Goa",date,date.plusDays(2),ZoneOffset.UTC).addTraveler("Asha").addTraveler("Rahul").saveManual(expense);
        trip=trip.withExtras(trip.extras().receipt(expense.id(),new TripExtras.Receipt(new byte[]{1,2},lines)));
        trip=trip.choose(expense.entry(),new Trip.Choice(false,null,"You",new ArrayList<>(shares.keySet()),shares));
        var restored=TripBook.decode(TripBook.encode(List.of(trip))).get(0);
        assert restored.extras().receipts().get(expense.id()).lines().equals(lines);
        assert restored.summarize(restored.scan(List.of()).entries()).balances().get("You").share().longValueExact()==282329;
        var manualOnly=restored.withExtras(restored.extras().matching(false));
        manualOnly=TripBook.decode(TripBook.encode(List.of(manualOnly))).get(0);
        assert !manualOnly.extras().findSms();
        var sms=new Ledger.Message("HDFC","INR 100 debited via UPI to Merchant.",date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),1,false);
        assert manualOnly.scan(List.of(sms)).entries().size()==1;
        assert manualOnly.extras().category(expense.id(),"Food").findSms()==false;
        assert TripBook.decode(legacyReceipt(trip,expense)).get(0).extras().receipts().get(expense.id()).lines()
            .equals(List.of(new TripExtras.Line("Legacy dinner",360000)));
        assert NotificationPolicy.quiet(23*60,23*60,7*60);
        assert NotificationPolicy.quiet(6*60+59,23*60,7*60);
        assert !NotificationPolicy.quiet(7*60,23*60,7*60);
        assert !NotificationPolicy.quiet(12*60,23*60,7*60);
        assert NotificationPolicy.quiet(12*60,9*60,17*60);
        assert !NotificationPolicy.quiet(18*60,9*60,17*60);
        assert NotificationPolicy.quiet(12*60,0,0);
        long now=40L*86_400_000;
        assert NotificationPolicy.retained(now-29L*86_400_000,now);
        assert !NotificationPolicy.retained(now-30L*86_400_000,now);
        assert !NotificationPolicy.retained(now+1,now);
        System.out.println("Mockup flow checks passed: receipt assignment, exact rounding, legacy migration, quiet hours and retention.");
    }
    private static void rejects(Runnable action) {
        try { action.run(); throw new AssertionError("Invalid receipt accepted"); }
        catch(IllegalArgumentException expected) {}
    }
    private static byte[] legacyReceipt(Trip trip,Trip.ManualExpense expense) throws IOException {
        var bytes=new ByteArrayOutputStream(); var out=new DataOutputStream(bytes);
        out.writeInt(6); out.writeInt(1); out.writeUTF(trip.id()); out.writeUTF(trip.name());
        out.writeLong(trip.from().toEpochDay()); out.writeLong(trip.through().toEpochDay()); out.writeUTF(trip.zone().getId());
        out.writeByte(trip.travelers().size()); for(String name:trip.travelers()) out.writeUTF(name);
        out.writeInt(0); out.writeInt(1); out.writeUTF(expense.id()); out.writeUTF(expense.vendor());
        out.writeLong(expense.amount()); out.writeLong(expense.time().toEpochMilli()); out.writeByte(expense.method().ordinal());
        TripReconciliation.EMPTY.write(out);
        out.writeByte(0); out.writeInt(0); out.writeInt(0); out.writeInt(1); out.writeUTF(expense.id());
        out.writeInt(0); out.writeInt(1); out.writeUTF("Legacy dinner"); out.writeLong(360000);
        out.writeInt(0); out.writeInt(0);
        return bytes.toByteArray();
    }
}
