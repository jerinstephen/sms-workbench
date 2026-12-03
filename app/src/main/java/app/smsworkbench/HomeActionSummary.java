package app.smsworkbench;

import java.io.*;
import java.time.*;
import java.util.*;

/** Small persisted action list, kept separate from the full inbox. */
record HomeActionSummary(long revision, int reviewCount, List<Commitment> commitments) {
    record Commitment(String label, long paise, LocalDate day) {}
    static final HomeActionSummary EMPTY = new HomeActionSummary(-1, 0, Collections.emptyList());
    static HomeActionSummary compute(long revision, List<Ledger.Message> rows, DailyLedger daily,
            FinanceAdjustments adjusted, ZoneId zone) {
        var today = LocalDate.now(zone);
        var due = new ArrayList<Commitment>();
        for (var message : rows) {
            var bill = DueReminder.from(message, daily);
            if (bill == null || bill.closed(daily) || bill.paise() <= 0) continue;
            var day = bill.at().toLocalDate();
            if (!day.isBefore(today) && !day.isAfter(today.plusDays(14))) due.add(new Commitment(bill.label(), bill.paise(), day));
        }
        due.sort(Comparator.comparing(Commitment::day));
        return new HomeActionSummary(revision, new ReviewBatch(rows, daily, adjusted).pending.size(),
            Collections.unmodifiableList(new ArrayList<>(due.subList(0, Math.min(5, due.size())))));
    }
    byte[] encode() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(1); out.writeLong(revision); out.writeInt(reviewCount); out.writeInt(commitments.size());
            for (var entry : commitments) { out.writeUTF(entry.label()); out.writeLong(entry.paise()); out.writeLong(entry.day().toEpochDay()); }
        }
        return bytes.toByteArray();
    }
    static HomeActionSummary decode(byte[] bytes) throws IOException {
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != 1) throw new IOException("Invalid action summary");
            long revision = in.readLong(); int count = in.readInt(); int size = in.readInt();
            if (count < 0 || size < 0 || size > 5) throw new IOException("Invalid action count");
            var entries = new ArrayList<Commitment>();
            for (int i=0; i<size; i++) entries.add(new Commitment(in.readUTF(), in.readLong(), LocalDate.ofEpochDay(in.readLong())));
            return new HomeActionSummary(revision, count, Collections.unmodifiableList(entries));
        }
    }
}
