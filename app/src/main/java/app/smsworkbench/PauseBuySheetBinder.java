package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Bottom sheet matching Redesign Page 2 ("Before you buy") and Section 7.2. */
final class PauseBuySheetBinder {
    interface Callbacks {
        void onRemindTomorrow(String name, long paise);
        void onSkipIt(String name, long paise);
        void onResolveWaiting(WaitListStore.Item item, boolean skipped);
    }

    private PauseBuySheetBinder() {}

    static void open(
            MainActivity activity,
            ThemeTokens theme,
            PaydayPlan.PaceSnapshot snap,
            List<WaitListStore.Item> waitingItems,
            PriceInTerms.Config terms,
            Callbacks cb
    ) {
        var dialog = activity.privateDialog();
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        View root = LayoutInflater.from(activity).inflate(R.layout.sheet_pause_buy, null, false);
        LinearLayout sheetRoot = root.findViewById(R.id.pause_sheet_root);
        View handle = root.findViewById(R.id.pause_drag_handle);
        Button closeBtn = root.findViewById(R.id.pause_close_btn);
        EditText itemInput = root.findViewById(R.id.pause_item_input);
        LinearLayout amountBox = root.findViewById(R.id.pause_amount_box);
        EditText amountInput = root.findViewById(R.id.pause_amount_input);
        WorkbenchCardView impactCard = root.findViewById(R.id.pause_impact_card);
        MoneyTextView headline = root.findViewById(R.id.pause_impact_headline);
        LinearLayout barRow = root.findViewById(R.id.pause_impact_bar);
        View barFits = root.findViewById(R.id.pause_bar_fits);
        View barExcess = root.findViewById(R.id.pause_bar_excess);
        LinearLayout labelsRow = root.findViewById(R.id.pause_impact_labels);
        MoneyTextView fitsText = root.findViewById(R.id.pause_fits_text);
        MoneyTextView excessText = root.findViewById(R.id.pause_excess_text);
        WorkbenchPrimaryButton remindBtn = root.findViewById(R.id.pause_remind_btn);
        WorkbenchPrimaryButton skipBtn = root.findViewById(R.id.pause_skip_btn);
        WorkbenchPrimaryButton buyNowBtn = root.findViewById(R.id.pause_buy_now_btn);
        LinearLayout waitingSec = root.findViewById(R.id.pause_waiting_section);
        LinearLayout waitingList = root.findViewById(R.id.pause_waiting_list);

        // Theme tokens
        sheetRoot.setBackground(ThemeAttrs.rounded(activity, theme.surface(), 24, theme.divider()));
        handle.setBackground(ThemeAttrs.rounded(activity, theme.chip(), 99, 0));
        closeBtn.setBackground(ThemeAttrs.rounded(activity, theme.surfaceRaised(), 99, 0));
        closeBtn.setTextColor(theme.ink());
        itemInput.setBackground(ThemeAttrs.rounded(activity, theme.surfaceRaised(), 16, theme.divider()));
        amountBox.setBackground(ThemeAttrs.rounded(activity, theme.surfaceRaised(), 16, theme.divider()));
        impactCard.setVariant(WorkbenchCardView.VARIANT_RAISED, theme);
        fitsText.setTextColor(theme.income());
        excessText.setTextColor(theme.attention());
        remindBtn.setVariant(WorkbenchPrimaryButton.Variant.ROSE, theme);
        skipBtn.setVariant(WorkbenchPrimaryButton.Variant.OUTLINED_OK, theme);
        buyNowBtn.setVariant(WorkbenchPrimaryButton.Variant.TEXT_MUTED, theme);

        var termsLine=new TextView(activity);termsLine.setTextColor(theme.muted());impactCard.addView(termsLine);
        if(WidgetPrivacy.hideAmountsSetting(activity))amountInput.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        Runnable updatePreview = () -> {
            BigDecimal amt = PaydayPlan.amount(amountInput.getText().toString().replace(",", "").trim());
            termsLine.setText(WidgetPrivacy.hideAmountsSetting(activity)?"":PriceInTerms.of(amt,terms).line());
            if (amt.signum() <= 0) {
                if (snap == null || !snap.hasPayday()) {
                    headline.setText("Enter an amount to pause before deciding.");
                } else if (snap.leftToday().signum() >= 0) {
                    headline.setText(MoneyFormat.whole(snap.leftToday()) + " left in today's pace");
                } else {
                    headline.setText(MoneyFormat.whole(snap.leftToday().abs()) + " past today's pace");
                }
                headline.setTextColor(theme.ink());
                barRow.setVisibility(View.GONE);
                labelsRow.setVisibility(View.GONE);
                skipBtn.setText("I'll Skip It");
                return;
            }

            skipBtn.setText("I'll Skip It · Count " + MoneyFormat.whole(amt) + " as Saved");

            if (snap == null || !snap.hasPayday() || snap.pace().signum() <= 0) {
                headline.setText(MoneyFormat.whole(amt) + " paused for tomorrow");
                barRow.setVisibility(View.GONE);
                labelsRow.setVisibility(View.GONE);
                return;
            }

            BigDecimal left = snap.leftToday().max(BigDecimal.ZERO);
            BigDecimal fits = amt.min(left);
            BigDecimal excess = amt.subtract(fits).max(BigDecimal.ZERO);

            BigDecimal days = amt.divide(snap.pace(), 1, RoundingMode.HALF_UP);
            String daysBold = days.compareTo(BigDecimal.ONE) <= 0
                ? (fits.compareTo(amt) == 0 ? "Fits within today" : "About 1 day")
                : (days.stripTrailingZeros().scale() <= 0 ? days.toBigInteger().toString() : days.toPlainString()) + " days";
            if (fits.compareTo(amt) == 0 && amt.compareTo(left) <= 0) {
                headline.setText("Fits in today's pace · " + MoneyFormat.whole(left.subtract(amt)) + " left");
                headline.setTextColor(theme.income());
            } else {
                var sb = new SpannableStringBuilder(daysBold + " of your daily pace");
                sb.setSpan(new StyleSpan(Typeface.BOLD), 0, daysBold.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                headline.setText(sb);
                headline.setTextColor(theme.ink());
            }

            barRow.setVisibility(View.VISIBLE);
            labelsRow.setVisibility(View.VISIBLE);
            float fW = fits.floatValue();
            float eW = excess.floatValue();
            if (fW + eW <= 0f) {
                fW = 0f;
                eW = 1f;
            }
            barFits.setLayoutParams(new LinearLayout.LayoutParams(0, -1, Math.max(0f, fW)));
            barExcess.setLayoutParams(new LinearLayout.LayoutParams(0, -1, Math.max(0f, eW)));
            barFits.setBackground(ThemeAttrs.rounded(activity, theme.income(), 99, 0));
            barExcess.setBackground(ThemeAttrs.rounded(activity, theme.attention(), 99, 0));

            fitsText.setText(MoneyFormat.whole(fits) + " fits today");
            excessText.setText(MoneyFormat.whole(excess) + " doesn't");
            excessText.setVisibility(excess.signum() > 0 ? View.VISIBLE : View.GONE);
        };

        amountInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { updatePreview.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        updatePreview.run();

        closeBtn.setOnClickListener(v -> dialog.dismiss());
        buyNowBtn.setOnClickListener(v -> dialog.dismiss());

        remindBtn.setOnClickListener(v -> {
            BigDecimal amt = PaydayPlan.amount(amountInput.getText().toString().replace(",", "").trim());
            if (amt.signum() <= 0) {
                android.widget.Toast.makeText(activity,"Enter a positive amount.",android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            cb.onRemindTomorrow(itemInput.getText().toString().trim(), CategorySplit.paise(amt));
        });

        skipBtn.setOnClickListener(v -> {
            BigDecimal amt = PaydayPlan.amount(amountInput.getText().toString().replace(",", "").trim());
            if (amt.signum() <= 0) {
                android.widget.Toast.makeText(activity,"Enter a positive amount.",android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            cb.onSkipIt(itemInput.getText().toString().trim(), CategorySplit.paise(amt));
        });

        if (waitingItems != null && !waitingItems.isEmpty()) {
            waitingSec.setVisibility(View.VISIBLE);
            for (var it : waitingItems) {
                var card = new WorkbenchCardView(activity);
                card.setVariant(WorkbenchCardView.VARIANT_RAISED, theme);
                var cLp = new LinearLayout.LayoutParams(-1, -2);
                cLp.bottomMargin = ThemeAttrs.dp(activity, 8);
                waitingList.addView(card, cLp);

                var row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                var nameView = new TextView(activity);
                nameView.setText(it.name() + " · " + MoneyFormat.wholePaise(it.amountPaise()));
                nameView.setTextSize(14);
                nameView.setTypeface(Typeface.DEFAULT_BOLD);
                nameView.setTextColor(theme.ink());
                row.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1f));

                var skipChip = new WorkbenchChipView(activity);
                skipChip.setText("Skipped");
                skipChip.setChipState(WorkbenchChipView.State.ACTIVE, theme);
                skipChip.setOnClickListener(v -> {
                    dialog.dismiss();
                    cb.onResolveWaiting(it, true);
                });
                var sLp = new LinearLayout.LayoutParams(-2, -2);
                sLp.setMarginEnd(ThemeAttrs.dp(activity, 6));
                row.addView(skipChip, sLp);

                var boughtChip = new WorkbenchChipView(activity);
                boughtChip.setText("Bought");
                boughtChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
                boughtChip.setOnClickListener(v -> {
                    dialog.dismiss();
                    cb.onResolveWaiting(it, false);
                });
                row.addView(boughtChip);
                card.addView(row);
                if(!WidgetPrivacy.hideAmountsSetting(activity)){var perspective=new TextView(activity);perspective.setText(PriceInTerms.of(BigDecimal.valueOf(it.amountPaise(),2),terms).line());perspective.setTextColor(theme.muted());card.addView(perspective);}
            }
        }

        var scroll = new ScrollView(activity);
        scroll.addView(root);
        dialog.setContentView(scroll);
        var win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setGravity(Gravity.BOTTOM);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            if (!activity.screenshotsAllowed()) win.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        var masking=new ScreenAmountPrivacy();root.getViewTreeObserver().addOnGlobalLayoutListener(()->masking.apply(root,WidgetPrivacy.hideAmountsSetting(activity)));
        dialog.show();
        if (win != null) win.setLayout(-1, -2);
    }
}
