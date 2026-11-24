package app.smsworkbench;

import java.io.*;
import java.time.Instant;
import java.util.*;

record TripReconciliation(Map<String, String> duplicates, Set<String> keptPairs,
                          Map<String, Refund> refunds, Map<String, Payment> payments) {
    static final TripReconciliation EMPTY = new TripReconciliation(Collections.emptyMap(), Collections.emptySet(),
        Collections.emptyMap(), Collections.emptyMap());

    record Refund(String purchase, long paise, Instant time) {}
    record Payment(String from, String to, long paise, Instant time, String note, String sms) {}

    TripReconciliation {
        duplicates = Collections.unmodifiableMap(new LinkedHashMap<>(duplicates));
        keptPairs = Collections.unmodifiableSet(new LinkedHashSet<>(keptPairs));
        refunds = Collections.unmodifiableMap(new LinkedHashMap<>(refunds));
        payments = Collections.unmodifiableMap(new LinkedHashMap<>(payments));
        for (var link : duplicates.entrySet()) {
            if (!smsId(link.getKey()) || !smsId(link.getValue()) || link.getKey().equals(link.getValue())
                    || duplicates.containsKey(link.getValue())) throw new IllegalArgumentException("Invalid duplicate link.");
        }
        for (var entry : refunds.entrySet()) {
            if (!smsId(entry.getKey()) || entry.getValue().paise() <= 0 || duplicates.containsKey(entry.getValue().purchase())) {
                throw new IllegalArgumentException("Invalid refund link.");
            }
        }
        payments.forEach((id, p) -> {
            if (p.paise() <= 0 || p.from().equals(p.to()) || p.note().length() > 240 || (p.sms() != null && !smsId(p.sms()))) {
                throw new IllegalArgumentException("Invalid repayment.");
            }
        });
    }

    private static boolean smsId(String id) { return id.matches("[0-9a-f]{64}"); }
    static String pair(String a, String b) { return a.compareTo(b) < 0 ? a + ":" + b : b + ":" + a; }

    TripReconciliation link(Trip.Entry primary, Trip.Entry other) {
        if (primary.isManual() || other.isManual() || primary.amount() != other.amount()
                || duplicates.containsValue(other.id()) || refundAmount(other.id()) > 0) {
            throw new IllegalArgumentException("Keep the alert with existing links as the main expense.");
        }
        var next = new LinkedHashMap<>(duplicates);
        next.put(other.id(), primary.id());
        return new TripReconciliation(next, keptPairs, refunds, payments);
    }

    TripReconciliation keep(String first, String second) {
        var next = new LinkedHashSet<>(keptPairs);
        next.add(pair(first, second));
        return new TripReconciliation(duplicates, next, refunds, payments);
    }

    TripReconciliation unlink(String id) {
        var next = new LinkedHashMap<>(duplicates);
        next.remove(id);
        return new TripReconciliation(next, keptPairs, refunds, payments);
    }

    long refundAmount(String purchase) {
        long total = 0;
        for (var refund : refunds.values()) {
            if (purchase.equals(refund.purchase())) total = Math.addExact(total, refund.paise());
        }
        return total;
    }

    TripReconciliation refund(Trip.Entry purchase, Ledger.Message sms) {
        var transaction = sms.transaction();
        if (transaction == null || transaction.kind != FinanceSms.Kind.REFUND) throw new IllegalArgumentException("Choose a refund alert.");
        String id = CategoryReview.fingerprint(sms);
        long paise = CategorySplit.paise(transaction.amount);
        var time = Instant.ofEpochMilli(sms.date);
        if (time.isBefore(purchase.time()) || refunds.containsKey(id) || paise <= 0
                || paise > purchase.amount() - refundAmount(purchase.id())) {
            throw new IllegalArgumentException("Choose an unused refund that fits the remaining purchase.");
        }
        var next = new LinkedHashMap<>(refunds);
        next.put(id, new Refund(purchase.id(), paise, time));
        return new TripReconciliation(duplicates, keptPairs, next, payments);
    }

    TripReconciliation unrefund(String id) {
        var next = new LinkedHashMap<>(refunds);
        next.remove(id);
        return new TripReconciliation(duplicates, keptPairs, next, payments);
    }

    TripReconciliation payment(Payment payment) {
        if (payment.sms() != null && payments.values().stream().anyMatch(p -> payment.sms().equals(p.sms()))) {
            throw new IllegalArgumentException("This SMS is already linked.");
        }
        var next = new LinkedHashMap<>(payments);
        next.put(UUID.randomUUID().toString(), payment);
        return new TripReconciliation(duplicates, keptPairs, refunds, next);
    }

    TripReconciliation undo(String id) {
        var next = new LinkedHashMap<>(payments);
        next.remove(id);
        return new TripReconciliation(duplicates, keptPairs, refunds, next);
    }

    void write(DataOutputStream out) throws IOException {
        out.writeInt(duplicates.size());
        for (var e : duplicates.entrySet()) { out.writeUTF(e.getKey()); out.writeUTF(e.getValue()); }
        out.writeInt(keptPairs.size());
        for (String pair : keptPairs) out.writeUTF(pair);
        out.writeInt(refunds.size());
        for (var e : refunds.entrySet()) {
            out.writeUTF(e.getKey());
            out.writeUTF(e.getValue().purchase());
            out.writeLong(e.getValue().paise());
            out.writeLong(e.getValue().time().toEpochMilli());
        }
        out.writeInt(payments.size());
        for (var e : payments.entrySet()) {
            var p = e.getValue();
            out.writeUTF(e.getKey());
            out.writeUTF(p.from());
            out.writeUTF(p.to());
            out.writeLong(p.paise());
            out.writeLong(p.time().toEpochMilli());
            out.writeUTF(p.note());
            out.writeUTF(p.sms() == null ? "" : p.sms());
        }
    }

    static TripReconciliation read(DataInputStream in) throws IOException {
        var duplicates = new LinkedHashMap<String, String>();
        for (int n = count(in); n > 0; n--) unique(duplicates, in.readUTF(), in.readUTF());
        var kept = new LinkedHashSet<String>();
        for (int n = count(in); n > 0; n--) kept.add(in.readUTF());
        var refunds = new LinkedHashMap<String, Refund>();
        for (int n = count(in); n > 0; n--) {
            unique(refunds, in.readUTF(), new Refund(in.readUTF(), in.readLong(), Instant.ofEpochMilli(in.readLong())));
        }
        var payments = new LinkedHashMap<String, Payment>();
        for (int n = count(in); n > 0; n--) {
            String id = in.readUTF();
            String from = in.readUTF(), to = in.readUTF();
            long paise = in.readLong();
            var time = Instant.ofEpochMilli(in.readLong());
            String note = in.readUTF(), sms = in.readUTF();
            unique(payments, id, new Payment(from, to, paise, time, note, sms.isEmpty() ? null : sms));
        }
        return new TripReconciliation(duplicates, kept, refunds, payments);
    }

    private static int count(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > Archive.MAX_MESSAGES) throw new IOException("Invalid reconciliation records.");
        return count;
    }

    private static <T> void unique(Map<String, T> map, String id, T value) throws IOException {
        if (map.put(id, value) != null) throw new IOException("Duplicate reconciliation ID.");
    }
}
