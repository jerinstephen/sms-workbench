package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Binds res/layout/screen_activity.xml matching Redesign Page 4 and Section 7.4 rules. */
final class ActivityScreenBinder {
    interface Callbacks {
        void onMonthSelected(YearMonth month);
        void onDateSelected(LocalDate day);
        void onFlowFilterChanged(String filter);
        void openBatchLabeling();
        void clearSearchAndMethod();
        void markSelectionNotSpend(List<Ledger.Message> chosen);
        void changeSelectionCategory(List<Ledger.Message> chosen);
        void cancelSelection();
        void toggleSelection(String fingerprint, boolean enterSelectMode);
        void resolveTransferPair(TransferDetector.Suggestion hold);
        void openPayment(Ledger.Message message, BigDecimal displayedAmount);
        void openConnectSms();
        void showMorePayments();
        void openSearchAll();
        void openOriginalMessages();
    }

    private static final DateTimeFormatter MONTH_LABEL = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DAY_HEADER = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter TIME_HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    private record DayRows(
        List<SpendingLedger.ResolvedRow> spends,
        List<SpendingLedger.ResolvedRow> others,
        List<TransferDetector.Suggestion> holds,
        BigDecimal spent
    ) {
        static final DayRows EMPTY = new DayRows(List.of(), List.of(), List.of(), BigDecimal.ZERO);

        long contentSignature() {
            long h = Objects.hash(spent);
            h = 31L * h + rowsSignature(spends);
            h = 31L * h + rowsSignature(others);
            h = 31L * h + holdsSignature(holds);
            return h;
        }
    }

    private record MonthRows(Map<LocalDate, DayRows> days, BigDecimal spent, int paymentCount) {
        static final MonthRows EMPTY = new MonthRows(Map.of(), BigDecimal.ZERO, 0);

        long contentSignature() {
            long h = Objects.hash(spent, paymentCount);
            if (days != null) {
                for (var entry : days.entrySet()) {
                    h = 31L * h + Objects.hashCode(entry.getKey());
                    h = 31L * h + (entry.getValue() == null ? 0L : entry.getValue().contentSignature());
                }
            }
            return h;
        }
    }

    private static long rowsSignature(List<SpendingLedger.ResolvedRow> rows) {
        if (rows == null || rows.isEmpty()) return 0L;
        long h = 1L;
        for (var r : rows) {
            h = 31L * h + Objects.hash(
                r.message() == null ? "" : r.message().fingerprint(),
                r.flowType(), r.flowTypeSource(), r.pairedTransactionId(), r.heldUntilMs(),
                r.effectiveSpendPaise(), r.categoryPaise(), r.category(), r.categorySource(),
                r.confidence(), r.merchantKey(), r.merchantDisplay(), r.creditCard(),
                r.methodName(), r.bank(), r.accountSuffix(), r.note(), r.tripTag()
            );
        }
        return h;
    }

    private static long holdsSignature(List<TransferDetector.Suggestion> holds) {
        if (holds == null || holds.isEmpty()) return 0L;
        long h = 1L;
        for (var s : holds) {
            h = 31L * h + Objects.hash(
                s.debit() == null ? "" : s.debit().fingerprint(),
                s.credit() == null ? "" : s.credit().fingerprint(),
                s.reason(),
                s.heldUntilMs()
            );
        }
        return h;
    }

    record Prepared(Map<YearMonth, MonthRows> months, Set<YearMonth> knownMonths, ReviewBatch reviewBatch, long computedAt) {
        Prepared(Map<YearMonth, MonthRows> months, ReviewBatch reviewBatch, long computedAt) {
            this(months, months == null ? Set.of() : months.keySet(), reviewBatch, computedAt);
        }

        long monthSignature(YearMonth m) {
            if (months == null || m == null) return 0L;
            var mr = months.get(m);
            return mr == null ? 0L : mr.contentSignature();
        }

        BigDecimal monthSpent(YearMonth m) {
            if (months == null || m == null) return BigDecimal.ZERO;
            var mr = months.get(m);
            return mr == null ? BigDecimal.ZERO : mr.spent();
        }

        int monthPaymentCount(YearMonth m) {
            if (months == null || m == null) return 0;
            var mr = months.get(m);
            return mr == null ? 0 : mr.paymentCount();
        }

        long contentSignature() {
            long monthsSig = 1L;
            if (months != null) {
                for (var entry : months.entrySet()) {
                    monthsSig = 31L * monthsSig + Objects.hashCode(entry.getKey());
                    monthsSig = 31L * monthsSig + (entry.getValue() == null ? 0L : entry.getValue().contentSignature());
                }
            }
            return Objects.hash(monthsSig, knownMonths, reviewBatch == null ? 0 : reviewBatch.pending.size());
        }
    }


    private ActivityScreenBinder() {}

    /** Computes Activity rows and pending review groups off the main thread. */
    static Prepared prepare(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            ZoneId zone,
            long nowMs
    ) {
        return prepare(messages, daily, adjustments, rules, null, zone, nowMs);
    }

    static Prepared prepare(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            SpendingLedger prebuiltSpending,
            ZoneId zone,
            long nowMs
    ) {
        return prepareScoped(messages, null, null, daily, adjustments, rules, prebuiltSpending, zone, nowMs);
    }

    static Prepared prepareForMonth(
            List<Ledger.Message> rangeMessages,
            YearMonth targetMonth,
            Set<YearMonth> knownMonths,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            ZoneId zone,
            long nowMs
    ) {
        return prepareScoped(rangeMessages, targetMonth, knownMonths, daily, adjustments, rules, null, zone, nowMs);
    }

    private static Prepared prepareScoped(
            List<Ledger.Message> messages,
            YearMonth targetMonth,
            Set<YearMonth> knownMonths,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            SpendingLedger prebuiltSpending,
            ZoneId zone,
            long nowMs
    ) {
        var financial = ParsedSmsIndex.filterFinancial(messages);
        var effectiveRules = rules != null ? rules : PayeeRule.fromDaily(daily);
        var spending = prebuiltSpending != null && (!prebuiltSpending.allRows().isEmpty() || financial.isEmpty())
            ? prebuiltSpending
            : SpendingLedger.build(financial, daily, adjustments, effectiveRules, null, null, true, zone, nowMs);
        var reviewRows = targetMonth == null ? financial : new ArrayList<Ledger.Message>();
        if (targetMonth != null) {
            for (var m : financial) {
                if (YearMonth.from(dayOf(m, zone)).equals(targetMonth)) reviewRows.add(m);
            }
        }
        var batch = new ReviewBatch(reviewRows, daily, adjustments);
        var holds = new HashMap<LocalDate, List<TransferDetector.Suggestion>>();
        var heldDebits = new HashSet<String>();
        var heldCredits = new HashMap<YearMonth, Set<String>>();
        for (var hold : spending.activeSuggestions()) {
            var date = dayOf(hold.debit(), zone);
            holds.computeIfAbsent(date, key -> new ArrayList<>()).add(hold);
            heldDebits.add(hold.debit().fingerprint());
            if (hold.credit() != null) heldCredits.computeIfAbsent(YearMonth.from(date), key -> new HashSet<>())
                .add(hold.credit().fingerprint());
        }

        var spends = new HashMap<LocalDate, List<SpendingLedger.ResolvedRow>>();
        var others = new HashMap<LocalDate, List<SpendingLedger.ResolvedRow>>();
        var dates = new HashMap<YearMonth, Set<LocalDate>>();
        holds.keySet().forEach(day -> {
            var ym = YearMonth.from(day);
            if (targetMonth == null || targetMonth.equals(ym)) {
                dates.computeIfAbsent(ym, key -> new HashSet<>()).add(day);
            }
        });
        for (var row : spending.allRows()) {
            var message = row.message();
            var day = dayOf(message, zone);
            var month = YearMonth.from(day);
            if (targetMonth != null && !targetMonth.equals(month)) continue;
            dates.computeIfAbsent(month, key -> new HashSet<>()).add(day);
            if (message.transaction() == null || message.transaction().kind == FinanceSms.Kind.BILL
                    || (adjustments != null && adjustments.duplicates().contains(message.fingerprint()))) continue;
            if (row.countsAsSpend(nowMs)) {
                spends.computeIfAbsent(day, key -> new ArrayList<>()).add(row);
            } else if (!heldDebits.contains(message.fingerprint())
                    && !heldCredits.getOrDefault(month, Set.of()).contains(message.fingerprint())) {
                others.computeIfAbsent(day, key -> new ArrayList<>()).add(row);
            }
        }

        var months = new HashMap<YearMonth, MonthRows>();
        for (var entry : dates.entrySet()) {
            var days = new HashMap<LocalDate, DayRows>();
            BigDecimal total = BigDecimal.ZERO;
            int count = 0;
            Comparator<SpendingLedger.ResolvedRow> byEffectiveDesc =
                (a, b) -> Long.compare(Trip.effectiveMs(b.message(), zone), Trip.effectiveMs(a.message(), zone));
            for (var day : entry.getValue()) {
                var daySpendsList = new ArrayList<>(spends.getOrDefault(day, List.of()));
                daySpendsList.sort(byEffectiveDesc);
                var dayOthersList = new ArrayList<>(others.getOrDefault(day, List.of()));
                dayOthersList.sort(byEffectiveDesc);
                BigDecimal spent = daySpendsList.stream()
                    .map(row -> CategorySplit.rupees(row.effectiveSpendPaise())).reduce(BigDecimal.ZERO, BigDecimal::add);
                days.put(day, new DayRows(List.copyOf(daySpendsList), List.copyOf(dayOthersList),
                    List.copyOf(holds.getOrDefault(day, List.of())), spent));
                total = total.add(spent);
                count += daySpendsList.size();
            }
            months.put(entry.getKey(), new MonthRows(Map.copyOf(days), total, count));
        }
        Set<YearMonth> safeKnown = knownMonths == null ? Set.copyOf(months.keySet()) : Set.copyOf(knownMonths);
        return new Prepared(Map.copyOf(months), safeKnown, batch, nowMs);
    }

    private static LocalDate dayOf(Ledger.Message message, ZoneId zone) {
        return Trip.effectiveInstant(message, zone).atZone(zone).toLocalDate();
    }

    static View inflateAndBind(
            MainActivity activity,
            LinearLayout container,
            ThemeTokens theme,
            YearMonth month,
            ZoneId zone,
            boolean archiveReady,
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            String dailySearch,
            String dailyMethod,
            String dailyFlowFilter,
            boolean oldestFirst,
            boolean selecting,
            Set<String> selectedFingerprints,
            Callbacks cb
    ) {
        return inflateAndBind(
            activity, container, theme, month, zone, archiveReady, messages, daily, adjustments, rules,
            dailySearch, dailyMethod, dailyFlowFilter, oldestFirst, selecting, selectedFingerprints, null, null, 25, cb
        );
    }

    static View inflateAndBind(
            MainActivity activity,
            LinearLayout container,
            ThemeTokens theme,
            YearMonth month,
            ZoneId zone,
            boolean archiveReady,
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            String dailySearch,
            String dailyMethod,
            String dailyFlowFilter,
            boolean oldestFirst,
            boolean selecting,
            Set<String> selectedFingerprints,
            Prepared prepared,
            LocalDate selectedDay,
            int rowLimit,
            Callbacks cb
    ) {
        View root = LayoutInflater.from(activity).inflate(R.layout.screen_activity, container, false);
        LinearLayout monthBtn = root.findViewById(R.id.activity_month_btn);
        ImageView monthChev = root.findViewById(R.id.activity_month_chev);
        MoneyTextView monthSummary = root.findViewById(R.id.activity_month_summary);
        LinearLayout chipRow = root.findViewById(R.id.activity_filter_chips);
        WorkbenchCardView batchCard = root.findViewById(R.id.activity_batch_card);
        View batchDot = root.findViewById(R.id.activity_batch_dot);
        TextView batchText = root.findViewById(R.id.activity_batch_text);
        ImageView batchChev = root.findViewById(R.id.activity_batch_chev);
        TextView activeFilterView = root.findViewById(R.id.activity_active_filter);
        WorkbenchCardView selCard = root.findViewById(R.id.activity_selection_card);
        TextView selTitle = root.findViewById(R.id.activity_selection_title);
        LinearLayout selActions = root.findViewById(R.id.activity_selection_actions);
        LinearLayout daysContainer = root.findViewById(R.id.activity_days_container);
        TextView monthText = root.findViewById(R.id.activity_month_text);
        WorkbenchChipView dateButton = root.findViewById(R.id.activity_date_button);
        View toolsScroll = root.findViewById(R.id.activity_tools_scroll);
        WorkbenchChipView searchAllChip = root.findViewById(R.id.activity_search_all_chip);
        WorkbenchChipView originalSmsChip = root.findViewById(R.id.activity_original_sms_chip);

        monthChev.setColorFilter(theme.muted());
        monthText.setTextColor(theme.ink());
        monthSummary.setTextColor(theme.muted());
        batchCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        batchDot.setBackground(ThemeAttrs.rounded(activity, theme.accent(), 99, 0));
        batchChev.setColorFilter(theme.muted());

        if (prepared == null && (!archiveReady || !messages.isEmpty())) {
            toolsScroll.setVisibility(View.GONE);
            var load = new WorkbenchCardView(activity);
            load.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            load.setContentDescription("Loading Activity");
            ThemeAttrs.addSkeletonBar(activity, load, theme, 130, 14, 14);
            ThemeAttrs.addSkeletonBar(activity, load, theme, -1, 44, 10);
            ThemeAttrs.addSkeletonBar(activity, load, theme, -1, 44, 10);
            ThemeAttrs.addSkeletonBar(activity, load, theme, 200, 44, 0);
            daysContainer.addView(load);
            return root;
        }

        long nowMs = System.currentTimeMillis();
        Prepared active = prepared != null ? prepared : prepare(messages, daily, adjustments, rules, zone, nowMs);
        var monthRows = active.months().getOrDefault(month, MonthRows.EMPTY);
        monthText.setText(month.format(MONTH_LABEL));
        var pickerMonths = new HashSet<YearMonth>(active.months().keySet());
        pickerMonths.addAll(active.knownMonths());
        monthBtn.setOnClickListener(v -> showMonthPicker(activity, month, zone, pickerMonths, cb));
        dateButton.setVisibility(View.VISIBLE);
        dateButton.setText(selectedDay == null ? activity.getString(R.string.activity_choose_date)
            : selectedDay.format(DateTimeFormatter.ofPattern("d MMM yyyy")));
        dateButton.setChipState(selectedDay == null ? WorkbenchChipView.State.NORMAL : WorkbenchChipView.State.ACTIVE, theme);
        dateButton.setOnClickListener(v -> showDatePicker(activity, month, zone, selectedDay, cb));
        monthSummary.setText(MoneyFormat.whole(monthRows.spent()) + " Out · " + monthRows.paymentCount()
            + (monthRows.paymentCount() == 1 ? " Payment" : " Payments"));

        // Filter chips: All | Spending | Money In | Transfers
        int chipGap = ThemeAttrs.dp(activity, 8);
        for (String opt : new String[]{"All", "Spending", "Money In", "Transfers"}) {
            var chip = new WorkbenchChipView(activity);
            chip.setText(opt);
            chip.setChipState(opt.equals(dailyFlowFilter) ? WorkbenchChipView.State.ACTIVE : WorkbenchChipView.State.NORMAL, theme);
            chip.setOnClickListener(v -> cb.onFlowFilterChanged(opt));
            var lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(chipGap);
            chipRow.addView(chip, lp);
        }

        // Batch label strip when uncategorized groups > 0
        if ("All".equals(dailyFlowFilter) || "Spending".equals(dailyFlowFilter)) {
            var batch = active.reviewBatch();
            if (!batch.pending.isEmpty()) {
                int groupCount = batch.pending.size();
                batchCard.setVisibility(View.VISIBLE);
                batchText.setText("Label in Batches · " + groupCount + (groupCount == 1 ? " Group" : " Groups") + ", Biggest First");
                batchCard.setOnClickListener(v -> cb.openBatchLabeling());
            }
        }

        // Active search/method indicator
        boolean hasSearchOrMethod = !dailySearch.isEmpty() || !"All methods".equals(dailyMethod) || oldestFirst;
        if (hasSearchOrMethod) {
            var sb = new StringJoiner(" · ");
            if (!dailySearch.isEmpty()) sb.add("\"" + dailySearch + "\"");
            if (!"All methods".equals(dailyMethod)) sb.add(dailyMethod);
            if (oldestFirst) sb.add("Oldest First");
            activeFilterView.setText("Filtered: " + sb + " (Tap to Clear)");
            activeFilterView.setVisibility(View.VISIBLE);
            activeFilterView.setOnClickListener(v -> cb.clearSearchAndMethod());
        }

        // Multi-select bar
        if (selecting) {
            selCard.setVariant(WorkbenchCardView.VARIANT_RAISED, theme);
            selCard.setVisibility(View.VISIBLE);
            selTitle.setText(selectedFingerprints.size() + " Selected");
            var chosen = new ArrayList<Ledger.Message>();
            for (var m : messages) if (selectedFingerprints.contains(m.fingerprint())) chosen.add(m);
            addSelectChip(activity, selActions, "Not a Spend", theme, () -> cb.markSelectionNotSpend(chosen));
            addSelectChip(activity, selActions, "Change Category", theme, () -> cb.changeSelectionCategory(chosen));
            addSelectChip(activity, selActions, "Cancel", theme, cb::cancelSelection);
        }

        // Day loop
        LocalDate today = LocalDate.now(zone);
        int maxDay = month.equals(YearMonth.from(today)) ? today.getDayOfMonth() : month.lengthOfMonth();
        String query = dailySearch.toLowerCase(Locale.ROOT);
        boolean anyShown = false;
        int rowsShown = 0;
        boolean hasMore = false;

        int dayCount = selectedDay == null ? maxDay : 1;
        for (int off = 0; off < dayCount && !hasMore; off++) {
            int dayNum = selectedDay != null ? selectedDay.getDayOfMonth() : oldestFirst ? off + 1 : maxDay - off;
            LocalDate day = month.atDay(dayNum);

            var dayRows = monthRows.days().getOrDefault(day, DayRows.EMPTY);
            var daySpends = filterRows(dayRows.spends(), activity, query, dailyMethod, dailyFlowFilter, true);
            var dayOthers = filterRows(dayRows.others(), activity, query, dailyMethod, dailyFlowFilter, false);
            var dayHolds = ("All".equals(dailyFlowFilter) || "Transfers".equals(dailyFlowFilter)) && dailySearch.isEmpty() && "All methods".equals(dailyMethod)
                ? dayRows.holds()
                : Collections.<TransferDetector.Suggestion>emptyList();

            boolean hasContent = !daySpends.isEmpty() || !dayOthers.isEmpty() || !dayHolds.isEmpty();
            boolean showQuietDay = !hasContent && dailySearch.isEmpty() && "All methods".equals(dailyMethod)
                && "All".equals(dailyFlowFilter) && monthRows.paymentCount() > 0;
            if (!hasContent && !showQuietDay) continue;
            if (hasContent && rowsShown == rowLimit) {
                hasMore = true;
                break;
            }

            anyShown = true;
            // Day Header Row
            var headerRow = new LinearLayout(activity);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            headerRow.setPadding(0, ThemeAttrs.dp(activity, 14), 0, ThemeAttrs.dp(activity, 6));
            var dayLbl = new SectionLabelView(activity);
            dayLbl.setText(DAY_HEADER.format(day));
            headerRow.addView(dayLbl, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            BigDecimal spentForDay = dayRows.spent();
            var dayRight = new MoneyTextView(activity);
            if (spentForDay.signum() == 0) {
                dayRight.setText("✓ No Spending");
                dayRight.setTextColor(theme.income());
                dayRight.setTextSize(13);
            } else {
                dayRight.setText(MoneyFormat.whole(spentForDay) + " Spent");
                dayRight.setTextColor(theme.muted());
                dayRight.setTextSize(13);
                dayRight.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            }
            headerRow.addView(dayRight);
            daysContainer.addView(headerRow);

            for (var hold : dayHolds) {
                if (rowsShown == rowLimit) {
                    hasMore = true;
                    break;
                }
                addTransferCard(activity, daysContainer, hold, zone, theme, cb);
                rowsShown++;
            }

            if (!hasMore) {
                var combined = mergeSortedDesc(daySpends, dayOthers, zone);
                for (var row : combined) {
                    if (rowsShown == rowLimit) {
                        hasMore = true;
                        break;
                    }
                    addTransactionRow(activity, daysContainer, row, zone, nowMs, theme, selecting, selectedFingerprints, cb);
                    rowsShown++;
                }
            }
        }

        if (hasMore) {
            var more = new WorkbenchChipView(activity);
            more.setText(R.string.activity_show_more_payments);
            more.setChipState(WorkbenchChipView.State.NORMAL, theme);
            more.setOnClickListener(v -> cb.showMorePayments());
            daysContainer.addView(more);
        }

        if (!anyShown) {
            boolean connected = activity.hasActivityInbox() || !active.months().isEmpty();
            var empty = new WorkbenchCardView(activity);
            empty.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            var t = new TextView(activity);
            if (selectedDay != null && connected) t.setText(R.string.activity_no_payments_on_date);
            else t.setText(!connected ? "No Bank SMS Connected Yet" : "No Matching Payments This Month");
            t.setTextSize(16);
            t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            t.setTextColor(theme.ink());
            empty.addView(t);
            if (!connected) {
                var btn = new WorkbenchPrimaryButton(activity);
                btn.setText("Connect SMS");
                btn.setOnClickListener(v -> cb.openConnectSms());
                empty.addView(btn);
            } else if (!dailySearch.isEmpty() || !"All methods".equals(dailyMethod) || !"All".equals(dailyFlowFilter)) {
                var btn = new WorkbenchChipView(activity);
                btn.setText("Reset Filters");
                btn.setOnClickListener(v -> {
                    cb.onFlowFilterChanged("All");
                    cb.clearSearchAndMethod();
                });
                empty.addView(btn);
            }
            daysContainer.addView(empty);
        }

        toolsScroll.setVisibility(View.VISIBLE);
        searchAllChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        searchAllChip.setOnClickListener(v -> cb.openSearchAll());
        originalSmsChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        originalSmsChip.setOnClickListener(v -> cb.openOriginalMessages());

        return root;
    }

    private static List<SpendingLedger.ResolvedRow> mergeSortedDesc(
            List<SpendingLedger.ResolvedRow> first,
            List<SpendingLedger.ResolvedRow> second,
            ZoneId zone
    ) {
        if (first.isEmpty()) return second;
        if (second.isEmpty()) return first;
        var out = new ArrayList<SpendingLedger.ResolvedRow>(first.size() + second.size());
        int i = 0;
        int j = 0;
        while (i < first.size() && j < second.size()) {
            var a = first.get(i);
            var b = second.get(j);
            if (Trip.effectiveMs(a.message(), zone) >= Trip.effectiveMs(b.message(), zone)) {
                out.add(a);
                i++;
            } else {
                out.add(b);
                j++;
            }
        }
        while (i < first.size()) out.add(first.get(i++));
        while (j < second.size()) out.add(second.get(j++));
        return out;
    }

    private static List<SpendingLedger.ResolvedRow> filterRows(
            List<SpendingLedger.ResolvedRow> source,
            MainActivity activity,
            String query,
            String dailyMethod,
            String flowFilter,
            boolean isSpendBucket
    ) {
        if (source.isEmpty()) return Collections.emptyList();
        var out = new ArrayList<SpendingLedger.ResolvedRow>();
        for (var r : source) {
            FlowType ft = r.flowType();
            if ("Spending".equals(flowFilter) && (!isSpendBucket || ft != FlowType.SPEND)) continue;
            if ("Money In".equals(flowFilter) && ft != FlowType.INCOME) continue;
            if ("Transfers".equals(flowFilter) && (ft != FlowType.TRANSFER && ft != FlowType.EXCLUDED && ft != FlowType.NOT_ME)) continue;
            var msg = r.message();
            if (!"All methods".equals(dailyMethod) && !dailyMethod.equals(activity.paymentMethod(msg))) continue;
            if (!query.isEmpty()) {
                String hay = (msg.body + " " + Objects.toString(r.merchantDisplay(), "") + " " + Objects.toString(r.category(), "")).toLowerCase(Locale.ROOT);
                if (!hay.contains(query)) continue;
            }
            out.add(r);
        }
        return out;
    }

    private static void addTransferCard(
            MainActivity activity,
            LinearLayout parent,
            TransferDetector.Suggestion hold,
            ZoneId zone,
            ThemeTokens theme,
            Callbacks cb
    ) {
        var card = new WorkbenchCardView(activity);
        card.setVariant(WorkbenchCardView.VARIANT_ATTENTION, theme);
        var lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, ThemeAttrs.dp(activity, 4), 0, ThemeAttrs.dp(activity, 10));
        parent.addView(card, lp);

        var top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        var icon = new ImageView(activity);
        icon.setImageResource(R.drawable.ic_transfer);
        icon.setColorFilter(theme.attention());
        var iconLp = new LinearLayout.LayoutParams(ThemeAttrs.dp(activity, 18), ThemeAttrs.dp(activity, 18));
        iconLp.setMarginEnd(ThemeAttrs.dp(activity, 8));
        top.addView(icon, iconLp);
        var hdr = new SectionLabelView(activity);
        hdr.setText("Looks Like a Transfer");
        hdr.setTextColor(theme.attention());
        top.addView(hdr);
        card.addView(top);

        BigDecimal amt = hold.debit().transaction() == null ? BigDecimal.ZERO : hold.debit().transaction().amount;
        var dParty = TransactionParties.from(hold.debit(), false);
        String dName = dParty.to().isEmpty() ? dParty.toLabel() : dParty.to();
        String dTime = TIME_HM.format(Trip.effectiveInstant(hold.debit(), zone).atZone(zone));
        addTransferSubRow(activity, card, dName.isEmpty() ? "D" : dName.substring(0, 1).toUpperCase(Locale.ROOT),
            dName, activity.paymentMethod(hold.debit()) + " · " + dTime + " · Sent", "−" + MoneyFormat.whole(amt), theme.ink(), theme);

        if (hold.credit() != null) {
            var cParty = TransactionParties.from(hold.credit(), true);
            String cAcct = BankBalances.accountLabel(hold.credit());
            if (cAcct.isEmpty()) cAcct = cParty.fromLabel();
            addTransferSubRow(activity, card, "₹", "Credit Received",
                cAcct + " · " + hold.reason().replace(MoneyFormat.compact(amt) + " also came in ", ""),
                "+" + MoneyFormat.whole(amt), theme.income(), theme);
        } else {
            var reason = new TextView(activity);
            reason.setText(hold.reason());
            reason.setTextSize(13);
            reason.setTextColor(theme.muted());
            reason.setPadding(0, ThemeAttrs.dp(activity, 4), 0, ThemeAttrs.dp(activity, 8));
            card.addView(reason);
        }

        var btn = new WorkbenchPrimaryButton(activity);
        btn.setText("Mark as Transfer, Not Spending");
        btn.setVariant(WorkbenchPrimaryButton.Variant.ATTENTION, theme);
        btn.setOnClickListener(v -> cb.resolveTransferPair(hold));
        var btnLp = new LinearLayout.LayoutParams(-1, -2);
        btnLp.topMargin = ThemeAttrs.dp(activity, 8);
        card.addView(btn, btnLp);
    }

    private static void addTransferSubRow(
            MainActivity activity,
            LinearLayout card,
            String badgeText,
            String title,
            String subtitle,
            String amountStr,
            int amountColor,
            ThemeTokens theme
    ) {
        var row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, ThemeAttrs.dp(activity, 10), 0, ThemeAttrs.dp(activity, 4));
        card.addView(row);

        var badge = new TextView(activity);
        badge.setText(badgeText);
        badge.setGravity(Gravity.CENTER);
        badge.setTextSize(14);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(badgeText.equals("₹") ? theme.income() : theme.muted());
        badge.setBackground(ThemeAttrs.rounded(activity, theme.chip(), 99, 0));
        int sz = ThemeAttrs.dp(activity, 36);
        var bLp = new LinearLayout.LayoutParams(sz, sz);
        bLp.setMarginEnd(ThemeAttrs.dp(activity, 12));
        row.addView(badge, bLp);

        var mid = new LinearLayout(activity);
        mid.setOrientation(LinearLayout.VERTICAL);
        var t = new TextView(activity);
        t.setText(title);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(theme.ink());
        mid.addView(t);
        var s = new TextView(activity);
        s.setText(subtitle);
        s.setTextSize(12);
        s.setTextColor(theme.muted());
        mid.addView(s);
        row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));

        var val = new MoneyTextView(activity);
        val.setText(amountStr);
        val.setTextSize(16);
        val.setTextColor(amountColor);
        row.addView(val);
    }

    private static void addTransactionRow(
            MainActivity activity,
            LinearLayout parent,
            SpendingLedger.ResolvedRow r,
            ZoneId zone,
            long nowMs,
            ThemeTokens theme,
            boolean selecting,
            Set<String> selectedFps,
            Callbacks cb
    ) {
        var msg = r.message();
        String fp = msg.fingerprint();
        boolean isSelected = selecting && selectedFps.contains(fp);
        var tx = msg.transaction();
        boolean credit = tx.kind == FinanceSms.Kind.CREDIT || tx.kind == FinanceSms.Kind.REFUND;
        var parties = TransactionParties.from(msg, credit);

        var row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ThemeAttrs.dp(activity, 56));
        row.setPadding(ThemeAttrs.dp(activity, 4), ThemeAttrs.dp(activity, 8), ThemeAttrs.dp(activity, 4), ThemeAttrs.dp(activity, 8));
        if (isSelected) row.setBackground(ThemeAttrs.rounded(activity, theme.tint(), 16, theme.accent()));
        row.setFocusable(true);
        parent.addView(row);

        String title = r.merchantDisplay() != null && !r.merchantDisplay().isEmpty()
            ? r.merchantDisplay()
            : (credit ? parties.fromLabel() : parties.toLabel());
        String catLabel = r.category() == null || r.category().isEmpty() ? Ledger.category(msg) : r.category();
        String subtitle = switch (r.flowType()) {
            case TRANSFER -> "Transfer · Not Spending";
            case EXCLUDED -> "Excluded · Not Spending";
            case NOT_ME -> "Flagged as Not Me";
            case INCOME -> "Money In · " + activity.paymentMethod(msg);
            case SPEND -> catLabel + " · " + TIME_HM.format(Trip.effectiveInstant(msg, zone).atZone(zone));
        };

        var badge = new TextView(activity);
        String badgeChar = isSelected ? "✓" : ("Subscriptions".equals(catLabel) ? "↻"
            : title.isEmpty() ? "•" : title.substring(0, 1).toUpperCase(Locale.ROOT));
        badge.setText(badgeChar);
        badge.setGravity(Gravity.CENTER);
        badge.setTextSize(15);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(isSelected ? theme.textOnAccent() : theme.ink());
        badge.setBackground(ThemeAttrs.rounded(activity, isSelected ? theme.accentSurface() : theme.surfaceRaised(), 99, 0));
        int sz = ThemeAttrs.dp(activity, 40);
        var bLp = new LinearLayout.LayoutParams(sz, sz);
        bLp.setMarginEnd(ThemeAttrs.dp(activity, 12));
        row.addView(badge, bLp);

        var mid = new LinearLayout(activity);
        mid.setOrientation(LinearLayout.VERTICAL);
        var tvTitle = new TextView(activity);
        tvTitle.setText(title);
        tvTitle.setTextSize(15);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(theme.ink());
        tvTitle.setMaxLines(1);
        mid.addView(tvTitle);
        var tvSub = new TextView(activity);
        tvSub.setText(subtitle);
        tvSub.setTextSize(13);
        tvSub.setTextColor(theme.muted());
        tvSub.setMaxLines(1);
        mid.addView(tvSub);
        row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));

        BigDecimal shownAmt = r.countsAsSpend(nowMs)
            ? CategorySplit.rupees(r.effectiveSpendPaise())
            : tx.amount;
        var val = new MoneyTextView(activity);
        val.setText((credit ? "+" : "−") + MoneyFormat.compact(shownAmt));
        val.setTextSize(16);
        int valColor = r.flowType() == FlowType.INCOME ? theme.income()
            : r.flowType() == FlowType.SPEND ? theme.ink() : theme.muted();
        val.setTextColor(valColor);
        val.setPadding(ThemeAttrs.dp(activity, 10), 0, 0, 0);
        row.addView(val);

        row.setOnLongClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            cb.toggleSelection(fp, true);
            return true;
        });
        row.setOnClickListener(v -> {
            if (selecting) cb.toggleSelection(fp, false);
            else cb.openPayment(msg, shownAmt);
        });
    }

    private static void addSelectChip(MainActivity activity, LinearLayout row, String label, ThemeTokens theme, Runnable click) {
        var chip = new WorkbenchChipView(activity);
        chip.setText(label);
        chip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        chip.setOnClickListener(v -> click.run());
        var lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(ThemeAttrs.dp(activity, 6));
        row.addView(chip, lp);
    }

    private static void showMonthPicker(MainActivity activity, YearMonth current, ZoneId zone,
                                        Set<YearMonth> recordedMonths, Callbacks cb) {
        YearMonth now = YearMonth.now(zone);
        var choices = new TreeSet<YearMonth>(Comparator.reverseOrder());
        choices.addAll(recordedMonths);
        choices.add(current);
        for (int i = 0; i < 18; i++) choices.add(now.minusMonths(i));
        var months = new ArrayList<>(choices);
        String[] labels = months.stream().map(MONTH_LABEL::format).toArray(String[]::new);
        PrivacyDialog.builder(activity)
            .setTitle(R.string.ui_title_choose_month_b0e111)
            .setItems(labels, (d, which) -> cb.onMonthSelected(months.get(which)))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .show();
    }

    private static void showDatePicker(MainActivity activity, YearMonth month, ZoneId zone, LocalDate selectedDay,
                                       Callbacks cb) {
        LocalDate today = LocalDate.now(zone);
        LocalDate initial = selectedDay != null ? selectedDay : YearMonth.from(today).equals(month) ? today : month.atDay(1);
        var dialog = new DatePickerDialog(activity.dialogContext(),
            (view, year, monthIndex, day) -> cb.onDateSelected(LocalDate.of(year, monthIndex + 1, day)),
            initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth());
        dialog.getDatePicker().setMaxDate(today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli());
        if (selectedDay != null) {
            dialog.setButton(AlertDialog.BUTTON_NEUTRAL, activity.getString(R.string.activity_show_whole_month),
                (ignored, which) -> cb.onDateSelected(null));
        }
        dialog.show();
    }
}
