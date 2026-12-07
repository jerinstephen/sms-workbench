package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.app.DatePickerDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Binds res/layout/screen_set_pace.xml matching Redesign Page 8 and Section 7.8 rules. */
final class SetPaceSheetBinder {
    interface OnSave {
        void save(LocalDate payday, BigDecimal goal, BigDecimal extraBills, String overrideBalance,
                  String income, String cardBudget, String upiShare, Set<String> checkedBills,
                  Set<String> allCandidateBillIds);
    }

    private static final DateTimeFormatter PICKED_DATE = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter BILL_DUE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);

    private SetPaceSheetBinder() {}

    static View inflateAndBind(
            MainActivity activity,
            LinearLayout container,
            ThemeTokens theme,
            DailyLedger daily,
            List<Ledger.Message> messages,
            List<BankBalances.History> balances,
            ZoneId zone,
            OnSave onSave
    ) {
        View root = LayoutInflater.from(activity).inflate(R.layout.screen_set_pace, container, false);
        WorkbenchCardView q1 = root.findViewById(R.id.pace_q1_card);
        LinearLayout datePickerBtn = root.findViewById(R.id.pace_date_picker);
        TextView dateText = root.findViewById(R.id.pace_date_text);
        TextView daysText = root.findViewById(R.id.pace_days_text);
        WorkbenchCardView q2 = root.findViewById(R.id.pace_q2_card);
        LinearLayout savingsChipsRow = root.findViewById(R.id.pace_savings_chips);
        EditText savingsOtherInput = root.findViewById(R.id.pace_savings_other);
        WorkbenchCardView q3 = root.findViewById(R.id.pace_q3_card);
        LinearLayout billsList = root.findViewById(R.id.pace_bills_list);
        TextView billsEmpty = root.findViewById(R.id.pace_bills_empty);
        LinearLayout moreToggle = root.findViewById(R.id.pace_more_toggle);
        ImageView moreChev = root.findViewById(R.id.pace_more_chev);
        WorkbenchCardView moreCard = root.findViewById(R.id.pace_more_card);
        EditText extraBillsInput = root.findViewById(R.id.pace_extra_bills);
        EditText overrideBalInput = root.findViewById(R.id.pace_override_balance);
        EditText incomeInput = root.findViewById(R.id.pace_income_input);
        EditText cardBudgetInput = root.findViewById(R.id.pace_card_budget_input);
        EditText upiShareInput = root.findViewById(R.id.pace_upi_share_input);
        WorkbenchCardView previewCard = root.findViewById(R.id.pace_preview_card);
        MoneyTextView previewAmount = root.findViewById(R.id.pace_preview_amount);
        TextView previewFormula = root.findViewById(R.id.pace_preview_formula);
        WorkbenchPrimaryButton saveBtn = root.findViewById(R.id.pace_save_btn);

        q1.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        q2.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        q3.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        moreCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        previewCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        datePickerBtn.setBackground(ThemeAttrs.rounded(activity, theme.surfaceRaised(), 16, theme.divider()));
        moreChev.setColorFilter(theme.muted());
        previewAmount.setTextColor(theme.income());
        saveBtn.setVariant(WorkbenchPrimaryButton.Variant.ROSE, theme);

        LocalDate today = LocalDate.now(zone);
        LocalDate initialDate;
        try {
            String raw = daily.get("payday:date");
            initialDate = raw.isEmpty() ? PaydayPlan.autoPayday(messages, today, zone) : LocalDate.parse(raw);
            if (!initialDate.isAfter(today)) initialDate = PaydayPlan.autoPayday(messages, today, zone);
        } catch (Exception invalid) {
            initialDate = today.plusDays(27);
        }
        final LocalDate[] selectedPayday = {initialDate};

        BigDecimal initialGoal = PaydayPlan.amount(daily.get("payday:goal")).max(BigDecimal.ZERO);
        final BigDecimal[] selectedGoal = {initialGoal};
        final boolean[] usingOtherGoal = {
            initialGoal.compareTo(BigDecimal.ZERO) != 0
                && initialGoal.compareTo(new BigDecimal("2000")) != 0
                && initialGoal.compareTo(new BigDecimal("5000")) != 0
        };

        extraBillsInput.setText(daily.get("payday:bills"));
        overrideBalInput.setText(daily.get("payday:balance"));
        incomeInput.setText(daily.get("payday:income"));
        cardBudgetInput.setText(daily.get("payday:card_budget"));
        upiShareInput.setText(daily.get("payday:upi_share"));
        if (usingOtherGoal[0]) {
            savingsOtherInput.setVisibility(View.VISIBLE);
            savingsOtherInput.setText(initialGoal.stripTrailingZeros().toPlainString());
        }

        BigDecimal detectedBal = PaydayPlan.latestReportedBalanceOf(balances);
        var allBills = DueReminder.all(messages, daily);
        var checkedBillIds = new HashSet<String>();
        var shownBillIds = new HashSet<String>();
        for (var b : allBills) {
            if (b.paise() > 0 && !b.closed(daily) && !b.at().toLocalDate().isBefore(today)) {
                shownBillIds.add(b.id());
                if (daily.on("reserve", b.id())) checkedBillIds.add(b.id());
            }
        }

        final Runnable[] refreshPreviewRef = new Runnable[1];
        Runnable refreshBills = () -> {
            billsList.removeAllViews();
            int shown = 0;
            for (var b : allBills) {
                if (b.paise() <= 0 || b.closed(daily) || b.at().toLocalDate().isBefore(today)
                        || b.at().toLocalDate().isAfter(selectedPayday[0])) continue;
                shown++;
                var row = new CheckBox(activity.dialogContext());
                row.setMinHeight(ThemeAttrs.dp(activity, 48));
                row.setText(b.label() + " · " + MoneyFormat.wholePaise(b.paise())
                    + "\nDue " + BILL_DUE.format(b.at().toLocalDate()));
                row.setTextColor(theme.ink());
                row.setChecked(checkedBillIds.contains(b.id()));
                row.setOnCheckedChangeListener((btn, checked) -> {
                    if (checked) checkedBillIds.add(b.id());
                    else checkedBillIds.remove(b.id());
                    refreshPreviewRef[0].run();
                });
                billsList.addView(row);
            }
            billsEmpty.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
        };

        Runnable rebuildSavingsChips = new Runnable() {
            @Override public void run() {
                savingsChipsRow.removeAllViews();
                int gap = ThemeAttrs.dp(activity, 8);
                long[] presets = {0L, 2000L, 5000L};
                for (long preset : presets) {
                    var chip = new WorkbenchChipView(activity);
                    chip.setText(MoneyFormat.whole(BigDecimal.valueOf(preset)));
                    boolean active = !usingOtherGoal[0] && selectedGoal[0].compareTo(BigDecimal.valueOf(preset)) == 0;
                    chip.setChipState(active ? WorkbenchChipView.State.ACTIVE : WorkbenchChipView.State.NORMAL, theme);
                    chip.setOnClickListener(v -> {
                        usingOtherGoal[0] = false;
                        selectedGoal[0] = BigDecimal.valueOf(preset);
                        savingsOtherInput.setVisibility(View.GONE);
                        this.run();
                        refreshPreviewRef[0].run();
                    });
                    var lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.setMarginEnd(gap);
                    savingsChipsRow.addView(chip, lp);
                }
                var otherChip = new WorkbenchChipView(activity);
                otherChip.setText("Other");
                otherChip.setChipState(usingOtherGoal[0] ? WorkbenchChipView.State.ACTIVE : WorkbenchChipView.State.NORMAL, theme);
                otherChip.setOnClickListener(v -> {
                    usingOtherGoal[0] = true;
                    savingsOtherInput.setVisibility(View.VISIBLE);
                    savingsOtherInput.requestFocus();
                    this.run();
                });
                savingsChipsRow.addView(otherChip);
            }
        };

        refreshPreviewRef[0] = () -> {
            long daysLeft = Math.max(1L, ChronoUnit.DAYS.between(today, selectedPayday[0]));
            dateText.setText(PICKED_DATE.format(selectedPayday[0]));
            daysText.setText("in " + daysLeft + (daysLeft == 1 ? " day" : " days"));

            String balTxt = overrideBalInput.getText().toString().trim();
            BigDecimal bal = balTxt.isEmpty() ? detectedBal : PaydayPlan.amount(balTxt);
            BigDecimal billsTotal = PaydayPlan.amount(extraBillsInput.getText().toString().trim()).max(BigDecimal.ZERO);
            for (var b : allBills) {
                if (checkedBillIds.contains(b.id()) && !b.closed(daily)
                        && !b.at().toLocalDate().isBefore(today) && !b.at().toLocalDate().isAfter(selectedPayday[0])) {
                    billsTotal = billsTotal.add(CategorySplit.rupees(b.paise()));
                }
            }
            BigDecimal goal = usingOtherGoal[0]
                ? PaydayPlan.amount(savingsOtherInput.getText().toString().trim()).max(BigDecimal.ZERO)
                : selectedGoal[0];
            BigDecimal free = bal.subtract(billsTotal).subtract(goal).max(BigDecimal.ZERO);
            BigDecimal perDay = free.divide(BigDecimal.valueOf(daysLeft), 2, RoundingMode.DOWN);

            previewAmount.setText(MoneyFormat.whole(perDay));
            previewFormula.setText(MoneyFormat.whole(bal) + " − " + MoneyFormat.whole(billsTotal)
                + " bills − " + MoneyFormat.whole(goal) + " savings = " + MoneyFormat.whole(free)
                + ", spread over " + daysLeft + (daysLeft == 1 ? " day" : " days"));
        };

        datePickerBtn.setOnClickListener(v -> {
            LocalDate cur = selectedPayday[0];
            var dp = new DatePickerDialog(activity.dialogContext(), (picker, y, m, d) -> {
                LocalDate picked = LocalDate.of(y, m + 1, d);
                if (!picked.isAfter(today)) {
                    android.widget.Toast.makeText(activity, "Choose a future payday date.", android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                selectedPayday[0] = picked;
                refreshBills.run();
                refreshPreviewRef[0].run();
            }, cur.getYear(), cur.getMonthValue() - 1, cur.getDayOfMonth());
            dp.getDatePicker().setMinDate(today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
            dp.show();
        });

        moreToggle.setOnClickListener(v -> {
            boolean open = moreCard.getVisibility() == View.VISIBLE;
            moreCard.setVisibility(open ? View.GONE : View.VISIBLE);
            moreChev.setRotation(open ? 0f : 180f);
        });

        TextWatcher liveWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                refreshPreviewRef[0].run();
            }
            @Override public void afterTextChanged(Editable s) {}
        };
        savingsOtherInput.addTextChangedListener(liveWatcher);
        extraBillsInput.addTextChangedListener(liveWatcher);
        overrideBalInput.addTextChangedListener(liveWatcher);

        rebuildSavingsChips.run();
        refreshBills.run();
        refreshPreviewRef[0].run();

        saveBtn.setOnClickListener(v -> {
            String shareStr = upiShareInput.getText().toString().trim();
            if (!shareStr.isEmpty()) {
                try {
                    int pct = Integer.parseInt(shareStr);
                    if (pct < 0 || pct > 100) {
                        upiShareInput.setError("Enter 0 to 100");
                        return;
                    }
                } catch (NumberFormatException e) {
                    upiShareInput.setError("Enter a number");
                    return;
                }
            }
            BigDecimal goal = usingOtherGoal[0]
                ? PaydayPlan.amount(savingsOtherInput.getText().toString().trim()).max(BigDecimal.ZERO)
                : selectedGoal[0];
            BigDecimal extraBills = PaydayPlan.amount(extraBillsInput.getText().toString().trim()).max(BigDecimal.ZERO);
            onSave.save(
                selectedPayday[0],
                goal,
                extraBills,
                overrideBalInput.getText().toString().trim(),
                incomeInput.getText().toString().trim(),
                cardBudgetInput.getText().toString().trim(),
                shareStr,
                checkedBillIds,
                shownBillIds
            );
        });

        return root;
    }
}
