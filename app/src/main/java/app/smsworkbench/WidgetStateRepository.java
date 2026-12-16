package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;
import app.smsworkbench.core.logging.SafeLog;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * Pure-Java widget domain state builder. Zero Android imports so it runs in JVM tests cleanly
 * and derives every money figure from the exact same canonical spend queries as the app.
 */
final class WidgetStateRepository {
    static final String MASKED = "••••";
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH);

    record PauseItemInput(String id, String name, long amountPaise, long createdAt, long remindAt, String status) {}

    record WidgetInput(
        List<Ledger.Message> messages,
        DailyLedger daily,
        FinanceAdjustments adjustments,
        Map<String, PayeeRule> payeeRules,
        List<BankBalances.History> histories,
        List<PauseItemInput> pauseItems,
        Map<String, Long> dailyPacePaiseByDate,
        Long canonicalMonthSpendPaise,
        Map<String, BigDecimal> canonicalMonthCategoryTotals,
        int[] cashChipRupees,
        boolean hideAmounts,
        LocalDate today,
        ZoneId zone,
        long nowMs,
        CommitmentModels.CommitmentsSnapshot commitmentsSnapshot,
        boolean commitmentsRefreshFailed
    ) {
        WidgetInput(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> payeeRules,
            List<BankBalances.History> histories,
            List<PauseItemInput> pauseItems,
            Map<String, Long> dailyPacePaiseByDate,
            Long canonicalMonthSpendPaise,
            Map<String, BigDecimal> canonicalMonthCategoryTotals,
            int[] cashChipRupees,
            boolean hideAmounts,
            LocalDate today,
            ZoneId zone,
            long nowMs
        ) {
            this(messages, daily, adjustments, payeeRules, histories, pauseItems, dailyPacePaiseByDate,
                canonicalMonthSpendPaise, canonicalMonthCategoryTotals, cashChipRupees, hideAmounts,
                today, zone, nowMs, null, false);
        }
    }

    enum PaceStatus { NORMAL, PAST_PACE, NEEDS_YOU, NOT_SET_UP }

    record PaceState(
        PaceStatus status,
        long leftTodayPaise,
        long dailyPacePaise,
        long spentTodayPaise,
        long overTodayPaise,
        long tomorrowPacePaise,
        int daysToPayday,
        int needsYouCount,
        String needsYouButtonLabel,
        String quickSubtitle,
        double progressRatio,
        boolean hidden
    ) {}

    record NeedsYouState(
        boolean hasItem,
        String kind,
        String title,
        String detail,
        String debitFingerprint,
        String creditFingerprint,
        long amountPaise,
        String primaryLabel,
        String secondaryLabel,
        boolean hidden
    ) {}

    record WaitingRow(String id, String name, long amountPaise, String countdownText) {}

    record WaitingListState(List<WaitingRow> rows, int totalWaitingCount, int extraCount, boolean hidden) {}

    record SavedByWaitingState(long savedPaise, int skippedCount, String sinceDateLabel, boolean hidden) {}

    record PlanState(
        boolean configured,
        long billsPaise,
        long freePaise,
        long savedPaise,
        long dailyPacePaise,
        int daysLeft,
        String paydayDateLabel,
        String nextBillSummary,
        boolean nextBillCovered,
        boolean hidden
    ) {}

    record ComingUpRow(String id, String title, String dateLabel, long amountPaise, boolean covered) {}

    record ComingUpState(boolean hasBills, List<ComingUpRow> bills, int hiddenMoreCount, boolean hidden) {}

    record CountdownState(boolean configured, int daysLeft, String paydayDateLabel, boolean hidden) {}

    record CategorySlice(String id, String name, long amountPaise, int colorIndex) {}

    record ThisMonthState(
        long totalPaise,
        String monthLabel,
        List<CategorySlice> topSlices,
        long otherPaise,
        boolean hidden
    ) {}

    record CategoryLimitState(
        String categoryId,
        String categoryName,
        boolean hasLimit,
        long spentPaise,
        long limitPaise,
        int daysLeftInMonth,
        boolean overLimit,
        boolean hidden
    ) {}

    record LabelSpendingState(int unlabelledGroupCount, boolean hidden) {}

    enum DayStreakKind { NO_SPEND, UNDER_PACE, OVER_PACE, TODAY, FUTURE }

    record WeekStreakDay(String dayLetter, String dateIso, DayStreakKind kind) {}

    record WeekStreakState(
        List<WeekStreakDay> days,
        int underPaceDays,
        boolean paceConfigured,
        boolean calmestWeek,
        boolean hidden
    ) {}

    record LogCashState(int[] chipRupees, long todayCashPaise, boolean hidden) {}

    record BalanceAfterCommitmentsState(
        boolean configured,
        boolean hasBankBalance,
        boolean staleData,
        boolean shortfall,
        String balanceSourceLabel,
        String reservationPeriodLabel,
        long availablePaise,
        long bankBalancePaise,
        long emiLoanPaise,
        long cardOutstandingPaise,
        long utilitiesPaise,
        long subscriptionsPaise,
        long updatedAtMs,
        boolean refreshFailed,
        boolean hidden
    ) {}

    record AllWidgetStates(
        PaceState pace,
        NeedsYouState needsYou,
        WaitingListState waitingList,
        SavedByWaitingState savedByWaiting,
        PlanState plan,
        ComingUpState comingUp,
        CountdownState countdown,
        ThisMonthState thisMonth,
        LabelSpendingState labelSpending,
        WeekStreakState weekStreak,
        LogCashState logCash,
        long generatedAtMs,
        BalanceAfterCommitmentsState commitments
    ) {
        AllWidgetStates(
            PaceState pace,
            NeedsYouState needsYou,
            WaitingListState waitingList,
            SavedByWaitingState savedByWaiting,
            PlanState plan,
            ComingUpState comingUp,
            CountdownState countdown,
            ThisMonthState thisMonth,
            LabelSpendingState labelSpending,
            WeekStreakState weekStreak,
            LogCashState logCash,
            long generatedAtMs
        ) {
            this(pace, needsYou, waitingList, savedByWaiting, plan, comingUp, countdown,
                thisMonth, labelSpending, weekStreak, logCash, generatedAtMs,
                new BalanceAfterCommitmentsState(
                    false, false, false, false, "Missing", "", 0L, 0L, 0L, 0L, 0L, 0L,
                    generatedAtMs, false, pace != null && pace.hidden()
                ));
        }
    }

    private WidgetStateRepository() {}

    static AllWidgetStates buildAll(WidgetInput input) {
        return buildAll(input, null);
    }

    static AllWidgetStates buildAll(WidgetInput input, SpendingLedger prepared) {
        Objects.requireNonNull(input, "input");
        DailyLedger daily = input.daily() == null ? DailyLedger.EMPTY : input.daily();
        FinanceAdjustments adjustments = input.adjustments() == null ? FinanceAdjustments.EMPTY : input.adjustments();
        List<Ledger.Message> messages = input.messages() == null ? Collections.emptyList() : input.messages();
        Map<String, PayeeRule> rules = new LinkedHashMap<>(PayeeRule.fromDaily(daily));
        if (input.payeeRules() != null) rules.putAll(input.payeeRules());

        ZoneId zone = input.zone() == null ? ZoneId.systemDefault() : input.zone();
        LocalDate today = input.today() == null ? LocalDate.now(zone) : input.today();
        long nowMs = input.nowMs();
        boolean hidden = input.hideAmounts();

        var spending = prepared != null ? prepared : SpendingLedger.build(messages, daily, adjustments, rules, null, null, true, zone, nowMs);
        List<BankBalances.History> histories = input.histories() != null
            ? input.histories()
            : BankBalances.history(messages, zone, daily);
        var paceSnap = PaydayPlan.pace(daily, spending, today, zone, histories, null);
        var pendingNeedsYou = NeedsYouResolver.resolveTransactionOnly(messages, daily, spending, today, zone, nowMs);
        int needsYouCount = NeedsYouResolver.countTransactionPrompts(daily, spending, today, zone, nowMs);
        var bills = DueReminder.all(messages, daily);

        PaceState pace = buildPace(daily, paceSnap, bills, pendingNeedsYou, needsYouCount, today, hidden);
        NeedsYouState needsYou = buildNeedsYou(pendingNeedsYou, hidden);
        List<PauseItemInput> pauseItems = input.pauseItems() == null ? Collections.emptyList() : input.pauseItems();
        WaitingListState waitingList = buildWaitingList(pauseItems, nowMs, hidden);
        SavedByWaitingState savedByWaiting = buildSavedByWaiting(pauseItems, zone, hidden);
        PlanState plan = buildPlan(daily, paceSnap, bills, today, hidden);
        ComingUpState comingUp = buildComingUp(daily, paceSnap, bills, today, hidden);
        CountdownState countdown = buildCountdown(daily, paceSnap, today, hidden);
        ThisMonthState thisMonth = buildThisMonth(daily, spending, input.canonicalMonthSpendPaise(), input.canonicalMonthCategoryTotals(), today, zone, hidden);
        LabelSpendingState labelSpending = buildLabelSpending(messages, daily, adjustments, hidden);
        WeekStreakState weekStreak = buildWeekStreak(spending, paceSnap, input.dailyPacePaiseByDate(), today, zone, hidden);
        LogCashState logCash = buildLogCash(spending, input.cashChipRupees(), today, zone, hidden);
        CommitmentModels.CommitmentsSnapshot commSnap = input.commitmentsSnapshot() != null
            ? input.commitmentsSnapshot()
            : CommitmentEngine.compute(messages, daily, adjustments, rules, histories,
                Collections.emptySet(), today, zone, nowMs);
        BalanceAfterCommitmentsState commitments = buildCommitmentsState(
            commSnap, input.commitmentsRefreshFailed(), hidden);

        return new AllWidgetStates(
            pace, needsYou, waitingList, savedByWaiting, plan, comingUp, countdown,
            thisMonth, labelSpending, weekStreak, logCash, nowMs, commitments
        );
    }

    static BalanceAfterCommitmentsState buildCommitmentsState(
            CommitmentModels.CommitmentsSnapshot snap,
            boolean refreshFailed,
            boolean hidden
    ) {
        if (snap == null) {
            return new BalanceAfterCommitmentsState(
                false, false, false, false, "Missing", "",
                0L, 0L, 0L, 0L, 0L, 0L, 0L, refreshFailed, hidden
            );
        }
        boolean configured = snap.hasBankBalance()
            || snap.totalCommitmentsPaise() > 0L
            || !snap.commitments().isEmpty()
            || !snap.cards().isEmpty();
        return new BalanceAfterCommitmentsState(
            configured,
            snap.hasBankBalance(),
            snap.staleData(),
            snap.shortfall(),
            snap.overallBalanceKind().label,
            snap.reservationPeriodLabel(),
            snap.availablePaise(),
            snap.bankBalancePaise(),
            snap.emiLoanPaise(),
            snap.cardOutstandingPaise(),
            snap.utilitiesPaise(),
            snap.subscriptionsPaise(),
            snap.updatedAtMs(),
            refreshFailed,
            hidden
        );
    }

    static CategoryLimitState buildCategoryLimit(WidgetInput input, String categoryId) {
        DailyLedger daily = input.daily() == null ? DailyLedger.EMPTY : input.daily();
        FinanceAdjustments adjustments = input.adjustments() == null ? FinanceAdjustments.EMPTY : input.adjustments();
        List<Ledger.Message> messages = input.messages() == null ? Collections.emptyList() : input.messages();
        Map<String, PayeeRule> rules = new LinkedHashMap<>(PayeeRule.fromDaily(daily));
        if (input.payeeRules() != null) rules.putAll(input.payeeRules());

        ZoneId zone = input.zone() == null ? ZoneId.systemDefault() : input.zone();
        LocalDate today = input.today() == null ? LocalDate.now(zone) : input.today();
        YearMonth month = YearMonth.from(today);
        String chosenId = resolveCategoryId(daily, categoryId);
        String catName = daily.displayName(chosenId);

        Map<String, BigDecimal> catTotals = input.canonicalMonthCategoryTotals();
        if (catTotals == null) {
            var spending = SpendingLedger.build(messages, daily, adjustments, rules, null, null, true, zone, input.nowMs());
            catTotals = spending.categoryTotals(month, zone);
        }

        long spentPaise = 0L;
        if (catTotals != null) {
            BigDecimal val = catTotals.get(chosenId);
            if (val != null) spentPaise = CategorySplit.paise(val);
        }
        long limitPaise = daily.budget(month, chosenId);
        boolean hasLimit = limitPaise > 0L;
        int daysLeftInMonth = Math.max(1, month.lengthOfMonth() - today.getDayOfMonth() + 1);
        return new CategoryLimitState(
            chosenId,
            catName,
            hasLimit,
            spentPaise,
            limitPaise,
            daysLeftInMonth,
            hasLimit && spentPaise > limitPaise,
            input.hideAmounts()
        );
    }

    private static String resolveCategoryId(DailyLedger daily, String categoryId) {
        if (categoryId != null && !categoryId.trim().isEmpty()) {
            return categoryId.trim();
        }
        for (String cat : daily.categories()) {
            if (daily.hasAnyBudget(cat)) return cat;
        }
        return "Food";
    }

    static long computeDailyPacePaiseToRecord(
            DailyLedger daily,
            SpendingLedger spending,
            List<BankBalances.History> histories,
            LocalDate day,
            ZoneId zone
    ) {
        var snap = PaydayPlan.pace(daily, spending, day, zone, histories == null ? Collections.emptyList() : histories, null);
        if (!snap.hasPayday()) return 0L;
        return Math.max(0L, CategorySplit.paise(snap.pace()));
    }

    static String formatCountdown(long remindAtMs, long nowMs) {
        long remaining = remindAtMs - nowMs;
        if (remaining <= 0L) return "Ready to decide";
        long minutes = remaining / 60_000L;
        if (minutes < 60L) return "Decide in <1 hour";
        long hours = (remaining + 3_599_999L) / 3_600_000L;
        if (hours <= 23L) return "Decide in " + hours + (hours == 1L ? " hour" : " hours");
        if (hours <= 48L) return "Decide tomorrow";
        long days = (hours + 23L) / 24L;
        return "Decide in " + days + " days";
    }

    static String formatMoney(long paise, boolean hidden) {
        if (hidden) return MASKED;
        return MoneyFormat.wholePaise(paise);
    }

    private static PaceState buildPace(
            DailyLedger daily,
            PaydayPlan.PaceSnapshot snap,
            List<DueReminder> bills,
            NeedsYouResolver.PendingItem needsYou,
            int needsYouCount,
            LocalDate today,
            boolean hidden
    ) {
        if (!snap.hasPayday()) {
            return new PaceState(PaceStatus.NOT_SET_UP, 0L, 0L, 0L, 0L, 0L, 0,
                needsYou != null ? Math.max(1, needsYouCount) : 0,
                "", "Takes about a minute", 0.0, hidden);
        }
        long pacePaise = Math.max(0L, CategorySplit.paise(snap.pace()));
        long spentTodayPaise = Math.max(0L, CategorySplit.paise(snap.spentToday()));
        long leftTodayPaise = CategorySplit.paise(snap.leftToday());
        long overTodayPaise = Math.max(0L, -leftTodayPaise);
        long freePaise = Math.max(0L, CategorySplit.paise(snap.freeMoney()));
        long tomorrowPacePaise = snap.daysLeft() > 1L
            ? Math.max(0L, freePaise / (snap.daysLeft() - 1L))
            : freePaise;
        double progressRatio = pacePaise <= 0L ? (spentTodayPaise > 0L ? 1.0 : 0.0)
            : Math.max(0.0, Math.min(1.0, (double) spentTodayPaise / (double) pacePaise));

        PaceStatus status;
        String nyLabel = "";
        int nyCount = needsYou != null ? Math.max(1, needsYouCount) : 0;
        if (overTodayPaise > 0L) {
            status = PaceStatus.PAST_PACE;
        } else if (nyCount > 0) {
            status = PaceStatus.NEEDS_YOU;
            nyLabel = nyCount == 1 ? "1 Payment Needs You" : nyCount + " Payments Need You";
        } else {
            status = PaceStatus.NORMAL;
        }
        String quickSubtitle = buildQuickSubtitle(daily, snap, bills, nyCount, pacePaise, today, hidden);
        return new PaceState(
            status,
            leftTodayPaise,
            pacePaise,
            spentTodayPaise,
            overTodayPaise,
            tomorrowPacePaise,
            (int) Math.max(0L, snap.daysLeft()),
            nyCount,
            nyLabel,
            quickSubtitle,
            progressRatio,
            hidden
        );
    }

    private static String buildQuickSubtitle(
            DailyLedger daily,
            PaydayPlan.PaceSnapshot snap,
            List<DueReminder> bills,
            int nyCount,
            long pacePaise,
            LocalDate today,
            boolean hidden
    ) {
        for (var b : bills) {
            if (b.closed(daily)) continue;
            LocalDate dueDay = b.at().toLocalDate();
            long inDays = dueDay.toEpochDay() - today.toEpochDay();
            if (inDays >= 0L && inDays <= 21L) {
                String amt = formatMoney(Math.max(0L, b.paise()), hidden);
                String when = inDays == 0L ? "today" : inDays == 1L ? "tomorrow" : "in " + inDays + " days";
                boolean reserved = daily.on("reserve", b.id())
                    || (snap.hasBalance() && CategorySplit.paise(snap.currentBalance()) >= b.paise());
                return b.label() + " " + amt + " " + when + (reserved ? " · set aside" : "");
            }
        }
        if (nyCount > 0) {
            return nyCount == 1 ? "1 payment needs you · Tap to check" : nyCount + " payments need you";
        }
        String paceText = formatMoney(pacePaise, hidden);
        long d = Math.max(1L, snap.daysLeft());
        return paceText + " a day · " + d + (d == 1L ? " day to payday" : " days to payday");
    }

    private static NeedsYouState buildNeedsYou(NeedsYouResolver.PendingItem item, boolean hidden) {
        if (item == null) {
            return new NeedsYouState(false, "", "", "", "", "", 0L, "", "", hidden);
        }
        long amountPaise = item.amount() == null ? 0L : CategorySplit.paise(item.amount());
        String cleanPayee = item.payeeName() == null || item.payeeName().trim().isEmpty()
            ? "Recent Payment" : item.payeeName().trim();
        if (item.kind() == NeedsYouResolver.Kind.SUGGESTED_TRANSFER) {
            String title = hidden ? "A payment needs you" : MoneyFormat.wholePaise(amountPaise) + " sent";
            String detail = hidden ? "Tap to review in Workbench" : cleanPayee + " · a transfer?";
            return new NeedsYouState(
                true, item.kind().name(), title, detail,
                item.fingerprint(), item.pairedCreditFingerprint() == null ? "" : item.pairedCreditFingerprint(),
                amountPaise, "Transfer", "Spending", hidden
            );
        }
        if (item.kind() == NeedsYouResolver.Kind.UNLABELED_LARGE) {
            String title = hidden ? "A payment needs you" : MoneyFormat.wholePaise(amountPaise) + " spent";
            String detail = hidden ? "Tap to review in Workbench" : cleanPayee + " · confirm spending?";
            return new NeedsYouState(
                true, item.kind().name(), title, detail,
                item.fingerprint(), "",
                amountPaise, "Not Spend", "Spending", hidden
            );
        }
        String title = hidden ? "A payment needs you" : MoneyFormat.wholePaise(amountPaise) + " spent";
        String detail = hidden ? "Tap to review in Workbench" : cleanPayee + " · larger than usual?";
        return new NeedsYouState(
            true, item.kind().name(), title, detail,
            item.fingerprint(), "",
            amountPaise, "Not Mine", "My Spend", hidden
        );
    }

    private static WaitingListState buildWaitingList(List<PauseItemInput> items, long nowMs, boolean hidden) {
        var waiting = new ArrayList<PauseItemInput>();
        for (var item : items) {
            if ("WAITING".equalsIgnoreCase(item.status())) waiting.add(item);
        }
        waiting.sort(Comparator.comparingLong(PauseItemInput::remindAt).thenComparingLong(PauseItemInput::createdAt));
        var rows = new ArrayList<WaitingRow>(Math.min(2, waiting.size()));
        for (int i = 0; i < Math.min(2, waiting.size()); i++) {
            var it = waiting.get(i);
            rows.add(new WaitingRow(it.id(), it.name(), it.amountPaise(), formatCountdown(it.remindAt(), nowMs)));
        }
        int total = waiting.size();
        return new WaitingListState(Collections.unmodifiableList(rows), total, Math.max(0, total - 2), hidden);
    }

    private static SavedByWaitingState buildSavedByWaiting(List<PauseItemInput> items, ZoneId zone, boolean hidden) {
        long sumPaise = 0L;
        int count = 0;
        long earliestMs = Long.MAX_VALUE;
        for (var item : items) {
            if ("SKIPPED".equalsIgnoreCase(item.status())) {
                sumPaise += Math.max(0L, item.amountPaise());
                count++;
                if (item.createdAt() > 0L && item.createdAt() < earliestMs) {
                    earliestMs = item.createdAt();
                }
            }
        }
        String sinceLabel = "";
        if (count > 0 && earliestMs < Long.MAX_VALUE) {
            LocalDate d = Instant.ofEpochMilli(earliestMs).atZone(zone).toLocalDate();
            sinceLabel = SHORT_DATE.format(d);
        }
        return new SavedByWaitingState(sumPaise, count, sinceLabel, hidden);
    }

    private static PlanState buildPlan(
            DailyLedger daily,
            PaydayPlan.PaceSnapshot snap,
            List<DueReminder> bills,
            LocalDate today,
            boolean hidden
    ) {
        long billsPaise = Math.max(0L, CategorySplit.paise(snap.reservedBills()));
        long freePaise = Math.max(0L, CategorySplit.paise(snap.freeMoney()));
        long savedPaise = Math.max(0L, CategorySplit.paise(snap.protectedSavings()));
        long pacePaise = Math.max(0L, CategorySplit.paise(snap.pace()));

        String paydayLabel = "";
        if (snap.hasPayday()) {
            LocalDate payday = null;
            try {
                String raw = daily.get("payday:date");
                if (!raw.isEmpty()) payday = LocalDate.parse(raw);
            } catch (Exception failure) { SafeLog.failure("WidgetStateRepository-site-545", failure);}
            paydayLabel = SHORT_DATE.format(payday != null ? payday : today.plusDays(snap.daysLeft()));
        }

        DueReminder nextBill = null;
        for (var b : bills) {
            if (!b.closed(daily) && !b.at().toLocalDate().isBefore(today)) {
                nextBill = b;
                break;
            }
        }
        String nextSummary = "";
        boolean covered = false;
        if (nextBill != null) {
            covered = daily.on("reserve", nextBill.id())
                || (snap.hasBalance() && CategorySplit.paise(snap.currentBalance()) >= nextBill.paise());
            nextSummary = (covered ? "✓ " : "") + nextBill.label()
                + (covered ? " set aside" : "") + " · " + SHORT_DATE.format(nextBill.at().toLocalDate());
        }
        return new PlanState(snap.hasPayday(), billsPaise, freePaise, savedPaise, pacePaise,
            (int) snap.daysLeft(), paydayLabel, nextSummary, covered, hidden);
    }

    private static ComingUpState buildComingUp(
            DailyLedger daily,
            PaydayPlan.PaceSnapshot snap,
            List<DueReminder> bills,
            LocalDate today,
            boolean hidden
    ) {
        LocalDate horizon = today.plusDays(21);
        long availablePaise = Math.max(0L, CategorySplit.paise(snap.currentBalance()));
        long runningTotal = 0L;
        var visible = new ArrayList<ComingUpRow>(3);
        int totalOpen = 0;
        for (var b : bills) {
            if (b.closed(daily)) continue;
            LocalDate dueDay = b.at().toLocalDate();
            if (dueDay.isBefore(today) || dueDay.isAfter(horizon)) continue;
            totalOpen++;
            runningTotal += Math.max(0L, b.paise());
            if (visible.size() < 3) {
                boolean covered = !snap.hasBalance() || runningTotal <= availablePaise;
                visible.add(new ComingUpRow(b.id(), b.label(), SHORT_DATE.format(dueDay), Math.max(0L, b.paise()), covered));
            }
        }
        return new ComingUpState(!visible.isEmpty(), Collections.unmodifiableList(visible), Math.max(0, totalOpen - 3), hidden);
    }

    private static CountdownState buildCountdown(DailyLedger daily, PaydayPlan.PaceSnapshot snap, LocalDate today, boolean hidden) {
        if (!snap.hasPayday()) {
            return new CountdownState(false, 0, "", hidden);
        }
        LocalDate payday = null;
        try {
            String raw = daily.get("payday:date");
            if (!raw.isEmpty()) payday = LocalDate.parse(raw);
        } catch (Exception failure) { SafeLog.failure("WidgetStateRepository-site-602", failure);}
        String label = payday != null ? SHORT_DATE.format(payday) : SHORT_DATE.format(today.plusDays(snap.daysLeft()));
        return new CountdownState(true, (int) Math.max(0L, snap.daysLeft()), label, hidden);
    }

    private static ThisMonthState buildThisMonth(
            DailyLedger daily,
            SpendingLedger spending,
            Long canonicalTotalPaise,
            Map<String, BigDecimal> canonicalCats,
            LocalDate today,
            ZoneId zone,
            boolean hidden
    ) {
        YearMonth month = YearMonth.from(today);
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long totalPaise = canonicalTotalPaise != null ? Math.max(0L, canonicalTotalPaise) : spending.spendBetween(start, end);
        Map<String, BigDecimal> cats = canonicalCats != null ? canonicalCats : spending.categoryTotals(month, zone);

        var sorted = new ArrayList<Map.Entry<String, Long>>();
        long summedCategories = 0L;
        for (var e : cats.entrySet()) {
            long p = CategorySplit.paise(e.getValue());
            if (p > 0L) {
                sorted.add(Map.entry(e.getKey(), p));
                summedCategories += p;
            }
        }
        if (totalPaise <= 0L && summedCategories > 0L) totalPaise = summedCategories;
        sorted.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));

        var top = new ArrayList<CategorySlice>(3);
        long other = 0L;
        for (int i = 0; i < sorted.size(); i++) {
            var e = sorted.get(i);
            if (i < 3) {
                top.add(new CategorySlice(e.getKey(), daily.displayName(e.getKey()), e.getValue(), i));
            } else {
                other += e.getValue();
            }
        }
        return new ThisMonthState(totalPaise, MONTH_NAME.format(today), Collections.unmodifiableList(top), other, hidden);
    }

    private static LabelSpendingState buildLabelSpending(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            boolean hidden
    ) {
        var batch = new ReviewBatch(messages, daily, adjustments);
        int groupCount = batch.groups(daily, adjustments).size();
        return new LabelSpendingState(groupCount, hidden);
    }

    private static WeekStreakState buildWeekStreak(
            SpendingLedger spending,
            PaydayPlan.PaceSnapshot snap,
            Map<String, Long> dailyPaceByDate,
            LocalDate today,
            ZoneId zone,
            boolean hidden
    ) {
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        long currentPacePaise = snap.hasPayday() ? Math.max(0L, CategorySplit.paise(snap.pace())) : 0L;
        var days = new ArrayList<WeekStreakDay>(7);
        int underCount = 0;
        boolean anyConfigured = snap.hasPayday() || (dailyPaceByDate != null && !dailyPaceByDate.isEmpty());
        for (int i = 0; i < 7; i++) {
            LocalDate d = monday.plusDays(i);
            String letter = d.getDayOfWeek().getDisplayName(TextStyle.NARROW, Locale.ENGLISH);
            String iso = d.toString();
            if (d.isAfter(today)) {
                days.add(new WeekStreakDay(letter, iso, DayStreakKind.FUTURE));
                continue;
            }
            long spentPaise = CategorySplit.paise(spending.spendRupeesOnDay(d, zone));
            Long recordedPace = dailyPaceByDate == null ? null : dailyPaceByDate.get(iso);
            long dayPace = recordedPace != null ? recordedPace : currentPacePaise;

            if (d.equals(today)) {
                days.add(new WeekStreakDay(letter, iso, DayStreakKind.TODAY));
                if (dayPace > 0L && spentPaise <= dayPace) {
                    underCount++;
                }
            } else if (spentPaise == 0L) {
                days.add(new WeekStreakDay(letter, iso, DayStreakKind.NO_SPEND));
                underCount++;
            } else if (dayPace > 0L && spentPaise <= dayPace) {
                days.add(new WeekStreakDay(letter, iso, DayStreakKind.UNDER_PACE));
                underCount++;
            } else if (dayPace > 0L) {
                days.add(new WeekStreakDay(letter, iso, DayStreakKind.OVER_PACE));
            } else {
                days.add(new WeekStreakDay(letter, iso, DayStreakKind.UNDER_PACE));
            }
        }
        return new WeekStreakState(Collections.unmodifiableList(days), underCount, anyConfigured, underCount >= 6, hidden);
    }

    private static LogCashState buildLogCash(
            SpendingLedger spending,
            int[] chips,
            LocalDate today,
            ZoneId zone,
            boolean hidden
    ) {
        int[] safeChips = (chips == null || chips.length != 3) ? new int[]{50, 100, 200} : chips.clone();
        long start = today.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long cashTodayPaise = 0L;
        for (var r : spending.allRows()) {
            long ts = r.message().date;
            if (ts >= start && ts < end && r.countsAsSpend(Long.MAX_VALUE) && "CASH".equalsIgnoreCase(r.methodName())) {
                cashTodayPaise += r.effectiveSpendPaise();
            }
        }
        return new LogCashState(safeChips, cashTodayPaise, hidden);
    }
}
