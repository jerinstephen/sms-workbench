package app.smsworkbench;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

record WorkbenchData(Archive.State inbox, List<Trip> trips, DailyLedger daily) {
    private static final int FORMAT = 0x53574231;
    private static final int FINANCE_FORMAT = 0x53574232;
    private static final int LIMIT = Vault.LIMIT - 48;

    WorkbenchData(Archive.State inbox, List<Trip> trips) { this(inbox, trips, DailyLedger.EMPTY); }

    byte[] encode() throws IOException {
        validate();
        byte[] messages = Archive.encode(inbox);
        byte[] travel = TripBook.encode(trips);
        byte[] journal = daily.encode();
        if (16L + messages.length + travel.length + journal.length > LIMIT) throw new IOException("Workbench archive exceeds the backup size limit.");
        return ByteBuffer.allocate(16 + messages.length + travel.length + journal.length)
            .putInt(FINANCE_FORMAT).putInt(messages.length).put(messages).putInt(travel.length).put(travel)
            .putInt(journal.length).put(journal).array();
    }

    static boolean combined(byte[] bytes) {
        if (bytes.length < 4) return false;
        int format = ByteBuffer.wrap(bytes).getInt();
        return format == FORMAT || format == FINANCE_FORMAT;
    }

    static WorkbenchData decode(byte[] bytes) throws IOException {
        if (!combined(bytes)) return new WorkbenchData(Archive.decodeState(bytes), Collections.emptyList());
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int format = input.readInt();
            var inbox = Archive.decodeState(section(input));
            var trips = TripBook.decode(section(input));
            var daily = format == FINANCE_FORMAT ? DailyLedger.decode(section(input)) : DailyLedger.EMPTY;
            if (input.read() != -1) throw new IOException("Unexpected backup data.");
            var data = new WorkbenchData(inbox, trips, daily);
            data.validate();
            return data;
        }
    }

    private static byte[] section(DataInputStream input) throws IOException {
        int size = input.readInt();
        if (size < 0 || size > input.available()) throw new IOException("Invalid backup section.");
        byte[] part = new byte[size];
        input.readFully(part);
        return part;
    }

    WorkbenchData merge(WorkbenchData incoming) throws IOException {
        var byId = new LinkedHashMap<String, Trip>();
        trips.forEach(trip -> byId.put(trip.id(), trip));
        incoming.trips.forEach(trip -> byId.putIfAbsent(trip.id(), trip));
        var merged = new WorkbenchData(Archive.merge(inbox, incoming.inbox), new ArrayList<>(byId.values()), daily.merge(incoming.daily));
        merged.validate();
        return merged;
    }

    void validate() throws IOException {
        if (trips.size() > Trip.MAX_TRIPS) throw new IOException("Too many trips in backup.");
        try {
            adjustments();
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new IOException(invalid.getMessage(), invalid);
        }
    }

    WorkbenchData moveExpenses(java.util.Set<String> selected, String source, String target) {
        var changed = new java.util.ArrayList<>(inbox().messages());
        var finance = daily();
        var adjusted = adjustments();
        boolean moved = false;
        for (int index = 0; index < changed.size(); index++) {
            var row = changed.get(index);
            if (row.hasSplit() || !selected.contains(row.fingerprint())) continue;
            var parts = finance.allocations(adjusted, row);
            if (parts.isEmpty() || (source != null && !parts.containsKey(source))) continue;
            changed.set(index, row.withCategory(target));
            if (!finance.category(row).isEmpty()) finance = finance.with("category:" + row.fingerprint(), "");
            moved = true;
        }
        return moved ? new WorkbenchData(new Archive.State(changed, inbox().deleted()), trips(), finance) : this;
    }

    FinanceAdjustments adjustments() {
        var credits = PeopleSplit.linkedCredits(inbox.messages());
        var tripCredits = new HashSet<String>();
        var refunds = new LinkedHashMap<String, Long>();
        var claimedRefunds = new HashSet<String>();
        var duplicateLinks = new HashMap<String, String>();
        var paymentMethods = new LinkedHashMap<String, Trip.Method>();
        for (Trip trip : trips) {
            var reconciliation = trip.reconciliation();
            trip.choices().forEach((id, choice) -> {
                if (choice.method() != null && !trip.manual().containsKey(id)) paymentMethods.putIfAbsent(id, choice.method());
            });
            reconciliation.duplicates().forEach((id, primary) -> {
                String existing = duplicateLinks.putIfAbsent(id, primary);
                if (existing != null && !existing.equals(primary)) throw new IllegalArgumentException("Conflicting duplicate links.");
            });
            for (var entry : reconciliation.refunds().entrySet()) {
                if (!claimedRefunds.add(entry.getKey())) throw new IllegalArgumentException("A refund is already linked in another trip.");
                var refund = entry.getValue();
                if (!trip.manual().containsKey(refund.purchase())) refunds.merge(refund.purchase(), refund.paise(), Math::addExact);
            }
            for (var payment : reconciliation.payments().values()) {
                if (payment.sms() == null) continue;
                if (!credits.add(payment.sms())) throw new IllegalArgumentException("A repayment SMS is already linked to another expense or trip.");
                tripCredits.add(payment.sms());
            }
        }
        var skippedTransfers = new HashSet<String>();
        var reviewed = daily.confirmedReviews();
        if (!reviewed.isEmpty()) {
            var rows = new HashMap<String,Ledger.Message>();
            for (var m : inbox.messages()) rows.put(m.fingerprint(),m);
            for (String key : reviewed) {
                String[] ids = key.split(":");
                if (ids.length != 4 || !rows.containsKey(ids[2]) || !rows.containsKey(ids[3])) continue;
                var first = rows.get(ids[2]).transaction();
                var second = rows.get(ids[3]).transaction();
                if (first == null || second == null) continue;
                if (ids[1].equals("Card repayment") && first.amount.compareTo(second.amount)==0 && FinanceSms.cardPayment(rows.get(ids[3]).body)) {
                    if (first.kind == FinanceSms.Kind.EXPENSE) skippedTransfers.add(ids[2]);
                    continue;
                }
                if (first.kind != FinanceSms.Kind.EXPENSE) continue;
                if (ids[1].equals("Duplicate") && second.kind == FinanceSms.Kind.EXPENSE && first.amount.compareTo(second.amount)==0)
                    duplicateLinks.putIfAbsent(ids[3],ids[2]);
                if (ids[1].equals("Refund") && second.kind == FinanceSms.Kind.REFUND && claimedRefunds.add(ids[3]))
                    refunds.merge(ids[2],CategorySplit.paise(second.amount),Math::addExact);
                if (ids[1].equals("Own transfer") && second.kind == FinanceSms.Kind.CREDIT && first.amount.compareTo(second.amount)==0) {
                    skippedTransfers.add(ids[2]); skippedTransfers.add(ids[3]);
                }
            }
        }
        for (String primary : duplicateLinks.values()) {
            if (duplicateLinks.containsKey(primary)) throw new IllegalArgumentException("A linked alert cannot also be the primary alert.");
        }
        if (!duplicateLinks.isEmpty() || !refunds.isEmpty()) {
            var present = new HashSet<String>();
            for (var message : inbox.messages()) {
                if (message.transaction() != null && message.transaction().kind == FinanceSms.Kind.EXPENSE) {
                    String id = CategoryReview.fingerprint(message);
                    present.add(id);
                    if (refunds.getOrDefault(id, 0L) > 0 && CategorySplit.rupees(refunds.get(id)).compareTo(message.transaction().amount) > 0) {
                        throw new IllegalArgumentException("Linked refunds exceed the original purchase.");
                    }
                }
            }
            duplicateLinks.values().removeIf(primary -> !present.contains(primary));
        }
        skippedTransfers.addAll(duplicateLinks.keySet());
        return new FinanceAdjustments(skippedTransfers, refunds, tripCredits, paymentMethods);
    }
}
