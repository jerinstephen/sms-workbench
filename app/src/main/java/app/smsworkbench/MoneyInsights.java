package app.smsworkbench;

import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

final class MoneyInsights {
    record Figure(String title, BigDecimal amount, List<Ledger.Message> evidence) {}
    static List<Figure> weekly(List<Ledger.Message> messages, FinanceAdjustments adjusted, DailyLedger daily, LocalDate today, ZoneId zone) {
        var in=new ArrayList<Ledger.Message>(); var out=new ArrayList<Ledger.Message>(); var bills=new ArrayList<Ledger.Message>();
        BigDecimal incoming=BigDecimal.ZERO, outgoing=BigDecimal.ZERO, due=BigDecimal.ZERO;
        var changes=new HashMap<String, BigDecimal>(); var sources=new HashMap<String,List<Ledger.Message>>();
        for (var m:messages) {
            if (adjusted.duplicates().contains(m.fingerprint())) continue;
            var reminder=DueReminder.from(m,daily);
            if(reminder!=null && reminder.paise()>0 && !daily.on("paid",reminder.id()) && !reminder.at().toLocalDate().isBefore(today)
                    && reminder.at().toLocalDate().isBefore(today.plusDays(7))) {
                due=due.add(CategorySplit.rupees(reminder.paise())); bills.add(m);
            }
            var day=Trip.time(m,zone).instant().atZone(zone).toLocalDate();
            long age=ChronoUnit.DAYS.between(day,today);
            if(age<0 || age>=14) continue;
            var tx=m.transaction();
            if(tx==null) continue;
            if(age<7 && !BankBalances.accountLabel(m).isEmpty()) {
                var move=BankBalances.signedAmount(tx,m.body);
                if(move!=null && move.signum()>0) { incoming=incoming.add(move); in.add(m); }
                if(move!=null && move.signum()<0) { outgoing=outgoing.add(move); out.add(m); }
            }
            for(var e:daily.allocations(adjusted,m).entrySet()) {
                changes.merge(e.getKey(),age<7 ? e.getValue() : e.getValue().negate(),BigDecimal::add);
                sources.computeIfAbsent(e.getKey(),k->new ArrayList<>()).add(m);
            }
        }
        var result=new ArrayList<Figure>();
        result.add(new Figure("Bank credits · last 7 days",incoming,in));
        result.add(new Figure("Bank debits · last 7 days",outgoing,out));
        result.add(new Figure("Detected bills · next 7 days",due,bills));
        changes.entrySet().stream().sorted((a,b)->b.getValue().abs().compareTo(a.getValue().abs())).limit(3)
            .forEach(e->result.add(new Figure(daily.displayName(e.getKey())+" · change vs previous 7 days",e.getValue(),sources.get(e.getKey()))));
        return result;
    }

    static List<Figure> recurring(List<Ledger.Message> messages,FinanceAdjustments adjusted, ZoneId zone) {
        var vendors=new TreeMap<String,List<Ledger.Message>>();
        for(var m:messages) {
            if(adjusted.expense(m)==null) continue;
            String vendor=CategoryReview.merchant(m.body);
            if(!vendor.isEmpty() && ("Subscriptions".equals(Ledger.category(m)) || m.body.toLowerCase(Locale.ROOT).matches("(?s).*\\b(subscription|recurring|autopay)\\b.*")))
                vendors.computeIfAbsent(vendor.toUpperCase(Locale.ROOT),k->new ArrayList<>()).add(m);
        }
        var result=new ArrayList<Figure>();
        vendors.forEach((vendor,rows)->{
            rows.sort(Comparator.comparingLong(m->m.date));
            if(rows.size()<3) return;
            var last=rows.subList(rows.size()-3,rows.size());
            for(int i=1;i<3;i++) {
                var gap=ChronoUnit.DAYS.between(Trip.time(last.get(i-1),zone).instant().atZone(zone).toLocalDate(),Trip.time(last.get(i),zone).instant().atZone(zone).toLocalDate());
                if(gap<26 || gap>35) return;
            }
            var m=last.get(2);
            String change=m.transaction().amount.compareTo(last.get(1).transaction().amount)>0 ? " · price increased" : "";
            result.add(new Figure(vendor+change+" · projected "+Trip.time(m,zone).instant().atZone(zone).toLocalDate().plusMonths(1),m.transaction().amount,new ArrayList<>(last)));
        });
        return result;
    }
}
