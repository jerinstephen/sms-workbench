package app.smsworkbench;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Canonical SQL-backed spending aggregate and message-chunk query repository. */
final class LedgerQueryRepository {
    private final WorkbenchDatabase db;

    LedgerQueryRepository(WorkbenchDatabase db) {
        this.db = db;
    }

    long spendTotalBetween(long startMs, long endMs) {
        return db.spending().sumSpendBetween(startMs, endMs, System.currentTimeMillis());
    }

    int spendCountBetween(long startMs, long endMs) {
        return db.spending().countSpendBetween(startMs, endMs, System.currentTimeMillis());
    }

    Map<String, BigDecimal> spendCategoryTotals(YearMonth month, ZoneId zone) {
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        return spendCategoryTotalsBetween(start, end);
    }

    Map<String, BigDecimal> spendCategoryTotalsBetween(long startMs, long endMs) {
        var out = new TreeMap<String, BigDecimal>();
        for (var row : db.spending().categorySumsBetween(startMs, endMs, System.currentTimeMillis())) {
            out.put(row.category, CategorySplit.rupees(row.totalPaise));
        }
        return out;
    }

    WorkbenchStore.MonthSpendSummary monthSpendSummary(YearMonth month, ZoneId zone) {
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long nowMs = System.currentTimeMillis();
        var totals = new TreeMap<String, BigDecimal>();
        var counts = new TreeMap<String, Integer>();
        for (var row : db.spending().categorySumsBetween(start, end, nowMs)) {
            if (row.category == null || row.totalPaise <= 0L) continue;
            totals.put(row.category, CategorySplit.rupees(row.totalPaise));
            counts.put(row.category, row.txCount);
        }
        int expenseCount = db.spending().countSpendBetween(start, end, nowMs);
        return new WorkbenchStore.MonthSpendSummary(
            Collections.unmodifiableMap(totals),
            Collections.unmodifiableMap(counts),
            expenseCount
        );
    }

    List<Long> spendTimestamps(long nowMs) {
        return db.spending().spendTimestamps(nowMs);
    }

    boolean hasAnySpend(long nowMs) {
        return db.spending().hasAnySpend(nowMs);
    }

    boolean hasFinancialBefore(long beforeMs) {
        return db.spending().hasFinancialBefore(beforeMs);
    }

    boolean monthHasPersonalShares(YearMonth month, ZoneId zone) throws Exception {
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        if (!db.parts().exists("sms-index")) return false;
        var fps = db.spending().spendFingerprintsBetween(start, end, System.currentTimeMillis());
        if (fps.isEmpty()) return false;
        for (int i = 0; i < fps.size(); i += 400) {
            var slice = fps.subList(i, Math.min(fps.size(), i + 400));
            for (var m : decodeMessagesForFingerprints(slice)) {
                if (m.hasPeople()) return true;
            }
        }
        return false;
    }

    List<WorkbenchDatabase.MerchantSum> spendTopMerchants(long startMs, long endMs, int limit) {
        return db.spending().topMerchantsBetween(startMs, endMs, System.currentTimeMillis(), limit);
    }

    long spendMerchantTotal(String merchant, long startMs, long endMs) {
        return db.spending().merchantTotalBetween(merchant, startMs, endMs, System.currentTimeMillis());
    }

    DailyWidgetTotals spendDailyMethodTotals(LocalDate day, ZoneId zone) {
        long start = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var card = BigDecimal.ZERO;
        var upi = BigDecimal.ZERO;
        for (var row : db.spending().methodSumsBetween(start, end, System.currentTimeMillis())) {
            var amt = CategorySplit.rupees(row.totalPaise);
            if (row.creditCard || Trip.Method.CARD.name().equals(row.method)) card = card.add(amt);
            else if (Trip.Method.UPI.name().equals(row.method)) upi = upi.add(amt);
        }
        return new DailyWidgetTotals(card, upi);
    }

    Set<LocalDate> spendDaysBetween(long startMs, long endMs, ZoneId zone) {
        var days = new HashSet<LocalDate>();
        for (long ts : db.spending().spendTimestampsBetween(startMs, endMs, System.currentTimeMillis())) {
            days.add(Instant.ofEpochMilli(ts).atZone(zone).toLocalDate());
        }
        return days;
    }

    List<Ledger.Message> decodeMessagesForFingerprints(List<String> fps) throws Exception {
        if (fps == null || fps.isEmpty()) return Collections.emptyList();
        var result = new ArrayList<Ledger.Message>(fps.size());
        for (int offset = 0; offset < fps.size(); offset += 400) {
            var batch = fps.subList(offset, Math.min(fps.size(), offset + 400));
            var owners = new ArrayList<String>(batch.size());
            for (String fp : batch) owners.add("sms:" + fp);
            var parts = db.parts().readBatch(owners);
            var byOwner = new HashMap<String, ByteArrayOutputStream>(batch.size() * 2);
            for (var p : parts) {
                byOwner.computeIfAbsent(p.owner, k -> new ByteArrayOutputStream()).write(p.payload);
            }
            for (String fp : batch) {
                var bos = byOwner.get("sms:" + fp);
                if (bos == null) continue;
                byte[] clear = WorkbenchDatabase.decodePayload(bos.toByteArray());
                var msgs = Archive.decodeRows(clear).messages();
                if (!msgs.isEmpty()) result.add(msgs.get(0));
            }
        }
        return result;
    }
}
