package app.smsworkbench;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;

final class DerivedInsights {
    record MonthComparison(long currentPaise, long previousPaise, int deltaPercent) {}
    record TopMerchant(String merchant, long totalPaise, int count) {}
    record NetWorth(long bankPaise, long cardOutstandingPaise, long netPaise) {}
    record IncomeSummary(int typicalDay, long medianMonthlyPaise) {}
    record MerchantCapStatus(String merchant, long spentPaise, long capPaise, boolean over) {}

    static MonthComparison compareMonths(List<ParsedSmsIndex.Row> financialRows, YearMonth current, ZoneId zone) {
        long nowMs = System.currentTimeMillis();
        long curStart = current.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long curEnd = current.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long prevStart = current.minusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long cur = 0L, prev = 0L;
        for (var r : financialRows) {
            if (!r.countsAsSpend(nowMs)) continue;
            long amt = r.effectiveSpendPaise();
            if (r.date() >= curStart && r.date() < curEnd) cur += amt;
            else if (r.date() >= prevStart && r.date() < curStart) prev += amt;
        }
        int delta = prev <= 0 ? 0 : (int) Math.round((cur - prev) * 100.0 / prev);
        return new MonthComparison(cur, prev, delta);
    }

    static List<TopMerchant> topMerchants(List<ParsedSmsIndex.Row> financialRows, YearMonth month, ZoneId zone, int limit) {
        long nowMs = System.currentTimeMillis();
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var sums = new HashMap<String, long[]>();
        for (var r : financialRows) {
            if (!r.countsAsSpend(nowMs) || r.date() < start || r.date() >= end) continue;
            String m = r.merchant();
            if (m == null || m.isEmpty()) continue;
            var pair = sums.computeIfAbsent(m, k -> new long[2]);
            pair[0] += r.effectiveSpendPaise();
            pair[1] += 1;
        }
        var result = new ArrayList<TopMerchant>(sums.size());
        sums.forEach((k, v) -> result.add(new TopMerchant(k, v[0], (int) v[1])));
        result.sort((a, b) -> Long.compare(b.totalPaise(), a.totalPaise()));
        return result.size() <= limit ? result : result.subList(0, limit);
    }

    static NetWorth netWorth(List<BankBalances.History> balances, List<CardAccounts.Account> cards) {
        long bank = CategorySplit.paise(PaydayPlan.balanceOf(balances));
        long cardDebt = 0L;
        for (var c : cards) {
            if (c.credit() && c.outstanding() != null && c.outstanding().amount() != null) {
                cardDebt += CategorySplit.paise(c.outstanding().amount());
            }
        }
        return new NetWorth(bank, cardDebt, bank - cardDebt);
    }

    static IncomeSummary detectIncome(List<ParsedSmsIndex.Row> financialRows, ZoneId zone) {
        var byMonth = new TreeMap<YearMonth, Long>();
        var days = new ArrayList<Integer>();
        for (var r : financialRows) {
            if (!r.financial() || !FlowType.INCOME.name().equals(r.flowType()) || r.amountPaise() < 100_000L) continue;
            var zdt = Instant.ofEpochMilli(r.date()).atZone(zone);
            byMonth.merge(YearMonth.from(zdt), r.amountPaise(), Long::sum);
            days.add(zdt.getDayOfMonth());
        }
        if (byMonth.isEmpty()) return new IncomeSummary(1, 0L);
        var vals = new ArrayList<>(byMonth.values());
        Collections.sort(vals);
        long median = vals.get(vals.size() / 2);
        Collections.sort(days);
        int typicalDay = days.get(days.size() / 2);
        return new IncomeSummary(typicalDay, median);
    }

    static List<MerchantCapStatus> merchantCaps(List<ParsedSmsIndex.Row> financialRows, DailyLedger daily, YearMonth month, ZoneId zone) {
        if (daily == null) return Collections.emptyList();
        var caps = new LinkedHashMap<String, Long>();
        for (var key : daily.keys()) {
            if (key.startsWith("merchantcap:")) {
                long capPaise = CategorySplit.paise(PaydayPlan.amount(daily.get(key)));
                if (capPaise > 0) caps.put(key.substring("merchantcap:".length()), capPaise);
            }
        }
        if (caps.isEmpty()) return Collections.emptyList();
        long nowMs = System.currentTimeMillis();
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var spent = new HashMap<String, Long>();
        for (var r : financialRows) {
            if (!r.countsAsSpend(nowMs) || r.date() < start || r.date() >= end || r.merchant() == null) continue;
            if (caps.containsKey(r.merchant())) spent.merge(r.merchant(), r.effectiveSpendPaise(), Long::sum);
        }
        var out = new ArrayList<MerchantCapStatus>(caps.size());
        caps.forEach((m, cap) -> {
            long s = spent.getOrDefault(m, 0L);
            out.add(new MerchantCapStatus(m, s, cap, s > cap));
        });
        return out;
    }

    static String habitTimeInsight(List<ParsedSmsIndex.Row> financialRows, LocalDate today, ZoneId zone) {
        long nowMs = System.currentTimeMillis();
        long minTs = Long.MAX_VALUE;
        long maxTs = Long.MIN_VALUE;
        int count = 0;
        int[] buckets = new int[4];
        for (var r : financialRows) {
            if (!r.countsAsSpend(nowMs)) continue;
            long ts = r.date();
            count++;
            if (ts < minTs) minTs = ts;
            if (ts > maxTs) maxTs = ts;
            tallyHabitHour(ts, zone, buckets);
        }
        return formatHabitInsight(count, minTs, maxTs, buckets);
    }

    static String habitTimeInsightFromTimestamps(List<Long> spendTimestamps, ZoneId zone) {
        if (spendTimestamps == null || spendTimestamps.isEmpty()) return "";
        long minTs = Long.MAX_VALUE;
        long maxTs = Long.MIN_VALUE;
        int count = 0;
        int[] buckets = new int[4];
        for (Long tsObj : spendTimestamps) {
            if (tsObj == null) continue;
            long ts = tsObj;
            count++;
            if (ts < minTs) minTs = ts;
            if (ts > maxTs) maxTs = ts;
            tallyHabitHour(ts, zone, buckets);
        }
        return formatHabitInsight(count, minTs, maxTs, buckets);
    }

    private static void tallyHabitHour(long timestampMs, ZoneId zone, int[] buckets) {
        int hour = Instant.ofEpochMilli(timestampMs).atZone(zone).getHour();
        int idx = hour < 12 ? 0 : hour < 17 ? 1 : hour < 21 ? 2 : 3;
        buckets[idx]++;
    }

    private static String formatHabitInsight(int count, long minTs, long maxTs, int[] buckets) {
        if (count < 10 || maxTs - minTs < 30L * 86_400_000L) return "";
        int best = 0;
        for (int i = 1; i < 4; i++) if (buckets[i] > buckets[best]) best = i;
        String[] labels = {"Morning (before noon)", "Afternoon (12–5 pm)", "Evening (5–9 pm)", "Late night (after 9 pm)"};
        int share = Math.round(buckets[best] * 100f / count);
        return share >= 35 ? "Most purchases happen in the " + labels[best] + " (" + share + "%)" : "";
    }
}
