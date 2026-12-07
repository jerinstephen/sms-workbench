package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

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

    record Prepared(YearMonth month, InsightsModel.Prepared model, long computedAt) {
        SpendingReport report() { return model.report(); }
        long contentSignature() { return model == null ? 0L : model.contentSignature(); }
    }

    private InsightsScreenBinder() {}

    /** Computes all Insights metrics, category rows, clarity, and callout off the main thread. */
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
        return prepare(
            month, spendingByMonth, prebuiltSpending, messages, List.of(),
            daily, adjustments, rules, 0L, zone, nowMs
        );
    }

    static Prepared prepare(
            YearMonth month,
            Map<YearMonth, Map<String, BigDecimal>> spendingByMonth,
            SpendingLedger prebuiltSpending,
            List<Ledger.Message> messages,
            List<ParsedSmsIndex.Row> derivedRows,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            long skippedPaise,
            ZoneId zone,
            long nowMs
    ) {
        var model = InsightsModel.prepare(
            month, spendingByMonth, prebuiltSpending, messages, derivedRows,
            daily, adjustments, rules, skippedPaise, zone, nowMs
        );
        return new Prepared(month, model, nowMs);
    }

    static Prepared prepareFromAggregates(
            YearMonth month,
            Map<String, BigDecimal> roomMonthTotals,
            Map<String, Integer> roomCategoryCounts,
            int roomExpenseCount,
            boolean personalShares,
            Map<String, BigDecimal> priorMonthTotals,
            boolean hasAnyHistory,
            String habitInsight,
            DailyLedger daily,
            long skippedPaise,
            ZoneId zone,
            long nowMs
    ) {
        var model = InsightsModel.prepareFromAggregates(
            month, roomMonthTotals, roomCategoryCounts, roomExpenseCount, personalShares,
            priorMonthTotals, hasAnyHistory, habitInsight, daily, skippedPaise, zone, nowMs
        );
        return new Prepared(month, model, nowMs);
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
            boolean messagesEmpty,
            boolean canImportOrConnect,
            Prepared prepared,
            Callbacks callbacks) {
        View root = LayoutInflater.from(context).inflate(R.layout.screen_insights, parent, false);

        LinearLayout loadingContainer = root.findViewById(R.id.insights_loading_container);
        LinearLayout loadedContainer = root.findViewById(R.id.insights_loaded_container);

        if (!archiveReady || prepared == null || !month.equals(prepared.month())) {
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

        InsightsModel.Prepared model = prepared.model();
        SpendingReport report = model.report();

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
        int txCount = model.expenseCount();
        heroCount.setText(txCount == 0 ? "No spending payments from SMS"
            : txCount + (txCount == 1 ? " payment from SMS" : " payments from SMS"));

        int rippleColor = (theme.ink() & 0x00FFFFFF) | 0x1A000000;
        var heroBg = ThemeAttrs.rounded(context, theme.surface(), ThemeTokens.CARD_RADIUS, theme.divider());
        heroCard.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), heroBg, null));
        heroCard.setContentDescription("View " + heroTotal.getText() + " Payments for " + month.format(FULL_FMT));
        heroCard.setOnClickListener(v -> callbacks.openMonthTransactions(month));

        // 2. Clarity Card (< 70% labelled)
        WorkbenchCardView clarityCard = root.findViewById(R.id.insights_clarity_card);
        InsightsModel.ClarityData clarity = model.clarity();
        if (clarity.visible()) {
            clarityCard.setVisibility(View.VISIBLE);
            clarityCard.setVariant(WorkbenchCardView.VARIANT_ATTENTION, theme);

            TextView clarityText = root.findViewById(R.id.insights_clarity_text);
            clarityText.setTextColor(theme.ink());
            clarityText.setText(clarity.unlabelledPct() + "% of this month sits in \"" + clarity.genericBucket() + "\", which doesn't tell you much.");

            LinearLayout track = root.findViewById(R.id.insights_clarity_track);
            track.setBackground(ThemeAttrs.rounded(context, theme.divider(), 4, 0));
            View fill = root.findViewById(R.id.insights_clarity_fill);
            View rest = root.findViewById(R.id.insights_clarity_rest);
            fill.setBackground(ThemeAttrs.rounded(context, theme.attention(), 4, 0));
            rest.setBackgroundColor(Color.TRANSPARENT);
            float fillWeight = Math.max(0.03f, clarity.labelledPct() / 100f);
            fill.setLayoutParams(new LinearLayout.LayoutParams(0, -1, fillWeight));
            rest.setLayoutParams(new LinearLayout.LayoutParams(0, -1, Math.max(0f, 1f - fillWeight)));

            TextView pctView = root.findViewById(R.id.insights_clarity_pct);
            pctView.setTextColor(theme.attention());
            pctView.setText(clarity.labelledPct() + "% labelled");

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

        List<InsightsModel.CategoryRow> categories = model.categories();
        if (categories.isEmpty()) {
            categoriesList.setVisibility(View.GONE);
            emptyContainer.setVisibility(View.VISIBLE);
            TextView emptyText = root.findViewById(R.id.insights_empty_text);
            emptyText.setTextColor(theme.muted());
            emptyText.setText("No spending payments recorded for " + month.format(FULL_FMT) + ".");
            WorkbenchChipView emptyAction = root.findViewById(R.id.insights_empty_action);
            if (messagesEmpty && canImportOrConnect) {
                emptyAction.setVisibility(View.VISIBLE);
                emptyAction.setChipState(WorkbenchChipView.State.ACTIVE, theme);
                emptyAction.setText("Connect SMS");
                emptyAction.setOnClickListener(v -> callbacks.openConnectSms());
            } else if (model.hasAnyHistory()) {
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
            int[] paletteColors = {theme.lavender(), theme.accentSurface(), theme.income(), theme.secondary()};
            for (var row : categories) {
                int barColor = row.generic() ? theme.muted() : paletteColors[row.colorSlot() % paletteColors.length];
                categoriesList.addView(buildCategoryRow(
                    context, theme, row.label(), row.amount(), row.ratio(), barColor,
                    () -> callbacks.openCategory(row.key())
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
        bindCallout(context, theme, calloutCard, calloutLabel, calloutBody, model.callout(), callbacks);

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

    private static void bindCallout(
            Context context, ThemeTokens theme, WorkbenchCardView card, SectionLabelView labelView, TextView bodyView,
            InsightsModel.CalloutData callout, Callbacks callbacks) {
        labelView.setText(callout.label());
        bodyView.setText(callout.body());
        int rippleColor = (theme.ink() & 0x00FFFFFF) | 0x1A000000;
        var cardBg = ThemeAttrs.rounded(context, theme.surface(), ThemeTokens.CARD_RADIUS, theme.divider());
        switch (callout.action()) {
            case CATEGORY -> {
                card.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), cardBg, null));
                card.setClickable(true);
                card.setFocusable(true);
                card.setOnClickListener(v -> callbacks.openCategory(callout.categoryTarget()));
            }
            case PAUSE_BEFORE_BUYING -> {
                card.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), cardBg, null));
                card.setClickable(true);
                card.setFocusable(true);
                card.setOnClickListener(v -> callbacks.openPauseBeforeBuying());
            }
            case SAVINGS_WHAT_IF -> {
                card.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), cardBg, null));
                card.setClickable(true);
                card.setFocusable(true);
                card.setOnClickListener(v -> callbacks.openSavingsWhatIf());
            }
            default -> {
                card.setClickable(false);
                card.setFocusable(false);
                card.setOnClickListener(null);
            }
        }
    }
}
