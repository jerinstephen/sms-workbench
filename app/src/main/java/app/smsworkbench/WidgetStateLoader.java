package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import android.content.Context;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;

/** Background-only Room & WorkbenchStore loader feeding pure-Java WidgetStateRepository. */
final class WidgetStateLoader {
    record LoadedData(
        WidgetStateRepository.WidgetInput input,
        WidgetStateRepository.AllWidgetStates states,
        WorkbenchStore store,
        WorkbenchData data
    ) {
        LoadedData(WidgetStateRepository.WidgetInput input, WidgetStateRepository.AllWidgetStates states) {
            this(input, states, null, null);
        }
    }

    private WidgetStateLoader() {}

    static LoadedData load(Context context) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        long nowMs = System.currentTimeMillis();
        boolean hidden = WidgetPrivacy.hideAmounts(context);
        int[] chips = WidgetPrivacy.cashChips(context);

        List<Ledger.Message> messages = Collections.emptyList();
        DailyLedger daily = DailyLedger.EMPTY;
        FinanceAdjustments adjustments = FinanceAdjustments.EMPTY;
        Map<String, PayeeRule> rules = Collections.emptyMap();
        List<BankBalances.History> histories = Collections.emptyList();
        List<WidgetStateRepository.PauseItemInput> pauseItems = new ArrayList<>();
        Map<String, Long> dailyPaceMap = new LinkedHashMap<>();
        Long monthSpendPaise = null;
        Map<String, BigDecimal> monthCatTotals = null;
        CommitmentModels.CommitmentsSnapshot commitmentsSnap = null;
        boolean commitmentsFailed = false;
        SpendingLedger paceLedger = null;
        WorkbenchStore loadedStore = null;
        WorkbenchData loadedFinanceData = null;

        try {
            loadedStore = new WorkbenchStore(context);
            var store = loadedStore;
            var state = store.readFinanceState();
            if (state != null && state.data() != null) {
                loadedFinanceData = state.data();
                var data = loadedFinanceData;
                messages = data.inbox() != null ? data.inbox().messages() : Collections.emptyList();
                daily = data.daily() != null ? data.daily() : DailyLedger.EMPTY;
                adjustments = data.adjustments() != null ? data.adjustments() : FinanceAdjustments.EMPTY;
            }
            rules = store.allPayeeRules();
            histories = BankBalances.history(messages, zone, daily);
            commitmentsSnap = CommitmentsRepository.getOrCompute(context, store, false, zone);
            commitmentsFailed = CommitmentsRepository.lastRefreshFailed();

            YearMonth thisMonth = YearMonth.from(today);
            long monthStart = thisMonth.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
            long monthEnd = thisMonth.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
            if (store.hasTransactionIndex()) {
                monthSpendPaise = store.spendTotalBetween(monthStart, monthEnd);
                monthCatTotals = store.spendCategoryTotals(thisMonth, zone);
            }

            for (var item : WaitListStore.read(context)) {
                pauseItems.add(new WidgetStateRepository.PauseItemInput(
                    item.id(), item.name(), item.amountPaise(), item.createdAt(), item.remindAt(), item.status()
                ));
            }

            var db = WorkbenchDatabase.open(context);
            LocalDate startOfWeek = today.minusDays(7);
            for (var row : db.spending().dailyPaceRange(startOfWeek.toString(), today.toString())) {
                if (row != null && row.date != null) {
                    dailyPaceMap.put(row.date, Math.max(0L, row.pacePaise));
                }
            }

            if (!dailyPaceMap.containsKey(today.toString())) {
                var mergedRules = new LinkedHashMap<>(PayeeRule.fromDaily(daily));
                if (rules != null) mergedRules.putAll(rules);
                paceLedger = SpendingLedger.build(messages, daily, adjustments, mergedRules, null, null, true, zone, nowMs);
                long computedPace = WidgetStateRepository.computeDailyPacePaiseToRecord(daily, paceLedger, histories, today, zone);
                if (computedPace > 0L) {
                    var todayRow = new WorkbenchDatabase.DailyPaceRow();
                    todayRow.date = today.toString();
                    todayRow.pacePaise = computedPace;
                    db.spending().upsertDailyPace(todayRow);
                    dailyPaceMap.put(today.toString(), computedPace);
                }
            }
        } catch (Exception failure) { SafeLog.failure("WidgetStateLoader-site-88", failure);
            // Keep safe defaults so widgets degrade calmly rather than crashing.
            if (commitmentsSnap == null) {
                commitmentsSnap = CommitmentsRepository.peekBest(context);
                commitmentsFailed = true;
            }
        }

        var input = new WidgetStateRepository.WidgetInput(
            messages, daily, adjustments, rules, histories, pauseItems, dailyPaceMap,
            monthSpendPaise, monthCatTotals, chips, hidden, today, zone, nowMs,
            commitmentsSnap, commitmentsFailed
        );
        var states = WidgetStateRepository.buildAll(input, paceLedger);
        return new LoadedData(input, states, loadedStore, loadedFinanceData);
    }

    /** Fast dedicated loader for Balance After Commitments widget refreshes without computing all 15 widgets. */
    static WidgetStateRepository.BalanceAfterCommitmentsState loadPlanState(Context context, boolean forceRecompute) {
        boolean hidden = WidgetPrivacy.hideAmounts(context);
        ZoneId zone = ZoneId.systemDefault();
        CommitmentModels.CommitmentsSnapshot snap = CommitmentsRepository.getOrCompute(context, null, forceRecompute, zone);
        return WidgetStateRepository.buildCommitmentsState(snap, CommitmentsRepository.lastRefreshFailed(), hidden);
    }

    /** Called at day rollover (or midnight boundary) so W1 always judges past days against their own pace. */
    static void recordRolloverPaceSnapshots(Context context) {
        try {
            ZoneId zone = ZoneId.systemDefault();
            LocalDate today = LocalDate.now(zone);
            LocalDate yesterday = today.minusDays(1);
            var store = new WorkbenchStore(context);
            var state = store.readFinanceState();
            List<Ledger.Message> messages = state != null && state.data() != null && state.data().inbox() != null
                ? state.data().inbox().messages() : Collections.emptyList();
            DailyLedger daily = state != null && state.data() != null && state.data().daily() != null
                ? state.data().daily() : DailyLedger.EMPTY;
            FinanceAdjustments adjustments = state != null && state.data() != null && state.data().adjustments() != null
                ? state.data().adjustments() : FinanceAdjustments.EMPTY;
            var mergedRules = new LinkedHashMap<>(PayeeRule.fromDaily(daily));
            mergedRules.putAll(store.allPayeeRules());
            var histories = BankBalances.history(messages, zone, daily);
            var spending = SpendingLedger.build(messages, daily, adjustments, mergedRules, null, null, true, zone, System.currentTimeMillis());
            var db = WorkbenchDatabase.open(context);

            if (db.spending().dailyPace(yesterday.toString()) == null) {
                long yesterdayPace = WidgetStateRepository.computeDailyPacePaiseToRecord(daily, spending, histories, yesterday, zone);
                if (yesterdayPace > 0L) {
                    var row = new WorkbenchDatabase.DailyPaceRow();
                    row.date = yesterday.toString();
                    row.pacePaise = yesterdayPace;
                    db.spending().upsertDailyPace(row);
                }
            }
            long todayPace = WidgetStateRepository.computeDailyPacePaiseToRecord(daily, spending, histories, today, zone);
            if (todayPace > 0L) {
                var row = new WorkbenchDatabase.DailyPaceRow();
                row.date = today.toString();
                row.pacePaise = todayPace;
                db.spending().upsertDailyPace(row);
            }
        } catch (Exception failure) { SafeLog.failure("WidgetStateLoader-site-149", failure);}
    }
}
