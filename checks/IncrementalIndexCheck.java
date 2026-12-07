package app.smsworkbench;

import app.smsworkbench.domain.journal.JournalDiff;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure-JVM verification for issue.md: diff classification and incremental SpendingLedger
 * parity + latency against full rebuild across 5,000 synthetic messages.
 */
public final class IncrementalIndexCheck {
    public static void main(String[] args) {
        testDiffClassification();
        testIncrementalSpendingLedgerParityAndSpeed();
        System.out.println("IncrementalIndexCheck: ALL PASSED");
    }

    private static void testDiffClassification() {
        var prev = DailyLedger.EMPTY.with("category:fp1", "Food").with("note:fp1", "Lunch");
        var nextCat = prev.with("category:fp1", "Shopping");
        var catPlan = JournalDiff.analyze(prev, nextCat);
        assert !catPlan.requiresGlobalRebuild() && !catPlan.flowChanged();
        assert catPlan.affectedFps().size() == 1 && catPlan.affectedFps().contains("fp1");
        assert catPlan.merchantSince().isEmpty() && catPlan.payeeRuleKeys().isEmpty();

        var nextNote = prev.with("note:fp1", "Dinner").with("triptag:fp1", "Goa");
        var notePlan = JournalDiff.analyze(prev, nextNote);
        assert !notePlan.requiresGlobalRebuild() && !notePlan.flowChanged();
        assert notePlan.affectedFps().size() == 1 && notePlan.affectedFps().contains("fp1");

        var nextMerchant = prev.with("merchant:swiggy", "Dining").with("merchantdate:swiggy", "1000");
        var merchPlan = JournalDiff.analyze(prev, nextMerchant);
        assert !merchPlan.requiresGlobalRebuild();
        assert merchPlan.merchantSince().containsKey("swiggy") && merchPlan.merchantSince().get("swiggy") == 0L;

        var nextBudget = prev.with("budget:2026-12:Food", "500000");
        var budgetPlan = JournalDiff.analyze(prev, nextBudget);
        assert !budgetPlan.hasAnyIndexWork() : "Budget metadata must trigger zero transaction index work";

        var nextSelf = prev.with("self_ids", "me@upi");
        assert JournalDiff.analyze(prev, nextSelf).requiresGlobalRebuild();
    }

    private static void testIncrementalSpendingLedgerParityAndSpeed() {
        long baseMs = 1_764_547_200_000L; // 2025-12-01 UTC
        var messages = new ArrayList<Ledger.Message>(5_000);
        for (int i = 0; i < 5_000; i++) {
            long ts = baseMs + (i * 60_000L);
            if (i % 5 == 0) {
                String vendor = (i % 25 == 0) ? "SWIGGY" : "BIGBASKET_" + (i % 40);
                messages.add(new Ledger.Message("AX-HDFCBK-S",
                    "INR 250.00 debited from A/c XX1234 to " + vendor + " via UPI", ts, 1, false));
            } else {
                messages.add(new Ledger.Message("PROMO-" + (i % 10), "Flash sale offer #" + i, ts, 1, false));
            }
        }
        var target = messages.get(0);
        var fp = target.fingerprint();
        DailyLedger d0 = DailyLedger.EMPTY;
        DailyLedger d1 = d0.with("category:" + fp, "Entertainment").with("note:" + fp, "Movie snacks");

        var baseline = SpendingLedger.build(messages, d0, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), true, ZoneOffset.UTC, baseMs);
        var fullUpdated = SpendingLedger.build(messages, d1, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), true, ZoneOffset.UTC, baseMs);

        long t0 = System.nanoTime();
        var diff = JournalDiff.analyze(d0, d1);
        var single = SpendingLedger.resolveSingle(
            target, d1, FinanceAdjustments.EMPTY, Collections.emptyMap(), Collections.emptyMap(),
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptySet(), baseline.suggestions(),
            Collections.emptyMap(), true
        );
        var incremental = baseline.withUpdatedRows(Map.of(fp, single), baseMs);
        long elapsedMs = Math.round((System.nanoTime() - t0) / 1e6);

        assert !diff.requiresGlobalRebuild();
        var incRow = incremental.rowFor(fp);
        var fullRow = fullUpdated.rowFor(fp);
        assert incRow != null && fullRow != null;
        assert "Entertainment".equals(incRow.category()) && incRow.category().equals(fullRow.category());
        assert "Movie snacks".equals(incRow.note()) && incRow.note().equals(fullRow.note());
        assert incRow.effectiveSpendPaise() == fullRow.effectiveSpendPaise();
        assert incremental.spendBetween(baseMs, baseMs + 400_000_000L)
            == fullUpdated.spendBetween(baseMs, baseMs + 400_000_000L);
        YearMonth ym = YearMonth.of(2025, 12);
        Map<String, BigDecimal> incTotals = new LinkedHashMap<>(incremental.categoryTotals(ym, ZoneOffset.UTC));
        Map<String, BigDecimal> fullTotals = new LinkedHashMap<>(fullUpdated.categoryTotals(ym, ZoneOffset.UTC));
        assert incTotals.equals(fullTotals) : "Category totals mismatch: " + incTotals + " vs " + fullTotals;
        assert elapsedMs < 250 : "Incremental 5k update took too long: " + elapsedMs + " ms";
    }
}
