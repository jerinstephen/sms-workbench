package app.smsworkbench;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** Pure-Java unit tests for Phase 1+ WidgetStateRepository, NeedsYou priority, DailyPace streaks, and privacy masking. */
public final class WidgetRedesignCheck {
    private static void assertTrue(boolean cond, String label) {
        if (!cond) throw new AssertionError("Expected true: " + label);
    }

    private static void assertEq(Object actual, Object expected, String label) {
        if (!Objects.equals(actual, expected)) {
            throw new AssertionError(label + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }

    public static void main(String[] args) {
        ZoneId zone = ZoneId.of("Asia/Kolkata");
        LocalDate wednesday = LocalDate.of(2026, 12, 2);
        long nowMs = wednesday.atTime(15, 0).atZone(zone).toInstant().toEpochMilli();
        long wedMorning = wednesday.atTime(9, 30).atZone(zone).toInstant().toEpochMilli();
        long tueAfternoon = wednesday.minusDays(1).atTime(14, 0).atZone(zone).toInstant().toEpochMilli();

        // 1. NOT_SET_UP when payday is absent
        var unsetInput = new WidgetStateRepository.WidgetInput(
            Collections.emptyList(), DailyLedger.EMPTY, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            Collections.emptyList(), Collections.emptyList(), Collections.emptyMap(),
            null, null, new int[]{50, 100, 200}, false, wednesday, zone, nowMs
        );
        var unsetStates = WidgetStateRepository.buildAll(unsetInput);
        assertEq(unsetStates.pace().status(), WidgetStateRepository.PaceStatus.NOT_SET_UP, "Unset pace status");
        assertEq(unsetStates.countdown().configured(), false, "Unset countdown");

        // 2. Normal pace + TRANSFER exclusion + W5 ThisMonth + DailyPace streak
        var coffeeSpend = new Ledger.Message("HDFCBK",
            "Amt Sent Rs.400.00 From HDFCBK A/C *6897 To Blue Tokai via UPI Ref 1001. Avl Bal Rs.30000.00",
            wedMorning, 1, false, "Food");
        var selfDebit = new Ledger.Message("HDFCBK",
            "Amt Sent Rs.5000.00 From HDFCBK A/C *6897 To SBI Own via UPI Ref 1002",
            tueAfternoon, 1, false, null);
        var daily = DailyLedger.EMPTY
            .with("payday:date", wednesday.plusDays(15).toString())
            .with("payday:bills", "5000")
            .with("payday:goal", "10000")
            .with("flow:" + selfDebit.fingerprint(), FlowType.TRANSFER.name())
            .with("flowsrc:" + selfDebit.fingerprint(), FlowTypeSource.USER.name());
        var tueOverSpend = new Ledger.Message("HDFCBK",
            "Amt Sent Rs.1500.00 From HDFCBK A/C *6897 To Amazon via UPI Ref 1003",
            tueAfternoon, 1, false, "Shopping");

        Map<String, Long> historicalPace = new HashMap<>();
        historicalPace.put(wednesday.minusDays(2).toString(), 900_00L); // Mon: ₹0 spent -> NO_SPEND
        historicalPace.put(wednesday.minusDays(1).toString(), 1000_00L); // Tue: ₹1,500 spent (> ₹1,000) -> OVER_PACE even if today's pace were ₹2,000!
        historicalPace.put(wednesday.toString(), 1000_00L);

        var waiting1 = new WidgetStateRepository.PauseItemInput("p1", "Sony Headphones", 24999_00L, tueAfternoon, nowMs + 6 * 3_600_000L, "WAITING");
        var waiting2 = new WidgetStateRepository.PauseItemInput("p2", "Jacket", 3999_00L, tueAfternoon, nowMs + 28 * 3_600_000L, "WAITING");
        var waiting3 = new WidgetStateRepository.PauseItemInput("p3", "Keyboard", 7999_00L, tueAfternoon, nowMs + 36 * 3_600_000L, "WAITING");
        var skipped1 = new WidgetStateRepository.PauseItemInput("p4", "Shoes", 4500_00L, tueAfternoon, tueAfternoon, "SKIPPED");

        var msgs = List.of(coffeeSpend, selfDebit, tueOverSpend);
        var input = new WidgetStateRepository.WidgetInput(
            msgs, daily, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            BankBalances.history(msgs, zone, daily),
            List.of(waiting1, waiting2, waiting3, skipped1),
            historicalPace, null, null, new int[]{50, 100, 200}, false, wednesday, zone, nowMs
        );
        var states = WidgetStateRepository.buildAll(input);
        var preparedLedger = SpendingLedger.build(msgs, daily, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            null, null, true, zone, nowMs);
        var shared = WidgetStateRepository.buildAll(input, preparedLedger);
        assertEq(shared.pace(), states.pace(), "Reused pace ledger");
        assertEq(shared.thisMonth(), states.thisMonth(), "Reused monthly ledger");
        assertEq(shared.plan(), states.plan(), "Reused plan ledger");
        assertEq(shared.commitments(), states.commitments(), "Reused balance after commitments");

        // Balance = 30,000 - 5,000 bills - 10,000 goal = 15,000 free / 15 days = ₹1,000/day, spent today = ₹400, left = ₹600
        assertEq(states.pace().status(), WidgetStateRepository.PaceStatus.NORMAL, "Normal pace status");
        assertEq(states.pace().dailyPacePaise(), 1000_00L, "Daily pace paise");
        assertEq(states.pace().spentTodayPaise(), 400_00L, "Spent today excludes Tuesday & transfer");
        assertEq(states.pace().leftTodayPaise(), 600_00L, "Left today paise");
        assertTrue(states.pace().progressRatio() > 0.39 && states.pace().progressRatio() < 0.41, "Progress ratio 0.4");
        assertTrue(states.pace().quickSubtitle().contains("₹1,000 a day"), "Quick subtitle summarizes pace");

        // W5 total month spend must equal Food(400) + Shopping(1500) = 1900 (excludes 5000 TRANSFER!)
        assertEq(states.thisMonth().totalPaise(), 1900_00L, "Month spend excludes TRANSFER");

        // W1 Week Streak: Mon = NO_SPEND (+1), Tue = OVER_PACE (0 vs historical 1000), Wed = TODAY (+1 because 400 <= 1000)
        assertEq(states.weekStreak().days().size(), 7, "Mon-Sun 7 days");
        assertEq(states.weekStreak().days().get(0).kind(), WidgetStateRepository.DayStreakKind.NO_SPEND, "Monday NO_SPEND");
        assertEq(states.weekStreak().days().get(1).kind(), WidgetStateRepository.DayStreakKind.OVER_PACE, "Tuesday OVER_PACE vs historical DailyPace");
        assertEq(states.weekStreak().days().get(2).kind(), WidgetStateRepository.DayStreakKind.TODAY, "Wednesday TODAY");
        assertEq(states.weekStreak().days().get(3).kind(), WidgetStateRepository.DayStreakKind.FUTURE, "Thursday FUTURE");
        assertEq(states.weekStreak().underPaceDays(), 2, "Under pace days count");

        // W3 Waiting list: max 2 rows, extraCount = 1, countdown formatted
        assertEq(states.waitingList().rows().size(), 2, "Waiting list capped at 2");
        assertEq(states.waitingList().extraCount(), 1, "Waiting list extraCount");
        assertEq(states.waitingList().rows().get(0).countdownText(), "Decide in 6 hours", "6h countdown");
        assertEq(states.waitingList().rows().get(1).countdownText(), "Decide tomorrow", "28h countdown");

        // W2 Saved by waiting
        assertEq(states.savedByWaiting().savedPaise(), 4500_00L, "Saved by waiting total");
        assertEq(states.savedByWaiting().skippedCount(), 1, "Skipped count");
        assertTrue(!states.savedByWaiting().sinceDateLabel().isEmpty(), "Since date populated");

        // 3. PAST_PACE state when spending exceeds daily pace
        var bigSpend = new Ledger.Message("HDFCBK",
            "Amt Sent Rs.1250.00 From HDFCBK A/C *6897 To Groceries via UPI Ref 1004. Avl Bal Rs.30000.00",
            wedMorning + 60_000L, 1, false, "Food");
        var pastInput = new WidgetStateRepository.WidgetInput(
            List.of(coffeeSpend, bigSpend), daily, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            null, Collections.emptyList(), historicalPace,
            null, null, new int[]{50, 100, 200}, true, wednesday, zone, nowMs
        );
        var pastStates = WidgetStateRepository.buildAll(pastInput);
        assertEq(pastStates.pace().status(), WidgetStateRepository.PaceStatus.PAST_PACE, "Past pace status");
        assertEq(pastStates.pace().overTodayPaise(), 650_00L, "650 past pace");
        assertTrue(pastStates.pace().hidden(), "Privacy hidden flag propagates");
        assertTrue(pastStates.pace().progressRatio() > 0.99, "Ring ratio still computable when hidden");

        // 4. NEEDS_YOU priority & payee privacy masking
        var selfOut = new Ledger.Message("HDFCBK",
            "Amt Sent Rs.2500.00 From HDFCBK A/C *6897 To Self via UPI Ref 2001. Avl Bal Rs.30000.00",
            nowMs - 3_600_000L, 1, false, null);
        var selfIn = new Ledger.Message("HDFCBK",
            "Rs.2500.00 credited to A/C *6897 via IMPS Ref 2002.",
            nowMs - 3_540_000L, 1, false, null);
        var nyHiddenInput = new WidgetStateRepository.WidgetInput(
            List.of(selfOut, selfIn),
            daily.with("payday:bills", "0").with("payday:goal", "0"),
            FinanceAdjustments.EMPTY, Collections.emptyMap(),
            null, Collections.emptyList(), historicalPace,
            null, null, new int[]{50, 100, 200}, true, wednesday, zone, nowMs
        );
        var nyHidden = WidgetStateRepository.buildAll(nyHiddenInput);
        assertTrue(nyHidden.needsYou().hasItem(), "Suggested transfer surfaced in NeedsYou");
        assertEq(nyHidden.needsYou().title(), "A payment needs you", "W7 hides payee & amount when Hide Amounts is on");
        assertEq(nyHidden.needsYou().detail(), "Tap to review in Workbench", "W7 hides detail when Hide Amounts is on");

        var nyVisibleInput = new WidgetStateRepository.WidgetInput(
            List.of(selfOut, selfIn),
            daily.with("payday:bills", "0").with("payday:goal", "0"),
            FinanceAdjustments.EMPTY, Collections.emptyMap(),
            null, Collections.emptyList(), historicalPace,
            null, null, new int[]{50, 100, 200}, false, wednesday, zone, nowMs
        );
        var nyVisible = WidgetStateRepository.buildAll(nyVisibleInput);
        assertEq(nyVisible.needsYou().title(), "₹2,500 sent", "W7 shows amount sent");
        assertTrue(!NeedsYouResolver.isAlreadyResolved(daily, selfOut.fingerprint()), "Fresh item is not yet resolved");
        var resolvedDaily = daily.with("flow:" + selfOut.fingerprint(), FlowType.TRANSFER.name())
            .with("flowsrc:" + selfOut.fingerprint(), FlowTypeSource.USER.name());
        assertTrue(NeedsYouResolver.isAlreadyResolved(resolvedDaily, selfOut.fingerprint()), "USER flow marks NeedsYou idempotent");

        // 5. Phase 5: Plan, ComingUp, Countdown
        var planDaily = daily.with("manualbill:emi1", "EMI|" + wednesday.plusDays(4) + "|2500000");
        var planInput = new WidgetStateRepository.WidgetInput(
            msgs, planDaily, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            BankBalances.history(msgs, zone, planDaily), Collections.emptyList(), historicalPace,
            null, null, new int[]{50, 100, 200}, false, wednesday, zone, nowMs
        );
        var planStates = WidgetStateRepository.buildAll(planInput);
        assertTrue(planStates.plan().configured(), "Plan configured");
        assertEq(planStates.plan().nextBillSummary(), "✓ EMI set aside · 6 Dec", "Next bill formatted cleanly");
        assertTrue(planStates.comingUp().hasBills(), "Coming up has manual EMI bill");
        assertEq(planStates.comingUp().bills().get(0).covered(), true, "EMI covered by ₹30,000 balance");
        assertEq(planStates.countdown().daysLeft(), 15, "Countdown shows 15 days");

        // 6. Phase 6: ThisMonth top slices + CategoryLimit under/over limit
        var foodLimitDaily = daily.budget(java.time.YearMonth.from(wednesday), "Food", 1000_00L);
        var limitUnderInput = new WidgetStateRepository.WidgetInput(
            msgs, foodLimitDaily, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            null, Collections.emptyList(), historicalPace,
            null, null, new int[]{50, 100, 200}, false, wednesday, zone, nowMs
        );
        var catUnder = WidgetStateRepository.buildCategoryLimit(limitUnderInput, "Food");
        assertTrue(catUnder.hasLimit() && !catUnder.overLimit(), "Food ₹400 under ₹1,000 limit");
        assertEq(catUnder.spentPaise(), 400_00L, "Food spent 400");

        var foodOverDaily = daily.budget(java.time.YearMonth.from(wednesday), "Food", 250_00L);
        var limitOverInput = new WidgetStateRepository.WidgetInput(
            msgs, foodOverDaily, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            null, Collections.emptyList(), historicalPace,
            null, null, new int[]{50, 100, 200}, false, wednesday, zone, nowMs
        );
        var catOver = WidgetStateRepository.buildCategoryLimit(limitOverInput, "Food");
        assertTrue(catOver.hasLimit() && catOver.overLimit(), "Food ₹400 over ₹250 limit");

        // 7. Phase 7: WeekStreak respects historical DailyPace snapshots even if today's pace changed to 500
        Map<String, Long> shiftedPace = new HashMap<>();
        shiftedPace.put(wednesday.minusDays(2).toString(), 900_00L);
        shiftedPace.put(wednesday.minusDays(1).toString(), 2000_00L); // Was ₹2,000 yesterday when ₹1,500 was spent -> UNDER_PACE!
        shiftedPace.put(wednesday.toString(), 500_00L);
        var weekInput = new WidgetStateRepository.WidgetInput(
            msgs, daily, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            BankBalances.history(msgs, zone, daily), Collections.emptyList(), shiftedPace,
            null, null, new int[]{50, 100, 200}, false, wednesday, zone, nowMs
        );
        var weekStates = WidgetStateRepository.buildAll(weekInput);
        assertEq(weekStates.weekStreak().days().get(1).kind(), WidgetStateRepository.DayStreakKind.UNDER_PACE,
            "Tuesday judged against Tuesday DailyPace (1500 <= 2000)");
        assertEq(weekStates.weekStreak().underPaceDays(), 3, "Mon + Tue + Wed under pace");

        // 8. Phase 8: ManualCash entry counts as CASH SPEND & is excluded from ReviewBatch
        var cashMsg = ManualCash.createMessage(150_00L, "Cash", "Tea & snacks", nowMs);
        assertTrue(ManualCash.isManual(cashMsg), "ManualCash recognized");
        assertEq(cashMsg.transaction().amount.compareTo(new BigDecimal("150")), 0, "ManualCash amount 150");
        assertEq(FinanceAdjustments.EMPTY.method(cashMsg), Trip.Method.CASH, "ManualCash method CASH");
        var cashInput = new WidgetStateRepository.WidgetInput(
            List.of(coffeeSpend, cashMsg),
            daily.with("flow:" + cashMsg.fingerprint(), FlowType.SPEND.name())
                .with("flowsrc:" + cashMsg.fingerprint(), FlowTypeSource.USER.name())
                .with("category:" + cashMsg.fingerprint(), "Cash"),
            FinanceAdjustments.EMPTY, Collections.emptyMap(),
            BankBalances.history(List.of(coffeeSpend, cashMsg), zone, daily),
            Collections.emptyList(), shiftedPace,
            null, null, new int[]{50, 100, 200}, false, wednesday, zone, nowMs
        );
        var cashStates = WidgetStateRepository.buildAll(cashInput);
        assertEq(cashStates.logCash().todayCashPaise(), 150_00L, "Today's cash total sums ManualCash");
        assertEq(cashStates.pace().spentTodayPaise(), 550_00L, "Pace spentToday includes ManualCash (400+150)");
        assertEq(cashStates.labelSpending().unlabelledGroupCount(), 0, "ManualCash excluded from ReviewBatch");

        var defaultCash = SpendingLedger.build(List.of(cashMsg), DailyLedger.EMPTY, FinanceAdjustments.EMPTY,
            null, null, null, true, zone, nowMs).rowFor(cashMsg.fingerprint());
        assertEq(defaultCash.flowType(), FlowType.SPEND, "Cash defaults to spending");
        assertEq(defaultCash.flowTypeSource(), FlowTypeSource.USER, "Cash default is confirmed");
        var staleCashFlow = Map.of(cashMsg.fingerprint(), new SpendingLedger.WorkbenchStoreFlowOverride(
            FlowType.SPEND, FlowTypeSource.USER, null));
        for (var choice : List.of(FlowType.EXCLUDED, FlowType.TRANSFER, FlowType.NOT_ME, FlowType.SPEND)) {
            var cashDaily = DailyLedger.EMPTY.with("flow:" + cashMsg.fingerprint(), choice.name())
                .with("flowsrc:" + cashMsg.fingerprint(), FlowTypeSource.USER.name());
            for (var persisted : List.of(Collections.<String, SpendingLedger.WorkbenchStoreFlowOverride>emptyMap(), staleCashFlow)) {
                var cashLedger = SpendingLedger.build(List.of(cashMsg), cashDaily, FinanceAdjustments.EMPTY,
                    null, persisted, null, true, zone, nowMs);
                var resolved = cashLedger.rowFor(cashMsg.fingerprint());
                assertEq(resolved.flowType(), choice, "Cash honors journal choice even with stale Room default");
                assertEq(resolved.effectiveSpendPaise(), choice == FlowType.SPEND ? 150_00L : 0L,
                    "Cash classification updates spending totals");
                var indexed = ParsedSmsIndex.parse(cashMsg, cashDaily, FinanceAdjustments.EMPTY, zone,
                    ParsedSmsIndex.PARSER_VERSION, 0, null, true, resolved);
                assertEq(indexed.countsAsSpend(nowMs), choice == FlowType.SPEND, "Index honors cash classification");
            }
            var storedChoice = Map.of(cashMsg.fingerprint(), new SpendingLedger.WorkbenchStoreFlowOverride(
                choice, FlowTypeSource.USER, null));
            var fromRoom = SpendingLedger.build(List.of(cashMsg), DailyLedger.EMPTY, FinanceAdjustments.EMPTY,
                null, storedChoice, null, true, zone, nowMs).rowFor(cashMsg.fingerprint());
            assertEq(fromRoom.flowType(), choice, "Cash honors Room choice without journal override");
        }

        System.out.println("WidgetRedesignCheck: ALL PASSED");
    }
}
