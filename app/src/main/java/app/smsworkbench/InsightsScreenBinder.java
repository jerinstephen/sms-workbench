package app.smsworkbench;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Binds res/layout/screen_insights.xml matching Redesign Page 7 and Section 7.7. */
final class InsightsScreenBinder {
    interface Callbacks {
        void openMonthTransactions(YearMonth month);
        void openLabelSpending();
        void openCategory(String category);
        void openSavingsWhatIf();
        void openMonthlyStatistics(SpendingReport report);
        void openPauseBeforeBuying();
        void openMonthPicker();
        void openConnectSms();
        void openOwedToMe();
        void openWeeklyRecap();
        void openRecurringCharges();
    }

    private static final DateTimeFormatter PILL_FMT = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter FULL_FMT = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    record Prepared(YearMonth month, SpendingReport report, long computedAt) {}

    private InsightsScreenBinder() {}

    /** Computes month SpendingReport off the main thread so tab switches never block UI frames. */
    static Prepared prepare(
            YearMonth month,
            Map<YearMonth, Map<String, BigDecimal>> spendingByMonth,
            SpendingLedger prebuiltSpending,
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            ZoneId zone,
            long nowMs
    ) {
        Map<String, BigDecimal> totals = spendingByMonth.getOrDefault(month, Map.of());
        Map<String, BigDecimal> prior = spendingByMonth.get(month.minusMonths(1));
        BigDecimal priorTotal = prior == null ? null : Ledger.total(prior);
        SpendingLedger ledger = prebuiltSpending != null
            ? prebuiltSpending
            : SpendingLedger.build(ParsedSmsIndex.filterFinancial(messages), daily, adjustments, rules, null, null, true, zone, nowMs);
        return new Prepared(month, new SpendingReport(month, totals, priorTotal, ledger, zone), nowMs);
    }

    static View createMonthPill(Context context, ThemeTokens theme, YearMonth month, Runnable onClick) {
        var pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        int touch = ThemeAttrs.dp(context, ThemeTokens.TOUCH);
        pill.setMinimumHeight(touch);
        pill.setMinimumWidth(touch);
        pill.setPadding(ThemeAttrs.dp(context, 14), ThemeAttrs.dp(context, 6), ThemeAttrs.dp(context, 12), ThemeAttrs.dp(context, 6));
        var bg = ThemeAttrs.rounded(context, theme.surfaceRaised(), ThemeTokens.CHIP_RADIUS, theme.divider());
        int ripple = (theme.ink() & 0x00FFFFFF) | 0x22000000;
        pill.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), bg, null));
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setContentDescription("Choose Month, Currently " + month.format(FULL_FMT));
        pill.setOnClickListener(v -> onClick.run());

        var label = new TextView(context);
        label.setText(month.format(PILL_FMT));
        label.setTextSize(14);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setTextColor(theme.ink());
        pill.addView(label);

        var icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_chevron_down);
        icon.setColorFilter(theme.muted());
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var lp = new LinearLayout.LayoutParams(ThemeAttrs.dp(context, 16), ThemeAttrs.dp(context, 16));
        lp.setMarginStart(ThemeAttrs.dp(context, 4));
        pill.addView(icon, lp);
        return pill;
    }

    static View inflateAndBind(
            Context context,
            LinearLayout parent,
            ThemeTokens theme,
            boolean archiveReady,
            YearMonth month,
            ZoneId zone,
            Map<YearMonth, Map<String, BigDecimal>> spendingByMonth,
            List<Ledger.Message> messages,
            List<ParsedSmsIndex.Row> derivedRows,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            long skippedPaise,
            boolean canImportOrConnect,
            Callbacks callbacks) {
        return inflateAndBind(
            context, parent, theme, archiveReady, month, zone, spendingByMonth, messages, derivedRows,
            daily, adjustments, skippedPaise, canImportOrConnect, null, callbacks
        );
    }

    static View inflateAndBind(
            Context context,
            LinearLayout parent,
            ThemeTokens theme,
            boolean archiveReady,
            YearMonth month,
            ZoneId zone,
            Map<YearMonth, Map<String, BigDecimal>> spendingByMonth,
            List<Ledger.Message> messages,
            List<ParsedSmsIndex.Row> derivedRows,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            long skippedPaise,
            boolean canImportOrConnect,
            Prepared prepared,
            Callbacks callbacks) {
        View root = LayoutInflater.from(context).inflate(R.layout.screen_insights, parent, false);

        LinearLayout loadingContainer = root.findViewById(R.id.insights_loading_container);
        LinearLayout loadedContainer = root.findViewById(R.id.insights_loaded_container);

        if (!archiveReady || (!messages.isEmpty() && (prepared == null || !month.equals(prepared.month())))) {
            loadingContainer.setVisibility(View.VISIBLE);
            loadedContainer.setVisibility(View.GONE);
            WorkbenchCardView loadingHero = root.findViewById(R.id.insights_loading_hero);
            WorkbenchCardView loadingBody = root.findViewById(R.id.insights_loading_body);
            loadingHero.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            loadingBody.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            int[] skelIds = {R.id.insights_skel_1, R.id.insights_skel_2, R.id.insights_skel_3, R.id.insights_skel_4, R.id.insights_skel_5};
            for (int id : skelIds) {
                root.findViewById(id).setBackground(ThemeAttrs.rounded(context, theme.surfaceRaised(), 10, 0));
            }
            return root;
        }

        loadingContainer.setVisibility(View.GONE);
        loadedContainer.setVisibility(View.VISIBLE);

        Map<String, BigDecimal> totals = spendingByMonth.getOrDefault(month, Map.of());
        Map<String, BigDecimal> prior = spendingByMonth.get(month.minusMonths(1));
        SpendingReport report = prepared != null && month.equals(prepared.month())
            ? prepared.report()
            : new SpendingReport(month, totals, prior == null ? null : Ledger.total(prior), (SpendingLedger) null, zone);

        // 1. Hero Card
        WorkbenchCardView heroCard = root.findViewById(R.id.insights_hero_card);
        heroCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        SectionLabelView heroLabel = root.findViewById(R.id.insights_hero_label);
        heroLabel.setTextColor(theme.muted());
        heroLabel.setText(month.equals(YearMonth.now(zone)) ? "Spent This Month" : "Spent in " + month.format(PILL_FMT));

        MoneyTextView heroTotal = root.findViewById(R.id.insights_hero_total);
        heroTotal.setTextColor(theme.ink());
        heroTotal.setWhole(report.total);

        TextView heroCount = root.findViewById(R.id.insights_hero_count);
        heroCount.setTextColor(theme.muted());
        int txCount = report.count();
        heroCount.setText(txCount == 0 ? "No spending payments from SMS"
            : txCount + (txCount == 1 ? " payment from SMS" : " payments from SMS"));

        int rippleColor = (theme.ink() & 0x00FFFFFF) | 0x1A000000;
        var heroBg = ThemeAttrs.rounded(context, theme.surface(), ThemeTokens.CARD_RADIUS, theme.divider());
        heroCard.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), heroBg, null));
        heroCard.setContentDescription("View " + heroTotal.getText() + " Payments for " + month.format(FULL_FMT));
        heroCard.setOnClickListener(v -> callbacks.openMonthTransactions(month));

        // 2. Clarity Card (< 70% labelled)
        WorkbenchCardView clarityCard = root.findViewById(R.id.insights_clarity_card);
        double coverage = SpendingLedger.labelCoverageShare(totals);
        if (report.total.signum() > 0 && coverage < 0.70) {
            clarityCard.setVisibility(View.VISIBLE);
            clarityCard.setVariant(WorkbenchCardView.VARIANT_ATTENTION, theme);
            int labelledPct = Math.max(0, Math.min(100, (int) Math.round(coverage * 100.0)));
            int unlabelledPct = Math.max(1, 100 - labelledPct);
            String genericBucket = dominantGenericName(report, daily);

            TextView clarityText = root.findViewById(R.id.insights_clarity_text);
            clarityText.setTextColor(theme.ink());
            clarityText.setText(unlabelledPct + "% of this month sits in \"" + genericBucket + "\", which doesn't tell you much.");

            LinearLayout track = root.findViewById(R.id.insights_clarity_track);
            track.setBackground(ThemeAttrs.rounded(context, theme.divider(), 4, 0));
            View fill = root.findViewById(R.id.insights_clarity_fill);
            View rest = root.findViewById(R.id.insights_clarity_rest);
            fill.setBackground(ThemeAttrs.rounded(context, theme.attention(), 4, 0));
            rest.setBackgroundColor(Color.TRANSPARENT);
            float fillWeight = Math.max(0.03f, labelledPct / 100f);
            fill.setLayoutParams(new LinearLayout.LayoutParams(0, -1, fillWeight));
            rest.setLayoutParams(new LinearLayout.LayoutParams(0, -1, Math.max(0f, 1f - fillWeight)));

            TextView pctView = root.findViewById(R.id.insights_clarity_pct);
            pctView.setTextColor(theme.attention());
            pctView.setText(labelledPct + "% labelled");

            WorkbenchPrimaryButton labelBtn = root.findViewById(R.id.insights_label_btn);
            labelBtn.setVariant(WorkbenchPrimaryButton.Variant.ATTENTION, theme);
            labelBtn.setOnClickListener(v -> callbacks.openLabelSpending());
        } else {
            clarityCard.setVisibility(View.GONE);
        }

        // 3. Where It Went Card
        WorkbenchCardView categoriesCard = root.findViewById(R.id.insights_categories_card);
        categoriesCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        SectionLabelView catLabel = root.findViewById(R.id.insights_categories_label);
        catLabel.setTextColor(theme.muted());

        LinearLayout categoriesList = root.findViewById(R.id.insights_categories_list);
        categoriesList.removeAllViews();
        LinearLayout emptyContainer = root.findViewById(R.id.insights_empty_container);

        List<Map.Entry<String, BigDecimal>> nonZero = new ArrayList<>();
        for (var e : report.ranked) {
            if (e.getValue() != null && e.getValue().signum() > 0) nonZero.add(e);
        }

        if (nonZero.isEmpty()) {
            categoriesList.setVisibility(View.GONE);
            emptyContainer.setVisibility(View.VISIBLE);
            TextView emptyText = root.findViewById(R.id.insights_empty_text);
            emptyText.setTextColor(theme.muted());
            emptyText.setText("No spending payments recorded for " + month.format(FULL_FMT) + ".");
            WorkbenchChipView emptyAction = root.findViewById(R.id.insights_empty_action);
            if (messages.isEmpty() && canImportOrConnect) {
                emptyAction.setVisibility(View.VISIBLE);
                emptyAction.setChipState(WorkbenchChipView.State.ACTIVE, theme);
                emptyAction.setText("Connect SMS");
                emptyAction.setOnClickListener(v -> callbacks.openConnectSms());
            } else if (!spendingByMonth.isEmpty()) {
                emptyAction.setVisibility(View.VISIBLE);
                emptyAction.setChipState(WorkbenchChipView.State.NORMAL, theme);
                emptyAction.setText("Choose Another Month");
                emptyAction.setOnClickListener(v -> callbacks.openMonthPicker());
            } else {
                emptyAction.setVisibility(View.GONE);
            }
        } else {
            categoriesList.setVisibility(View.VISIBLE);
            emptyContainer.setVisibility(View.GONE);
            BigDecimal maxAmount = nonZero.get(0).getValue();
            int[] paletteColors = {theme.lavender(), theme.accentSurface(), theme.income(), theme.secondary()};
            int colorIdx = 0;

            for (int i = 0; i < nonZero.size(); i++) {
                var entry = nonZero.get(i);
                String catKey = entry.getKey();
                BigDecimal amount = entry.getValue();
                boolean generic = SpendingLedger.isGenericCategory(catKey);
                int barColor = generic ? theme.muted() : paletteColors[colorIdx++ % paletteColors.length];
                float ratio = maxAmount.signum() > 0
                    ? Math.max(0.04f, Math.min(1f, amount.divide(maxAmount, 4, RoundingMode.HALF_UP).floatValue()))
                    : 0.04f;
                categoriesList.addView(buildCategoryRow(
                    context, theme, daily.displayName(catKey), amount, ratio, barColor,
                    () -> callbacks.openCategory(catKey)
                ));
            }
        }

        // 4. Contextual Insight Card
        WorkbenchCardView calloutCard = root.findViewById(R.id.insights_callout_card);
        calloutCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        SectionLabelView calloutLabel = root.findViewById(R.id.insights_callout_label);
        calloutLabel.setTextColor(theme.muted());
        TextView calloutBody = root.findViewById(R.id.insights_callout_body);
        calloutBody.setTextColor(theme.ink());
        bindContextualInsight(context, theme, calloutCard, calloutLabel, calloutBody, month, zone, totals, prior, derivedRows, daily, skippedPaise, callbacks);

        // 5. Quiet Actions
        WorkbenchChipView whatIfChip = root.findViewById(R.id.insights_whatif_chip);
        whatIfChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        whatIfChip.setOnClickListener(v -> callbacks.openSavingsWhatIf());

        WorkbenchChipView statsChip = root.findViewById(R.id.insights_stats_chip);
        statsChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        statsChip.setOnClickListener(v -> callbacks.openMonthlyStatistics(report));

        WorkbenchChipView owedChip = root.findViewById(R.id.insights_owed_chip);
        owedChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        owedChip.setOnClickListener(v -> callbacks.openOwedToMe());

        WorkbenchChipView weeklyChip = root.findViewById(R.id.insights_weekly_chip);
        weeklyChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        weeklyChip.setOnClickListener(v -> callbacks.openWeeklyRecap());

        WorkbenchChipView recurringChip = root.findViewById(R.id.insights_recurring_chip);
        recurringChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        recurringChip.setOnClickListener(v -> callbacks.openRecurringCharges());

        return root;
    }

    private static View buildCategoryRow(Context context, ThemeTokens theme, String name, BigDecimal amount,
                                        float ratio, int barColor, Runnable onClick) {
        var row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ThemeAttrs.dp(context, 54));
        row.setPadding(ThemeAttrs.dp(context, 4), ThemeAttrs.dp(context, 8), ThemeAttrs.dp(context, 4), ThemeAttrs.dp(context, 8));
        int ripple = (theme.ink() & 0x00FFFFFF) | 0x1A000000;
        var base = ThemeAttrs.rounded(context, Color.TRANSPARENT, 12, 0);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), base, null));
        row.setClickable(true);
        row.setFocusable(true);
        String amountText = MoneyFormat.whole(amount);
        row.setContentDescription(name + ", " + amountText);
        row.setOnClickListener(v -> onClick.run());

        var topLine = new LinearLayout(context);
        topLine.setOrientation(LinearLayout.HORIZONTAL);
        topLine.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(topLine);

        var nameView = new TextView(context);
        nameView.setText(name);
        nameView.setTextSize(15);
        nameView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        nameView.setTextColor(theme.ink());
        nameView.setMaxLines(1);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        var nameLp = new LinearLayout.LayoutParams(0, -2, 1f);
        nameLp.setMarginEnd(ThemeAttrs.dp(context, 12));
        topLine.addView(nameView, nameLp);

        var moneyView = new MoneyTextView(context);
        moneyView.setTextColor(theme.ink());
        moneyView.setTextSize(15);
        moneyView.setText(amountText);
        topLine.addView(moneyView);

        var chev = new ImageView(context);
        chev.setImageResource(R.drawable.ic_chevron_right);
        chev.setColorFilter(theme.muted());
        chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var chevLp = new LinearLayout.LayoutParams(ThemeAttrs.dp(context, 14), ThemeAttrs.dp(context, 14));
        chevLp.setMarginStart(ThemeAttrs.dp(context, 6));
        topLine.addView(chev, chevLp);

        var track = new LinearLayout(context);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(ThemeAttrs.rounded(context, theme.surfaceRaised(), 4, 0));
        var trackLp = new LinearLayout.LayoutParams(-1, ThemeAttrs.dp(context, 6));
        trackLp.topMargin = ThemeAttrs.dp(context, 7);
        row.addView(track, trackLp);

        var fill = new View(context);
        fill.setBackground(ThemeAttrs.rounded(context, barColor, 4, 0));
        track.addView(fill, new LinearLayout.LayoutParams(0, -1, ratio));
        if (ratio < 1f) {
            var rest = new View(context);
            track.addView(rest, new LinearLayout.LayoutParams(0, -1, 1f - ratio));
        }

        return row;
    }

    private static void bindContextualInsight(
            Context context, ThemeTokens theme, WorkbenchCardView card, SectionLabelView labelView, TextView bodyView,
            YearMonth month, ZoneId zone, Map<String, BigDecimal> totals, Map<String, BigDecimal> prior,
            List<ParsedSmsIndex.Row> derivedRows, DailyLedger daily, long skippedPaise, Callbacks callbacks) {
        String subKey = null;
        BigDecimal subAmount = BigDecimal.ZERO;
        for (var e : totals.entrySet()) {
            String key = e.getKey();
            if (key != null && (key.equalsIgnoreCase("Subscriptions") || key.equalsIgnoreCase("Subscription")
                    || daily.displayName(key).equalsIgnoreCase("Subscriptions"))) {
                if (e.getValue() != null && e.getValue().compareTo(subAmount) > 0) {
                    subAmount = e.getValue();
                    subKey = key;
                }
            }
        }
        int rippleColor = (theme.ink() & 0x00FFFFFF) | 0x1A000000;
        var cardBg = ThemeAttrs.rounded(context, theme.surface(), ThemeTokens.CARD_RADIUS, theme.divider());

        if (subKey != null && subAmount.signum() > 0) {
            final String targetCategory = subKey;
            labelView.setText("Worth a Look");
            bodyView.setText(MoneyFormat.whole(subAmount) + " a month is "
                + MoneyFormat.whole(subAmount.multiply(BigDecimal.valueOf(12)))
                + " a year. Worth a look at your subscriptions?");
            card.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), cardBg, null));
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(v -> callbacks.openCategory(targetCategory));
            return;
        }

        if (prior != null && !prior.isEmpty() && !totals.isEmpty()
                && SpendingLedger.labelCoverageShare(totals) >= 0.70
                && SpendingLedger.labelCoverageShare(prior) >= 0.70) {
            BigDecimal curTotal = Ledger.total(totals);
            BigDecimal prevTotal = Ledger.total(prior);
            if (curTotal.signum() > 0 && prevTotal.signum() > 0) {
                BigDecimal diff = curTotal.subtract(prevTotal);
                int pct = diff.abs().multiply(BigDecimal.valueOf(100)).divide(prevTotal, 0, RoundingMode.HALF_UP).intValue();
                labelView.setText("Month on Month");
                String prevName = month.minusMonths(1).format(FULL_FMT);
                if (pct < 3) {
                    bodyView.setText("Spending is right in line with " + prevName + ".");
                } else {
                    bodyView.setText(MoneyFormat.whole(diff.abs())
                        + (diff.signum() > 0 ? " higher than " : " lower than ")
                        + prevName + " (" + pct + "%).");
                }
                card.setClickable(false);
                card.setFocusable(false);
                card.setOnClickListener(null);
                return;
            }
        }

        if (skippedPaise > 0) {
            labelView.setText("Saved by Waiting");
            bodyView.setText(MoneyFormat.whole(CategorySplit.rupees(skippedPaise))
                + " stayed with you because you paused before buying.");
            card.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), cardBg, null));
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(v -> callbacks.openPauseBeforeBuying());
            return;
        }

        if (derivedRows != null && !derivedRows.isEmpty()) {
            String habit = DerivedInsights.habitTimeInsight(derivedRows, month.atDay(1), zone);
            if (!habit.isEmpty()) {
                labelView.setText("Spending Rhythm");
                bodyView.setText(habit + ".");
                card.setClickable(false);
                card.setFocusable(false);
                card.setOnClickListener(null);
                return;
            }
        }

        labelView.setText("Explore Your Cushion");
        bodyView.setText("See how trimming a category shifts your monthly savings with What-If.");
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), cardBg, null));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> callbacks.openSavingsWhatIf());
    }

    private static String dominantGenericName(SpendingReport report, DailyLedger daily) {
        for (var e : report.ranked) {
            if (e.getValue() != null && e.getValue().signum() > 0 && SpendingLedger.isGenericCategory(e.getKey())) {
                return daily.displayName(e.getKey());
            }
        }
        return "Payments";
    }
}
