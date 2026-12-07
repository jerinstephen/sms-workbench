package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;
import app.smsworkbench.core.logging.SafeLog;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Binds res/layout/screen_plan.xml matching Redesign Page 6 and Section 7.6 rules. */
final class PlanScreenBinder {
    interface Callbacks {
        void openSetPace();
        void openReminderOptions(DueReminder bill);
        void openReminderCalendar();
        void addManualReminder(String title, LocalDate date, long paise);
        void saveCategoryLimit(YearMonth month, String categoryId, long paise);
        void openAllBudgets();
        void openSavingsWhatIf();
        void openTrips();
        void openDeductions();
        void openAccounts();
        void openExpectedEmis();
    }

    private static final DateTimeFormatter SHORT_MONTH = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH);
    private static final DateTimeFormatter DUE_FMT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    record Prepared(
        YearMonth month,
        SpendingLedger spending,
        PaydayPlan.PaceSnapshot pace,
        List<DueReminder> upcomingBills,
        Map<String, BigDecimal> monthCategorySpend,
        String subtitle,
        long computedAt
    ) {
        long contentSignature() {
            long billsSig = 1L;
            if (upcomingBills != null) {
                for (var b : upcomingBills) {
                    billsSig = 31L * billsSig + Objects.hash(b.id(), b.label(), b.paise(), b.at());
                }
            }
            return Objects.hash(month, subtitle, pace, billsSig, monthCategorySpend);
        }
    }

    private PlanScreenBinder() {}

    static String quickSubtitle(DailyLedger daily, ZoneId zone) {
        if (daily == null || daily.get("payday:date").isEmpty()) return "Set up your payday plan";
        try {
            LocalDate today = LocalDate.now(zone);
            LocalDate payday = LocalDate.parse(daily.get("payday:date"));
            long days = Math.max(0L, ChronoUnit.DAYS.between(today, payday));
            return days + (days == 1 ? " day to payday · " : " days to payday · ")
                + payday.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH));
        } catch (Exception failure) { SafeLog.failure("PlanScreenBinder-site-61", failure);
            return "Set up your payday plan";
        }
    }

    /** Computes Plan projections on a background worker so tab navigation never blocks the UI thread. */
    static Prepared prepare(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            List<BankBalances.History> balances,
            YearMonth month,
            ZoneId zone,
            long nowMs
    ) {
        return prepare(messages, daily, adjustments, rules, balances, null, month, zone, nowMs);
    }

    static Prepared prepare(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            List<BankBalances.History> balances,
            SpendingLedger prebuiltSpending,
            YearMonth month,
            ZoneId zone,
            long nowMs
    ) {
        var financial = ParsedSmsIndex.filterFinancial(messages);
        var today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        var effectiveRules = rules != null ? rules : PayeeRule.fromDaily(daily);
        var spending = prebuiltSpending != null
            ? prebuiltSpending
            : SpendingLedger.build(financial, daily, adjustments, effectiveRules, null, null, true, zone, nowMs);
        var snap = PaydayPlan.pace(daily, spending, today, zone, balances, null);
        var upcoming = new ArrayList<DueReminder>();
        for (var b : DueReminder.all(financial, daily)) {
            if (b.closed(daily) || b.at().toLocalDate().isBefore(today)) continue;
            upcoming.add(b);
        }
        String subtitle;
        if (!snap.hasPayday()) {
            subtitle = "Set up your payday plan";
        } else {
            LocalDate payday = today.plusDays(snap.daysLeft());
            try { payday = LocalDate.parse(daily.get("payday:date")); } catch (Exception failure) { SafeLog.failure("PlanScreenBinder-site-91", failure);}
            subtitle = snap.daysLeft() + (snap.daysLeft() == 1 ? " day to payday · " : " days to payday · ")
                + payday.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH));
        }
        return new Prepared(
            month, spending, snap, Collections.unmodifiableList(upcoming),
            spending.categoryTotals(month, zone), subtitle, nowMs
        );
    }

    static String subtitleFor(DailyLedger daily, List<Ledger.Message> messages, FinanceAdjustments adjustments,
                              List<BankBalances.History> balances, ZoneId zone) {
        var today = LocalDate.now(zone);
        var spending = SpendingLedger.build(messages, daily, adjustments, null, null, null, true, zone, System.currentTimeMillis());
        var snap = PaydayPlan.pace(daily, spending, today, zone, balances, null);
        if (!snap.hasPayday()) return "Set up your payday plan";
        LocalDate payday = today.plusDays(snap.daysLeft());
        try { payday = LocalDate.parse(daily.get("payday:date")); } catch (Exception failure) { SafeLog.failure("PlanScreenBinder-site-108", failure);}
        return snap.daysLeft() + (snap.daysLeft() == 1 ? " day to payday · " : " days to payday · ")
            + payday.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH));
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
            List<BankBalances.History> balances,
            Callbacks cb
    ) {
        return inflateAndBind(
            activity, container, theme, month, zone, archiveReady, messages, daily, adjustments, rules, balances, null, cb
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
            List<BankBalances.History> balances,
            Prepared prepared,
            Callbacks cb
    ) {
        View root = LayoutInflater.from(activity).inflate(R.layout.screen_plan, container, false);
        WorkbenchCardView breakdownCard = root.findViewById(R.id.plan_breakdown_card);
        LinearLayout unsetBox = root.findViewById(R.id.plan_unset_container);
        WorkbenchPrimaryButton setupBtn = root.findViewById(R.id.plan_setup_btn);
        LinearLayout activeBox = root.findViewById(R.id.plan_active_container);
        SectionLabelView untilLbl = root.findViewById(R.id.plan_until_label);
        View barBills = root.findViewById(R.id.plan_bar_bills);
        View barSavings = root.findViewById(R.id.plan_bar_savings);
        View barFree = root.findViewById(R.id.plan_bar_free);
        View dotBills = root.findViewById(R.id.plan_dot_bills);
        View dotSavings = root.findViewById(R.id.plan_dot_savings);
        View dotFree = root.findViewById(R.id.plan_dot_free);
        MoneyTextView billsVal = root.findViewById(R.id.plan_bills_value);
        LinearLayout savingsRow = root.findViewById(R.id.plan_savings_row);
        MoneyTextView savingsVal = root.findViewById(R.id.plan_savings_value);
        MoneyTextView freeVal = root.findViewById(R.id.plan_free_value);
        View divider = root.findViewById(R.id.plan_breakdown_divider);
        MoneyTextView dailyCaption = root.findViewById(R.id.plan_daily_caption);
        Button editPlanBtn = root.findViewById(R.id.plan_edit_btn);
        Button addReminderBtn = root.findViewById(R.id.plan_add_reminder_btn);
        LinearLayout billsContainer = root.findViewById(R.id.plan_bills_container);
        WorkbenchCardView limitsCard = root.findViewById(R.id.plan_limits_card);
        WorkbenchCardView whatIfCard = root.findViewById(R.id.plan_whatif_card);
        WorkbenchCardView tripsCard = root.findViewById(R.id.plan_trips_card);
        TextView tripsSub = root.findViewById(R.id.plan_trips_sub);
        View toolsScroll = root.findViewById(R.id.plan_tools_scroll);
        WorkbenchChipView accountsChip = root.findViewById(R.id.plan_accounts_chip);
        WorkbenchChipView budgetsChip = root.findViewById(R.id.plan_budgets_chip);
        WorkbenchChipView emisChip = root.findViewById(R.id.plan_emis_chip);

        breakdownCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        limitsCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        whatIfCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        tripsCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        setupBtn.setVariant(WorkbenchPrimaryButton.Variant.ROSE, theme);
        editPlanBtn.setTextColor(theme.accent());
        addReminderBtn.setTextColor(theme.accent());
        divider.setBackgroundColor(theme.divider());

        if (!archiveReady && prepared == null) {
            unsetBox.setVisibility(View.GONE);
            activeBox.setVisibility(View.GONE);
            limitsCard.setVisibility(View.GONE);
            whatIfCard.setVisibility(View.GONE);
            tripsCard.setVisibility(View.GONE);
            toolsScroll.setVisibility(View.GONE);
            var loadingCard = new WorkbenchCardView(activity);
            loadingCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            loadingCard.setContentDescription("Loading Plan");
            ThemeAttrs.addSkeletonBar(activity, loadingCard, theme, 160, 16, 12);
            ThemeAttrs.addSkeletonBar(activity, loadingCard, theme, -1, 14, 10);
            ThemeAttrs.addSkeletonBar(activity, loadingCard, theme, -1, 44, 10);
            ThemeAttrs.addSkeletonBar(activity, loadingCard, theme, 190, 14, 0);
            billsContainer.addView(loadingCard);
            return root;
        }

        long nowMs = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        Prepared active = prepared != null
            ? prepared
            : prepare(messages, daily, adjustments, rules, balances, month, zone, nowMs);
        var snap = active.pace();

        if (!snap.hasPayday()) {
            unsetBox.setVisibility(View.VISIBLE);
            activeBox.setVisibility(View.GONE);
            setupBtn.setOnClickListener(v -> cb.openSetPace());
        } else {
            unsetBox.setVisibility(View.GONE);
            activeBox.setVisibility(View.VISIBLE);
            untilLbl.setText("Your " + MoneyFormat.whole(snap.currentBalance()) + " Until Payday");

            float bW = Math.max(0f, snap.reservedBills().floatValue());
            float sW = Math.max(0f, snap.protectedSavings().floatValue());
            float fW = Math.max(0f, snap.freeMoney().floatValue());
            if (bW + sW + fW <= 0f) fW = 1f;
            barBills.setLayoutParams(new LinearLayout.LayoutParams(0, -1, bW));
            barSavings.setLayoutParams(new LinearLayout.LayoutParams(0, -1, sW));
            barFree.setLayoutParams(new LinearLayout.LayoutParams(0, -1, fW));
            barBills.setBackground(ThemeAttrs.rounded(activity, theme.lavender(), 99, 0));
            barSavings.setBackground(ThemeAttrs.rounded(activity, theme.accent(), 99, 0));
            barFree.setBackground(ThemeAttrs.rounded(activity, theme.income(), 99, 0));

            dotBills.setBackground(ThemeAttrs.rounded(activity, theme.lavender(), 99, 0));
            dotFree.setBackground(ThemeAttrs.rounded(activity, theme.income(), 99, 0));
            if (snap.protectedSavings().signum() > 0) {
                dotSavings.setBackground(ThemeAttrs.rounded(activity, theme.accent(), 99, 0));
                savingsVal.setWhole(snap.protectedSavings());
                savingsVal.setTextColor(theme.ink());
            } else {
                dotSavings.setBackground(ThemeAttrs.rounded(activity, Color.TRANSPARENT, 99, theme.muted()));
                savingsVal.setText("Add");
                savingsVal.setTextColor(theme.accent());
            }
            savingsRow.setOnClickListener(v -> cb.openSetPace());
            billsVal.setWhole(snap.reservedBills());
            freeVal.setWhole(snap.freeMoney());

            String perDayStr = MoneyFormat.whole(snap.pace()) + " a day";
            var cap = new SpannableStringBuilder("That's " + perDayStr);
            cap.setSpan(new StyleSpan(Typeface.BOLD), "That's ".length(), cap.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            dailyCaption.setText(cap);
            dailyCaption.setTextColor(theme.muted());
            editPlanBtn.setOnClickListener(v -> cb.openSetPace());
        }

        // Coming up bills/reminders
        addReminderBtn.setOnClickListener(v -> showAddReminderDialog(activity, today, cb));
        var upcoming = active.upcomingBills();
        if (upcoming.isEmpty()) {
            var emptyBillCard = new WorkbenchCardView(activity);
            emptyBillCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            var tv = new TextView(activity);
            tv.setText("No upcoming bills or reminders.");
            tv.setTextSize(14);
            tv.setTextColor(theme.muted());
            emptyBillCard.addView(tv);
            billsContainer.addView(emptyBillCard);
        } else {
            int limit = Math.min(upcoming.size(), 5);
            for (int i = 0; i < limit; i++) {
                var b = upcoming.get(i);
                var card = new WorkbenchCardView(activity);
                card.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
                var cLp = new LinearLayout.LayoutParams(-1, -2);
                cLp.bottomMargin = ThemeAttrs.dp(activity, 8);
                billsContainer.addView(card, cLp);

                var row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                card.addView(row);

                var badge = new LinearLayout(activity);
                badge.setOrientation(LinearLayout.VERTICAL);
                badge.setGravity(Gravity.CENTER);
                badge.setBackground(ThemeAttrs.rounded(activity, theme.surfaceRaised(), 14, theme.divider()));
                int badgeW = ThemeAttrs.dp(activity, 46);
                int badgeH = ThemeAttrs.dp(activity, 48);
                var bLp = new LinearLayout.LayoutParams(badgeW, badgeH);
                bLp.setMarginEnd(ThemeAttrs.dp(activity, 14));
                var monView = new TextView(activity);
                monView.setText(SHORT_MONTH.format(b.at()).toUpperCase(Locale.ENGLISH));
                monView.setTextSize(10);
                monView.setTextColor(theme.muted());
                badge.addView(monView);
                var dayView = new TextView(activity);
                dayView.setText(Integer.toString(b.at().getDayOfMonth()));
                dayView.setTextSize(16);
                dayView.setTypeface(Typeface.DEFAULT_BOLD);
                dayView.setTextColor(theme.ink());
                badge.addView(dayView);
                row.addView(badge, bLp);

                var mid = new LinearLayout(activity);
                mid.setOrientation(LinearLayout.VERTICAL);
                var titleView = new MoneyTextView(activity);
                titleView.setText(b.label() + (b.paise() > 0 ? " · " + MoneyFormat.wholePaise(b.paise()) : ""));
                titleView.setTextSize(16);
                titleView.setGravity(Gravity.START);
                mid.addView(titleView);

                long days = ChronoUnit.DAYS.between(today, b.at().toLocalDate());
                String inDays = days == 0 ? "today" : days == 1 ? "tomorrow" : "in " + days + " days";
                boolean reserved = daily.on("reserve", b.id());
                var sub = new TextView(activity);
                sub.setText((reserved ? "✓ Set aside · " : "") + inDays);
                sub.setTextSize(13);
                sub.setTextColor(reserved ? theme.income() : theme.muted());
                mid.addView(sub);
                row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));

                card.setOnClickListener(v -> {
                    if (b.message() != null) cb.openReminderOptions(b);
                    else cb.openSetPace();
                });
            }
            if (!messages.isEmpty()) {
                var calBtn = new Button(activity);
                calBtn.setText("View Full Reminder Calendar");
                calBtn.setAllCaps(false);
                calBtn.setTextSize(14);
                calBtn.setTextColor(theme.accent());
                calBtn.setBackgroundColor(Color.TRANSPARENT);
                calBtn.setMinimumHeight(ThemeAttrs.dp(activity, 48));
                calBtn.setStateListAnimator(null);
                calBtn.setOnClickListener(v -> cb.openReminderCalendar());
                billsContainer.addView(calBtn);
            }
        }

        // Monthly Limits card (Page 6 "Start with one" OR configured limit progress list)
        bindMonthlyLimitsCard(activity, limitsCard, theme, month, active.monthCategorySpend(), daily, cb);

        whatIfCard.setOnClickListener(v -> cb.openSavingsWhatIf());
        tripsSub.setText("Tag & split shared trips");
        tripsCard.setOnClickListener(v -> cb.openTrips());

        toolsScroll.setVisibility(View.VISIBLE);
        accountsChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        accountsChip.setOnClickListener(v -> cb.openAccounts());
        budgetsChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        budgetsChip.setOnClickListener(v -> cb.openAllBudgets());
        emisChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        emisChip.setOnClickListener(v -> cb.openExpectedEmis());

        var dedBtn = new Button(activity);
        dedBtn.setText("View Deductions & Commitments ›");
        dedBtn.setAllCaps(false);
        dedBtn.setTextSize(14);
        dedBtn.setTypeface(Typeface.DEFAULT_BOLD);
        dedBtn.setTextColor(theme.accent());
        dedBtn.setBackgroundColor(Color.TRANSPARENT);
        dedBtn.setMinimumHeight(ThemeAttrs.dp(activity, 48));
        dedBtn.setStateListAnimator(null);
        dedBtn.setOnClickListener(v -> cb.openDeductions());
        breakdownCard.addView(dedBtn);

        return root;
    }

    private static void bindMonthlyLimitsCard(
            MainActivity activity,
            WorkbenchCardView card,
            ThemeTokens theme,
            YearMonth month,
            Map<String, BigDecimal> categorySpend,
            DailyLedger daily,
            Callbacks cb
    ) {
        var hdr = new SectionLabelView(activity);
        hdr.setText("Monthly Limits");
        card.addView(hdr);

        var configured = new ArrayList<String>();
        for (String cat : daily.categories()) {
            if (daily.budget(month, cat) > 0) configured.add(cat);
        }

        if (configured.isEmpty()) {
            // Choose top spent category or Food as starter recommendation
            String starter = "Food";
            BigDecimal topAmt = BigDecimal.ZERO;
            for (var e : categorySpend.entrySet()) {
                if (!SpendingLedger.isGenericCategory(e.getKey()) && e.getValue().compareTo(topAmt) > 0) {
                    starter = e.getKey();
                    topAmt = e.getValue();
                }
            }
            final String chosenCat = starter;
            BigDecimal spentNow = categorySpend.getOrDefault(chosenCat, BigDecimal.ZERO);
            long defaultLimitRupees = Math.max(2000L, ((spentNow.longValue() / 1000L) + 2L) * 1000L);
            final long[] draftRupees = {defaultLimitRupees};

            var t = new TextView(activity);
            t.setText("Start With One");
            t.setTextSize(18);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setTextColor(theme.ink());
            t.setPadding(0, ThemeAttrs.dp(activity, 6), 0, ThemeAttrs.dp(activity, 2));
            card.addView(t);

            var sub = new TextView(activity);
            sub.setText("Pick the category you most want to watch. Add more later.");
            sub.setTextSize(14);
            sub.setTextColor(theme.muted());
            sub.setPadding(0, 0, 0, ThemeAttrs.dp(activity, 14));
            card.addView(sub);

            var row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, 0, 0, ThemeAttrs.dp(activity, 14));
            card.addView(row);

            var monogram = new TextView(activity);
            String name = daily.displayName(chosenCat);
            monogram.setText(name.isEmpty() ? "C" : name.substring(0, 1).toUpperCase(Locale.ROOT));
            monogram.setGravity(Gravity.CENTER);
            monogram.setTextSize(15);
            monogram.setTypeface(Typeface.DEFAULT_BOLD);
            monogram.setTextColor(theme.ink());
            monogram.setBackground(ThemeAttrs.rounded(activity, theme.surfaceRaised(), 99, 0));
            int mSz = ThemeAttrs.dp(activity, 40);
            var mLp = new LinearLayout.LayoutParams(mSz, mSz);
            mLp.setMarginEnd(ThemeAttrs.dp(activity, 10));
            row.addView(monogram, mLp);

            var mid = new LinearLayout(activity);
            mid.setOrientation(LinearLayout.VERTICAL);
            var cTitle = new TextView(activity);
            cTitle.setText(name);
            cTitle.setTextSize(15);
            cTitle.setTypeface(Typeface.DEFAULT_BOLD);
            cTitle.setTextColor(theme.ink());
            mid.addView(cTitle);
            var cSub = new TextView(activity);
            cSub.setText(MoneyFormat.whole(spentNow) + " so far this month");
            cSub.setTextSize(12);
            cSub.setTextColor(theme.muted());
            mid.addView(cSub);
            row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));

            var limitText = new MoneyTextView(activity);
            limitText.setText(MoneyFormat.whole(BigDecimal.valueOf(draftRupees[0])));
            limitText.setTextSize(16);
            limitText.setGravity(Gravity.CENTER);
            limitText.setPadding(ThemeAttrs.dp(activity, 8), 0, ThemeAttrs.dp(activity, 8), 0);

            var minus = stepCircle(activity, "−", theme, () -> {
                draftRupees[0] = Math.max(500L, draftRupees[0] - 500L);
                limitText.setText(MoneyFormat.whole(BigDecimal.valueOf(draftRupees[0])));
            });
            var plus = stepCircle(activity, "+", theme, () -> {
                draftRupees[0] += 500L;
                limitText.setText(MoneyFormat.whole(BigDecimal.valueOf(draftRupees[0])));
            });
            row.addView(minus);
            row.addView(limitText);
            row.addView(plus);

            var setBtn = new WorkbenchPrimaryButton(activity);
            setBtn.setText("Set " + name + " Limit");
            setBtn.setVariant(WorkbenchPrimaryButton.Variant.ROSE, theme);
            setBtn.setOnClickListener(v -> cb.saveCategoryLimit(month, chosenCat, draftRupees[0] * 100L));
            card.addView(setBtn);

            var others = new Button(activity);
            others.setText("Other Categories ›");
            others.setAllCaps(false);
            others.setTextSize(14);
            others.setTextColor(theme.muted());
            others.setBackgroundColor(Color.TRANSPARENT);
            others.setMinimumHeight(ThemeAttrs.dp(activity, 48));
            others.setStateListAnimator(null);
            others.setOnClickListener(v -> cb.openAllBudgets());
            card.addView(others);
        } else {
            for (String cat : configured) {
                long capPaise = daily.budget(month, cat);
                BigDecimal spent = categorySpend.getOrDefault(cat, BigDecimal.ZERO);
                BigDecimal cap = CategorySplit.rupees(capPaise);
                boolean over = spent.compareTo(cap) > 0;
                var row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, ThemeAttrs.dp(activity, 10), 0, ThemeAttrs.dp(activity, 4));
                var nameView = new TextView(activity);
                nameView.setText(daily.displayName(cat));
                nameView.setTextSize(15);
                nameView.setTypeface(Typeface.DEFAULT_BOLD);
                nameView.setTextColor(theme.ink());
                row.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1f));
                var amtView = new MoneyTextView(activity);
                amtView.setText(MoneyFormat.whole(spent) + " of " + MoneyFormat.whole(cap));
                amtView.setTextSize(14);
                amtView.setTextColor(over ? theme.attention() : theme.ink());
                row.addView(amtView);
                card.addView(row);

                float frac = cap.signum() <= 0 ? 1f : Math.min(1f, spent.floatValue() / cap.floatValue());
                var track = new LinearLayout(activity);
                track.setOrientation(LinearLayout.HORIZONTAL);
                track.setBackground(ThemeAttrs.rounded(activity, theme.chip(), 99, 0));
                var fill = new View(activity);
                fill.setBackground(ThemeAttrs.rounded(activity, over ? theme.attention() : theme.income(), 99, 0));
                track.addView(fill, new LinearLayout.LayoutParams(0, -1, Math.max(0.03f, frac)));
                if (frac < 1f) track.addView(new View(activity), new LinearLayout.LayoutParams(0, -1, 1f - frac));
                card.addView(track, new LinearLayout.LayoutParams(-1, ThemeAttrs.dp(activity, 6)));
            }
            var manageBtn = new Button(activity);
            manageBtn.setText("Manage Monthly Limits");
            manageBtn.setAllCaps(false);
            manageBtn.setTextSize(14);
            manageBtn.setTextColor(theme.accent());
            manageBtn.setBackgroundColor(Color.TRANSPARENT);
            manageBtn.setMinimumHeight(ThemeAttrs.dp(activity, 48));
            manageBtn.setStateListAnimator(null);
            manageBtn.setOnClickListener(v -> cb.openAllBudgets());
            card.addView(manageBtn);
        }
    }

    private static Button stepCircle(MainActivity activity, String label, ThemeTokens theme, Runnable click) {
        var btn = new Button(activity);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(18);
        btn.setTextColor(theme.ink());
        btn.setBackground(ThemeAttrs.rounded(activity, theme.surfaceRaised(), 99, theme.divider()));
        btn.setStateListAnimator(null);
        int sz = ThemeAttrs.dp(activity, 48);
        btn.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
        btn.setOnClickListener(v -> click.run());
        return btn;
    }

    private static void showAddReminderDialog(MainActivity activity, LocalDate today, Callbacks cb) {
        var box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ThemeAttrs.dp(activity, 20), ThemeAttrs.dp(activity, 8), ThemeAttrs.dp(activity, 20), 0);

        var title = new EditText(activity.dialogContext());
        title.setHint("Bill or Reminder Title (e.g. Home EMI)");
        title.setSingleLine(true);
        box.addView(title);

        var amt = new EditText(activity.dialogContext());
        amt.setHint("Amount ₹");
        amt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        box.addView(amt);

        final LocalDate[] picked = {today.plusDays(4)};
        var dateBtn = new Button(activity.dialogContext());
        dateBtn.setAllCaps(false);
        dateBtn.setText("Due Date: " + DUE_FMT.format(picked[0]));
        dateBtn.setOnClickListener(v -> {
            new DatePickerDialog(activity.dialogContext(), (p, y, m, d) -> {
                picked[0] = LocalDate.of(y, m + 1, d);
                dateBtn.setText("Due Date: " + DUE_FMT.format(picked[0]));
            }, picked[0].getYear(), picked[0].getMonthValue() - 1, picked[0].getDayOfMonth()).show();
        });
        box.addView(dateBtn);

        PrivacyDialog.builder(activity)
            .setTitle("Add Reminder")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", (d, w) -> {
                BigDecimal rupees = PaydayPlan.amount(amt.getText().toString().trim());
                cb.addManualReminder(title.getText().toString().trim(), picked[0], CategorySplit.paise(rupees));
            })
            .show();
    }
}
