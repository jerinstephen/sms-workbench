package app.smsworkbench;

import java.time.*;
import java.math.BigDecimal;
import java.util.*;

final class SpendingReview {
    record Match(String type, Ledger.Message first, Ledger.Message second, String evidence) {
        String key() {
            return "review:" + type + ":" + first.fingerprint() + ":" + second.fingerprint();
        }
    }

    static List<Match> scan(List<Ledger.Message> messages, YearMonth month, ZoneId zone) {
        var scan = Trip.create("Review", month.atDay(1), month.atEndOfMonth(), zone).scan(messages);
        var byId = new HashMap<String,Ledger.Message>();
        var credits = new HashMap<String,List<Ledger.Message>>();
        var refunds = new HashMap<String,List<Ledger.Message>>();
        for (var m : messages) {
            var tx = m.transaction();
            if (tx == null) continue;
            byId.put(m.fingerprint(), m);
            if (tx.kind == FinanceSms.Kind.CREDIT)
                credits.computeIfAbsent(tx.amount.stripTrailingZeros().toPlainString(), k -> new ArrayList<>()).add(m);
            if (tx.kind == FinanceSms.Kind.REFUND && BankBalances.signedAmount(tx,m.body) != null) {
                String vendor = CategoryReview.merchant(m.body);
                if (!vendor.isEmpty()) refunds.computeIfAbsent(DailyLedger.key(vendor), k -> new ArrayList<>()).add(m);
            }
        }
        var found = new ArrayList<Match>();
        var debits = new HashMap<BigDecimal,List<Ledger.Message>>();
        for (var m : messages) {
            var t = m.transaction();
            if (t != null && (t.kind == FinanceSms.Kind.EXPENSE || t.kind == FinanceSms.Kind.TRANSFER)
                    && m.body.toLowerCase(Locale.ROOT).contains("debit"))
                debits.computeIfAbsent(t.amount.stripTrailingZeros(), k -> new ArrayList<>()).add(m);
        }
        for (var card : messages) {
            var t = card.transaction();
            if (t == null || !FinanceSms.cardPayment(card.body) || card.body.toLowerCase(Locale.ROOT).contains("debit")
                    || !YearMonth.from(Instant.ofEpochMilli(card.date).atZone(zone)).equals(month)) continue;
            for (var debit : debits.getOrDefault(t.amount.stripTrailingZeros(), Collections.emptyList()))
                if (Math.abs(debit.date-card.date) <= 3L*86400000)
                    found.add(new Match("Card repayment", debit, card, "Same amount within three days. Check both messages before linking."));
        }
        for (var e : scan.entries()) {
            var purchase = byId.get(e.id());
            if (purchase == null) continue;
            for (var peer : scan.duplicatePeers().getOrDefault(e.id(),Collections.emptySet())) {
                if (peer.compareTo(e.id()) > 0) found.add(new Match("Duplicate",purchase,byId.get(peer),"Matching reference or similar time, amount and merchant"));
            }
            for (var r : refunds.getOrDefault(DailyLedger.key(e.display()),Collections.emptyList())) {
                if (r.date >= purchase.date && r.transaction().amount.compareTo(purchase.transaction().amount) <= 0)
                    found.add(new Match("Refund",purchase,r,"Later posted refund for the same merchant within the purchase amount"));
            }
            String source = BankBalances.accountLabel(purchase);
            if (!source.isEmpty()) for (var credit : credits.getOrDefault(purchase.transaction().amount.stripTrailingZeros().toPlainString(),Collections.emptyList())) {
                String destination = BankBalances.accountLabel(credit);
                if (!destination.isEmpty() && !source.equals(destination) && Math.abs(credit.date-purchase.date) <= 300000)
                    found.add(new Match("Own transfer",purchase,credit,source + " → " + destination + " · same amount within five minutes"));
            }
            if (Ledger.category(purchase).equals("Other") || Ledger.category(purchase).equals("Payments"))
                found.add(new Match("Category",purchase,purchase,"Current category: " + Ledger.category(purchase)));
        }
        return found;
    }
}
