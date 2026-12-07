package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;
import app.smsworkbench.core.logging.SafeLog;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Full-screen batch labeling flow matching Redesign Page 3 and Section 7.7. */
final class LabelSpendingFlow {
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private record UndoEntry(
        String label,
        DailyLedger prevDaily,
        List<PayeeRule> prevRules,
        int groupIndex
    ) {}

    private final MainActivity host;
    private final ReviewBatch batch;
    private final List<ReviewBatch.Group> allGroups;
    private final Map<String, Integer> usage;
    private final Map<String, String> dictionary;
    private DailyLedger data;
    private final FinancePanel screen;
    private final LinearLayout body;
    private final ZoneId zone = ZoneId.systemDefault();

    private final List<ReviewBatch.Group> queue = new ArrayList<>();
    private final Set<String> skippedKeys = new HashSet<>();
    private final Set<String> resolvedKeys = new HashSet<>();
    private int cursor = 0;
    private UndoEntry lastUndo;
    private boolean saving;

    LabelSpendingFlow(MainActivity host, ReviewBatch batch, List<ReviewBatch.Group> groups,
                      Map<String, Integer> usage, DailyLedger data) {
        this.host = host;
        this.batch = batch;
        this.allGroups = groups;
        this.usage = usage;
        this.data = data;
        Map<String, String> dict;
        try { dict = AutoCategorizer.loadDictionary(host.getAssets().open("merchants.json")); }
        catch (Exception failure) { SafeLog.failure("LabelSpendingFlow-site-56", failure); dict = AutoCategorizer.loadDictionary(null); }
        this.dictionary = dict;

        this.screen = new FinancePanel(host, "Label Spending");
        this.screen.headerAction("Done for Now", screen::dismiss).setTextColor(screen.theme.accent());
        this.screen.onDismiss(host::flushPendingRefresh);
        this.body = screen.body();
        screen.scroll().addView(body);
        rebuildQueue(new NotificationPreferences(host).feature("auto_categorize", true));
    }

    void open() {
        draw();
        screen.show();
    }

    private boolean isHighConfidenceObvious(ReviewBatch.Group g) {
        if (g.noNameGroup() || g.personLike() || g.items().isEmpty()) return false;
        var res = AutoCategorizer.classify(g.latest(), data, dictionary, true);
        return res.applied()
            && AutoCategorizer.CONF_HIGH.equals(res.confidence())
            && !SpendingLedger.isGenericCategory(res.category());
    }

    private void rebuildQueue(boolean autoHideObvious) {
        queue.clear();
        for (var g : allGroups) {
            if (resolvedKeys.contains(g.key())) continue;
            if (autoHideObvious && isHighConfidenceObvious(g)) continue;
            queue.add(g);
        }
        cursor = 0;
    }

    private void draw() {
        body.removeAllViews();
        View view = LayoutInflater.from(host).inflate(R.layout.screen_label_spending, body, false);
        body.addView(view);

        var theme = screen.theme;
        TextView progressText = view.findViewById(R.id.label_progress_text);
        LinearLayout progressTrack = view.findViewById(R.id.label_progress_track);
        View progressFill = view.findViewById(R.id.label_progress_fill);
        View progressRest = view.findViewById(R.id.label_progress_rest);
        WorkbenchCardView doneCard = view.findViewById(R.id.label_done_card);
        LinearLayout activeBox = view.findViewById(R.id.label_active_container);
        WorkbenchCardView groupCard = view.findViewById(R.id.label_group_card);
        TextView monogram = view.findViewById(R.id.label_group_monogram);
        TextView groupTitle = view.findViewById(R.id.label_group_title);
        TextView groupSub = view.findViewById(R.id.label_group_subtitle);
        MoneyTextView groupTotal = view.findViewById(R.id.label_group_total);
        View div1 = view.findViewById(R.id.label_div_1);
        LinearLayout latestRows = view.findViewById(R.id.label_latest_rows);
        View div2 = view.findViewById(R.id.label_div_2);
        TextView qTitle = view.findViewById(R.id.label_question_title);
        TextView qReason = view.findViewById(R.id.label_question_reason);
        WorkbenchPrimaryButton primaryBtn = view.findViewById(R.id.label_primary_btn);
        LinearLayout altRow = view.findViewById(R.id.label_alt_row);
        WorkbenchCardView autoCard = view.findViewById(R.id.label_auto_card);
        Switch autoSwitch = view.findViewById(R.id.label_auto_switch);
        WorkbenchUndoBarView undoBar = view.findViewById(R.id.label_undo_bar);

        progressTrack.setBackground(ThemeAttrs.rounded(host, theme.chip(), 99, 0));
        doneCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        groupCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        monogram.setBackground(ThemeAttrs.rounded(host, theme.surfaceRaised(), 99, theme.divider()));
        div1.setBackgroundColor(theme.divider());
        div2.setBackgroundColor(theme.divider());
        primaryBtn.setVariant(WorkbenchPrimaryButton.Variant.ROSE, theme);
        autoCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);

        // Undo bar
        if (lastUndo != null) {
            undoBar.setVisibility(View.VISIBLE);
            undoBar.bind(lastUndo.label(), theme, this::undoLastAction, () -> {
                lastUndo = null;
                undoBar.setVisibility(View.GONE);
            });
        } else {
            undoBar.setVisibility(View.GONE);
        }

        // Auto-label toggle
        var prefs = new NotificationPreferences(host);
        boolean autoOn = prefs.feature("auto_categorize", true);
        autoSwitch.setChecked(autoOn);
        autoSwitch.setOnCheckedChangeListener((btn, checked) -> {
            prefs.feature("auto_categorize", checked);
            rebuildQueue(checked);
            draw();
        });

        // Advance cursor past already-skipped or already-resolved groups
        while (cursor < queue.size() && (resolvedKeys.contains(queue.get(cursor).key()) || skippedKeys.contains(queue.get(cursor).key()))) {
            cursor++;
        }

        int totalToShow = Math.max(1, allGroups.size());
        int handledCount = Math.min(totalToShow, resolvedKeys.size() + skippedKeys.size() + 1);
        if (cursor >= queue.size()) {
            progressText.setText("Done");
            progressFill.setLayoutParams(new LinearLayout.LayoutParams(0, -1, 1f));
            progressRest.setLayoutParams(new LinearLayout.LayoutParams(0, -1, 0f));
            progressFill.setBackground(ThemeAttrs.rounded(host, theme.income(), 99, 0));

            activeBox.setVisibility(View.GONE);
            doneCard.setVisibility(View.VISIBLE);
            doneCard.removeAllViews();
            var h = new TextView(host);
            h.setText("All Caught Up");
            h.setTextSize(22);
            h.setTypeface(Typeface.DEFAULT_BOLD);
            h.setTextColor(theme.ink());
            doneCard.addView(h);
            var sub = new TextView(host);
            int hiddenAuto = 0;
            if (autoOn) for (var g : allGroups) if (!resolvedKeys.contains(g.key()) && isHighConfidenceObvious(g)) hiddenAuto++;
            sub.setText(hiddenAuto > 0
                ? "Obvious groups (" + hiddenAuto + ") are handled automatically."
                : "Everything in this batch is organized.");
            sub.setTextSize(14);
            sub.setTextColor(theme.muted());
            sub.setPadding(0, ThemeAttrs.dp(host, 4), 0, ThemeAttrs.dp(host, 14));
            doneCard.addView(sub);
            var doneBtn = new WorkbenchPrimaryButton(host);
            doneBtn.setText("Done");
            doneBtn.setVariant(WorkbenchPrimaryButton.Variant.ROSE, theme);
            doneBtn.setOnClickListener(v -> screen.dismiss());
            doneCard.addView(doneBtn);
            return;
        }

        var g = queue.get(cursor);
        int groupNumber = Math.min(queue.size(), cursor + 1);
        progressText.setText("Group " + MoneyFormat.whole(java.math.BigDecimal.valueOf(groupNumber)).replace("₹", "")
            + " of " + MoneyFormat.whole(java.math.BigDecimal.valueOf(queue.size())).replace("₹", ""));
        float frac = Math.max(0.04f, Math.min(1f, groupNumber / (float) Math.max(1, queue.size())));
        progressFill.setLayoutParams(new LinearLayout.LayoutParams(0, -1, frac));
        progressRest.setLayoutParams(new LinearLayout.LayoutParams(0, -1, Math.max(0f, 1f - frac)));
        progressFill.setBackground(ThemeAttrs.rounded(host, theme.accent(), 99, 0));

        monogram.setText(g.title().isEmpty() ? "•" : g.title().substring(0, 1).toUpperCase(Locale.ROOT));
        groupTitle.setText(g.title());
        int n = g.items().size();
        long avgPaise = n > 0 ? g.totalPaise() / n : g.totalPaise();
        groupSub.setText(n + (n == 1 ? " payment · " : " payments · about ") + MoneyFormat.wholePaise(avgPaise) + " each");
        groupTotal.setWhole(CategorySplit.rupees(g.totalPaise()));

        // Latest 3 items sorted newest first
        var sorted = new ArrayList<>(g.items());
        sorted.sort((a, b) -> Long.compare(b.date, a.date));
        for (var m : sorted.subList(0, Math.min(3, sorted.size()))) {
            var r = new LinearLayout(host);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setPadding(0, ThemeAttrs.dp(host, 4), 0, ThemeAttrs.dp(host, 4));
            var dView = new TextView(host);
            dView.setText(SHORT_DATE.format(Instant.ofEpochMilli(m.date).atZone(zone)));
            dView.setTextSize(14);
            dView.setTextColor(theme.muted());
            r.addView(dView, new LinearLayout.LayoutParams(0, -2, 1f));
            var aView = new MoneyTextView(host);
            aView.setCompactPaise(CategorySplit.paise(host.adjustments.expense(m)));
            aView.setTextSize(14);
            aView.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            r.addView(aView);
            latestRows.addView(r);
        }

        // Suggestion & Primary CTA
        String suggested = g.suggestedCategory() != null && !g.suggestedCategory().isEmpty()
            && !SpendingLedger.isGenericCategory(g.suggestedCategory())
            ? g.suggestedCategory() : topFallbackCategory(g);
        String dispCat = data.displayName(suggested);
        qTitle.setText(g.personLike() ? "What Was This Payment?" : "Is This " + dispCat + "?");
        qReason.setText(g.suggestionReason().isEmpty()
            ? (g.personLike() ? "Looks like a person name. Label as transfer or choose a category."
                : "Guessed from the merchant and your rules.")
            : g.suggestionReason());

        primaryBtn.setText(n == 1 ? "Yes, " + dispCat : "Yes, " + dispCat + " · Label All " + n);
        primaryBtn.setOnClickListener(v -> applyCategoryToGroup(g, suggested));

        // Quick alternatives (top 2 excluding suggested) + Other... + Not a Spend + Skip
        var alts = pickAlternatives(suggested);
        int gap = ThemeAttrs.dp(host, 8);
        for (String altId : alts) {
            var chip = new WorkbenchChipView(host);
            chip.setText(data.displayName(altId));
            chip.setChipState(WorkbenchChipView.State.NORMAL, theme);
            chip.setOnClickListener(v -> applyCategoryToGroup(g, altId));
            var lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginEnd(gap);
            altRow.addView(chip, lp);
        }
        var otherChip = new WorkbenchChipView(host);
        otherChip.setText("Other…");
        otherChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        otherChip.setOnClickListener(v -> chooseOtherCategory(g));
        var oLp = new LinearLayout.LayoutParams(-2, -2);
        oLp.setMarginEnd(gap);
        altRow.addView(otherChip, oLp);

        var notSpendChip = new WorkbenchChipView(host);
        notSpendChip.setText("Not a Spend");
        notSpendChip.setChipState(WorkbenchChipView.State.NORMAL, theme);
        notSpendChip.setOnClickListener(v -> markGroupNotSpend(g));
        var nLp = new LinearLayout.LayoutParams(-2, -2);
        nLp.setMarginEnd(gap);
        altRow.addView(notSpendChip, nLp);

        var skipBtn = new Button(host);
        skipBtn.setText("Skip");
        skipBtn.setAllCaps(false);
        skipBtn.setTextSize(14);
        skipBtn.setTextColor(theme.muted());
        skipBtn.setBackgroundColor(Color.TRANSPARENT);
        skipBtn.setMinimumWidth(ThemeAttrs.dp(host, 48));
        skipBtn.setMinimumHeight(ThemeAttrs.dp(host, 48));
        skipBtn.setStateListAnimator(null);
        skipBtn.setOnClickListener(v -> {
            skippedKeys.add(g.key());
            cursor++;
            draw();
        });
        altRow.addView(skipBtn);
    }

    private String topFallbackCategory(ReviewBatch.Group g) {
        if ("UPI".equalsIgnoreCase(g.methodLabel())) return "Food";
        return "Shopping";
    }

    private List<String> pickAlternatives(String excludeCat) {
        var ranked = new ArrayList<String>();
        for (String id : data.categories()) {
            if (!id.equals(excludeCat) && !SpendingLedger.isGenericCategory(id)) ranked.add(id);
        }
        ranked.sort((a, b) -> Integer.compare(usage.getOrDefault(b, 0), usage.getOrDefault(a, 0)));
        return ranked.subList(0, Math.min(2, ranked.size()));
    }

    private void chooseOtherCategory(ReviewBatch.Group g) {
        var cats = new ArrayList<String>(data.categories());
        String[] labels = cats.stream().map(data::displayName).toArray(String[]::new);
        PrivacyDialog.builder(host)
            .setTitle("Choose Category for " + g.title())
            .setItems(labels, (d, which) -> applyCategoryToGroup(g, cats.get(which)))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void applyCategoryToGroup(ReviewBatch.Group g, String categoryId) {
        if (saving) return;
        saving = true;
        final DailyLedger prevDaily = data;
        final List<PayeeRule> prevRules = Collections.emptyList();
        final int prevIdx = cursor;
        String pKey = !g.noNameGroup() ? PayeeRule.normalizeKey(g.title()) : "";
        PayeeRule rule = pKey.isEmpty() ? null : new PayeeRule(pKey, FlowType.SPEND, categoryId, System.currentTimeMillis());

        host.runBatchLabelSave(g.items(), FlowType.SPEND, categoryId, rule, g.minDate(), g.noNameGroup() ? null : g.title(), updatedDaily -> {
            saving = false;
            data = updatedDaily;
            resolvedKeys.add(g.key());
            lastUndo = new UndoEntry(g.title() + " → " + data.displayName(categoryId), prevDaily, prevRules, prevIdx);
            cursor++;
            draw();
        }, () -> saving = false);
    }

    private void markGroupNotSpend(ReviewBatch.Group g) {
        if (saving) return;
        saving = true;
        final DailyLedger prevDaily = data;
        final int prevIdx = cursor;
        String pKey = !g.noNameGroup() ? PayeeRule.normalizeKey(g.title()) : "";
        PayeeRule rule = pKey.isEmpty() ? null : new PayeeRule(pKey, FlowType.EXCLUDED, null, System.currentTimeMillis());

        host.runBatchLabelSave(g.items(), FlowType.EXCLUDED, null, rule, 0L, null, updatedDaily -> {
            saving = false;
            data = updatedDaily;
            resolvedKeys.add(g.key());
            lastUndo = new UndoEntry(g.title() + " → Not Spending", prevDaily, Collections.emptyList(), prevIdx);
            cursor++;
            draw();
        }, () -> saving = false);
    }

    private void undoLastAction() {
        if (lastUndo == null || saving) return;
        saving = true;
        var entry = lastUndo;
        host.restoreBatchLabelSave(entry.prevDaily(), restored -> {
            saving = false;
            data = restored;
            lastUndo = null;
            // Re-open reverted group if present
            if (entry.groupIndex() >= 0 && entry.groupIndex() < queue.size()) {
                resolvedKeys.remove(queue.get(entry.groupIndex()).key());
                cursor = entry.groupIndex();
            }
            Toast.makeText(host, "Undid Batch Label", Toast.LENGTH_SHORT).show();
            draw();
        }, () -> saving = false);
    }
}
