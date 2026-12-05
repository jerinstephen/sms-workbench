package app.smsworkbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** A seasonal linear model fitted to completed local calendar days. Amounts are rupees. */
final class ExpenseForecast {
    record Model(double weekday, double recent) {
        static Model read(InputStream in) throws IOException {
            if (in == null) throw new IOException("Model file unavailable.");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            for (int n; (n = in.read(buffer)) != -1;) {
                if (bytes.size() + n > 1024) throw new IOException("Model exceeds 1 KB.");
                bytes.write(buffer, 0, n);
            }
            String[] terms = bytes.toString(StandardCharsets.US_ASCII.name()).trim().split("\\s+");
            try {
                if (terms.length == 3 && terms[0].equals("SWB-SEASONAL-1")) {
                    double w = Double.parseDouble(terms[1]), r = Double.parseDouble(terms[2]);
                    if (w >= 0 && r >= 0 && w + r <= 1) return new Model(w, r);
                }
            } catch (NumberFormatException ignored) { /* Expected malformed optional input; preserve the existing fallback. */ }
            throw new IOException("Choose a valid SMS Workbench seasonal model.");
        }
    }
    static ExpenseForecast from(Iterable<Ledger.Message> rows, DailyLedger journal, FinanceAdjustments adjusted,
            LocalDate today, ZoneId zone, String installed) throws IOException {
        var model = selectedModel(installed);
        var amounts = new HashMap<LocalDate, Double>();
        long nowMs = System.currentTimeMillis();
        var list = new ArrayList<Ledger.Message>();
        for (var row : rows) list.add(row);
        var spending = SpendingLedger.build(list, journal, adjusted, null, null, null, true, zone, nowMs);
        for (var r : spending.allRows()) {
            var row = r.message();
            LocalDate date = Instant.ofEpochMilli(row.date).atZone(zone).toLocalDate();
            if (date.isBefore(today.minusDays(84)) || !date.isBefore(today) || !r.countsAsSpend(nowMs)) continue;
            double spent = CategorySplit.rupees(r.effectiveSpendPaise()).doubleValue();
            if (spent > 0) amounts.merge(date, spent, Double::sum);
        }
        return new ExpenseForecast(amounts, today, model);
    }

    static Model selectedModel(String installed) throws IOException {
        return installed.isEmpty() ? new ExpenseForecast.Model(0, 0)
            : ExpenseForecast.Model.read(new ByteArrayInputStream(installed.getBytes(StandardCharsets.US_ASCII)));
    }

    final int days, active;
    private final double mean, recentMean;
    private final double[] weekday = new double[7];
    private final Model model;
    ExpenseForecast(Map<LocalDate,Double> amounts, LocalDate today, Model model) {
        this.model = model;
        LocalDate start = today.minusDays(84);
        while (start.isBefore(today) && !amounts.containsKey(start)) start = start.plusDays(1);
        int[] count = new int[7];
        int n = 0, seen = 0, recentDays = 0;
        double total = 0, recentTotal = 0;
        for (LocalDate d = start; d.isBefore(today); d = d.plusDays(1)) {
            double amount = amounts.getOrDefault(d, 0d);
            int i = d.getDayOfWeek().ordinal();
            weekday[i] += amount;
            count[i]++;
            total += amount;
            if (amount > 0) seen++;
            if (!d.isBefore(today.minusDays(14))) { recentTotal += amount; recentDays++; }
            n++;
        }
        days = n;
        active = seen;
        mean = total / Math.max(days, 1);
        recentMean = recentTotal / Math.max(recentDays, 1);
        for (int i = 0; i < 7; i++) weekday[i] /= Math.max(count[i], 1);
    }
    boolean sufficient() { return days >= 14 && active >= 3; }
    double daily(LocalDate day) {
        return model.weekday * weekday[day.getDayOfWeek().ordinal()] + model.recent * recentMean
            + (1 - model.weekday - model.recent) * mean;
    }
    double monthly(YearMonth period) {
        double total = 0;
        for (int i = 1; i <= period.lengthOfMonth(); i++) total += daily(period.atDay(i));
        return total;
    }
}
