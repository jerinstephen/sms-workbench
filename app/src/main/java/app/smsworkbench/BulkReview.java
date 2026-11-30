package app.smsworkbench;

import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

final class BulkReview {
    private static final DateTimeFormatter MONTH_YEAR = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    private final MainActivity host;
    private final FinancePanel screen;
    private final LinearLayout body;
    private final ReviewBatch batch;
    private DailyLedger data;
    private final List<ReviewBatch.Group> groups;
    private final Map<String, Integer> usage;
    private final Set<Integer> skippedGroups = new LinkedHashSet<>();

    private enum Mode { OVERVIEW, GROUP, ONE_BY_ONE, SUMMARY }
    private Mode mode = Mode.OVERVIEW;
    private int groupIndex;
    private int singleIndex;
    private int categorizedCount;
    private DailyLedger lastBackup;
    private int lastBatchCount;
    private boolean saving;
    private final Map<String, DirectVendorCategorizer.Suggestion> aiSuggestions = new LinkedHashMap<>();
    private final ExecutorService aiExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean aiCancelled = new AtomicBoolean(false);
    private boolean aiRunning;
    private int aiTotalVendors;

    BulkReview(MainActivity host, ReviewBatch batch, DailyLedger data) {
        this.host = host;
        this.batch = batch;
        this.data = data;
        this.groups = batch.groups(data, host.adjustments);
        this.usage = ReviewBatch.categoryUsage(host.messages, data, host.adjustments);
        this.screen = new FinancePanel(host, "Review Spending");
        this.body = screen.body();
        screen.scroll().addView(body);
    }

    void open() {
        draw();
        screen.show();
    }

    private void draw() {
        body.removeAllViews();
        if (groups.isEmpty() || mode == Mode.SUMMARY) {
            drawSummary();
            return;
        }
        switch (mode) {
            case OVERVIEW -> drawOverview();
            case GROUP -> drawGroup();
            case ONE_BY_ONE -> drawOneByOne();
            case SUMMARY -> drawSummary();
        }
    }

    private void drawOverview() {
        int totalPayments = batch.pending.size();
        int totalGroups = groups.size();

        var hero = screen.card(body, screen.theme.surface());
        screen.text(hero, "Waiting for a Category", 13, screen.theme.muted(), true);
        screen.text(hero, totalPayments + (totalPayments == 1 ? " Payment" : " Payments"), 26, screen.theme.ink(), true);
        screen.text(hero, "We grouped them by sender and merchant. Decide once per group, and every payment in it follows.",
            13, screen.theme.muted(), false);
        var pill = new TextView(host.dialogContext());
        pill.setText(totalGroups + (totalGroups == 1 ? " Decision" : " Decisions") + " Instead of " + totalPayments + " Taps");
        pill.setTextSize(12);
        pill.setTextColor(screen.theme.income());
        pill.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        pill.setPadding(screen.dp(12), screen.dp(6), screen.dp(12), screen.dp(6));
        pill.setBackground(pillBg(screen.theme.tint()));
        var pillLp = new LinearLayout.LayoutParams(-2, -2);
        pillLp.topMargin = screen.dp(8);
        hero.addView(pill, pillLp);

        screen.gap(body, 6);
        if (host.directModels != null && host.directModels.active()) {
            if (aiRunning) {
                var progressCard = screen.card(body, screen.theme.tint());
                var pRow = screen.row();
                progressCard.addView(pRow);
                screen.text(pRow, "Asking about " + aiTotalVendors + " vendors...", 13, screen.theme.ink(), true)
                    .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                screen.action(pRow, "Cancel", () -> {
                    aiCancelled.set(true);
                    aiRunning = false;
                    draw();
                });
            } else {
                var suggestBtn = screen.action(body, "Suggest with AI", this::runAiSuggestions);
                suggestBtn.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
                screen.gap(body, 4);
            }
        }
        screen.text(body, "Biggest Groups First", 14, screen.theme.ink(), true);

        int limit = Math.min(groups.size(), 12);
        for (int i = 0; i < limit; i++) {
            final int idx = i;
            var g = groups.get(i);
            var rowCard = screen.card(body, screen.theme.surface());
            var row = screen.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            rowCard.addView(row);

            var badge = new TextView(host.dialogContext());
            badge.setText(Integer.toString(g.items().size()));
            badge.setTextSize(12);
            badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            badge.setTextColor(screen.theme.accent());
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(pillBg(screen.theme.tint()));
            badge.setPadding(screen.dp(10), screen.dp(6), screen.dp(10), screen.dp(6));
            var badgeLp = new LinearLayout.LayoutParams(-2, -2);
            badgeLp.setMarginEnd(screen.dp(10));
            row.addView(badge, badgeLp);

            var mid = new LinearLayout(host.dialogContext());
            mid.setOrientation(LinearLayout.VERTICAL);
            screen.text(mid, g.title(), 15, screen.theme.ink(), true);
            var ai = g.merchantUnknown() ? null : aiSuggestions.get(DirectVendorCategorizer.sanitizeVendor(g.title()));
            String sub = ai != null ? "Suggested by AI · " + data.displayName(ai.category())
                : (g.merchantUnknown() ? g.methodLabel() + " Payments" : "Suggested: " + data.displayName(g.suggestedCategory()));
            screen.text(mid, sub, 12, ai != null ? screen.theme.accent() : screen.theme.muted(), ai != null);
            row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));

            screen.text(row, Trip.money(g.totalPaise()), 14, screen.theme.ink(), true);
            rowCard.setClickable(true);
            rowCard.setOnClickListener(v -> {
                groupIndex = idx;
                mode = Mode.GROUP;
                draw();
            });
        }

        screen.gap(body, 8);
        screen.action(body, "Start With the Biggest Group", () -> {
            groupIndex = 0;
            mode = Mode.GROUP;
            draw();
        });
        screen.text(body, "Your progress saves as you go. Leave any time.", 12, screen.theme.muted(), false);
    }

    private void runAiSuggestions() {
        var vendors = DirectVendorCategorizer.collectVendors(batch, data, host.adjustments);
        if (vendors.isEmpty()) {
            Toast.makeText(host, "No vendor names available to ask AI about.", Toast.LENGTH_SHORT).show();
            return;
        }
        aiCancelled.set(false);
        aiRunning = true;
        aiTotalVendors = vendors.size();
        draw();
        var categories = data.categories();
        aiExecutor.execute(() -> {
            try {
                String apiKey = host.directModels.apiKey();
                String model = host.directModels.model();
                var results = DirectOpenAiClient.suggestCategories(apiKey, model, vendors, categories, aiCancelled, null);
                host.runOnUiThread(() -> {
                    aiRunning = false;
                    if (!aiCancelled.get()) {
                        aiSuggestions.clear();
                        aiSuggestions.putAll(results);
                        Toast.makeText(host, results.isEmpty() ? "AI returned no category suggestions."
                            : "Suggested categories for " + results.size() + " vendors.", Toast.LENGTH_SHORT).show();
                    }
                    draw();
                });
            } catch (Exception err) {
                host.runOnUiThread(() -> {
                    aiRunning = false;
                    if (!aiCancelled.get()) {
                        Toast.makeText(host, err.getMessage() == null ? "AI request failed." : err.getMessage(), Toast.LENGTH_LONG).show();
                    }
                    draw();
                });
            }
        });
    }

    private void drawGroup() {
        if (groupIndex >= groups.size()) {
            mode = Mode.SUMMARY;
            draw();
            return;
        }
        var g = groups.get(groupIndex);
        screen.text(body, "Group " + (groupIndex + 1) + " of " + groups.size() + " · Biggest First", 12, screen.theme.muted(), true);

        var card = screen.card(body, screen.theme.surface());
        var header = screen.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(header);
        var titleCol = new LinearLayout(host.dialogContext());
        titleCol.setOrientation(LinearLayout.VERTICAL);
        screen.text(titleCol, g.merchantUnknown() ? "Sender" : "Merchant", 12, screen.theme.muted(), false);
        screen.text(titleCol, g.title(), 18, screen.theme.ink(), true);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));

        var methodChip = new TextView(host.dialogContext());
        methodChip.setText(g.methodLabel());
        methodChip.setTextSize(12);
        methodChip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        methodChip.setTextColor(screen.theme.ink());
        methodChip.setPadding(screen.dp(10), screen.dp(4), screen.dp(10), screen.dp(4));
        methodChip.setBackground(pillBg(screen.theme.tint()));
        header.addView(methodChip);

        screen.gap(card, 6);
        screen.text(card, g.items().size() + " Payments · " + Trip.money(g.totalPaise()) + " Total", 20, screen.theme.ink(), true);
        var zone = ZoneId.systemDefault();
        String range = Instant.ofEpochMilli(g.minDate()).atZone(zone).format(MONTH_YEAR) + " to "
            + Instant.ofEpochMilli(g.maxDate()).atZone(zone).format(MONTH_YEAR);
        screen.text(card, "Most common amount " + Trip.money(g.mostCommonPaise()) + " · " + range, 12, screen.theme.muted(), false);

        screen.gap(card, 6);
        var preview = screen.card(card, screen.theme.tint());
        screen.text(preview, "LATEST MESSAGE", 11, screen.theme.muted(), true);
        screen.text(preview, g.latest().body, 13, screen.theme.ink(), false);

        if (g.merchantUnknown()) {
            screen.text(card, "We can tell these are " + g.methodLabel() + " payments, but not who was paid. Pick the category that fits most of them.",
                12, 0xFFF5C451, false);
        } else {
            var ai = aiSuggestions.get(DirectVendorCategorizer.sanitizeVendor(g.title()));
            if (ai != null) {
                screen.gap(card, 6);
                var aiBanner = screen.card(card, screen.theme.tint());
                screen.text(aiBanner, "Suggested by AI · " + data.displayName(ai.category()), 13, screen.theme.accent(), true);
                screen.action(aiBanner, "Use " + data.displayName(ai.category()),
                    () -> applyGroup(g, ai.category(), true));
            }
        }

        screen.gap(body, 4);
        screen.text(body, "Apply One Category to All " + g.items().size(), 14, screen.theme.ink(), true);

        var remember = new CheckBox(host.dialogContext());
        remember.setText("Use This Category for Future Payments From This " + (g.merchantUnknown() ? "Sender" : "Merchant"));
        remember.setTextColor(screen.theme.ink());
        remember.setChecked(true);

        var topCats = topCategories(5);
        LinearLayout gridRow = null;
        for (int i = 0; i < 6; i++) {
            if (i % 3 == 0) {
                gridRow = screen.row();
                body.addView(gridRow);
            }
            Button btn;
            if (i < topCats.size() && i < 5) {
                String cat = topCats.get(i);
                btn = screen.action(gridRow, data.displayName(cat), () -> applyGroup(g, cat, remember.isChecked()));
            } else {
                btn = screen.action(gridRow, "More…", () -> openCategoryPicker(g, remember.isChecked()));
            }
            var lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i % 3 != 2) lp.setMarginEnd(screen.dp(6));
            btn.setLayoutParams(lp);
        }

        body.addView(remember);

        var bottomRow = screen.row();
        body.addView(bottomRow);
        var oneByOne = screen.action(bottomRow, "Review One by One", () -> {
            singleIndex = 0;
            mode = Mode.ONE_BY_ONE;
            draw();
        });
        var oneLp = new LinearLayout.LayoutParams(0, -2, 1);
        oneLp.setMarginEnd(screen.dp(6));
        oneByOne.setLayoutParams(oneLp);

        var skipBtn = screen.action(bottomRow, "Skip for Now", () -> {
            skippedGroups.add(groupIndex);
            groupIndex++;
            draw();
        });
        skipBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        screen.text(body, "Anything you categorized yourself stays as you set it. You can undo right after.", 12, screen.theme.muted(), false);
    }

    private void openCategoryPicker(ReviewBatch.Group g, boolean defaultRemember) {
        var dialog = new Dialog(host.dialogContext());
        var sheet = new LinearLayout(host.dialogContext());
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(screen.dp(18), screen.dp(16), screen.dp(18), screen.dp(18));
        sheet.setBackground(pillBg(screen.theme.surface()));

        screen.text(sheet, "Choose a Category", 18, screen.theme.ink(), true);
        screen.text(sheet, "For all " + g.items().size() + " payments from " + g.title(), 13, screen.theme.muted(), false);

        var search = new EditText(host.dialogContext());
        search.setHint("Search or create a category");
        search.setTextColor(screen.theme.ink());
        search.setHintTextColor(screen.theme.muted());
        sheet.addView(search);

        screen.text(sheet, "YOUR MOST USED", 11, screen.theme.muted(), true);
        var grid = new LinearLayout(host.dialogContext());
        grid.setOrientation(LinearLayout.VERTICAL);
        sheet.addView(grid);

        var remember = new CheckBox(host.dialogContext());
        remember.setText("Use for Future Payments From This " + (g.merchantUnknown() ? "Sender" : "Merchant"));
        remember.setTextColor(screen.theme.ink());
        remember.setChecked(defaultRemember);
        sheet.addView(remember);

        String[] selected = {g.suggestedCategory()};
        var applyBtn = screen.action(sheet, "Apply " + data.displayName(selected[0]) + " to " + g.items().size() + " Payments", () -> {
            dialog.dismiss();
            applyGroup(g, selected[0], remember.isChecked());
        });

        Runnable rebuildGrid = () -> {
            grid.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            var list = new ArrayList<String>();
            for (String cat : topCategories(data.categories().size())) {
                if (q.isEmpty() || data.displayName(cat).toLowerCase(Locale.ROOT).contains(q)) list.add(cat);
            }
            LinearLayout row = null;
            for (int i = 0; i < Math.min(list.size(), 8); i++) {
                if (i % 2 == 0) {
                    row = screen.row();
                    grid.addView(row);
                }
                String cat = list.get(i);
                int count = usage.getOrDefault(cat, 0);
                var b = screen.action(row, data.displayName(cat) + " (" + count + ")", () -> {
                    selected[0] = cat;
                    applyBtn.setText("Apply " + data.displayName(cat) + " to " + g.items().size() + " Payments");
                });
                var lp = new LinearLayout.LayoutParams(0, -2, 1);
                if (i % 2 == 0) lp.setMarginEnd(screen.dp(6));
                b.setLayoutParams(lp);
            }
        };
        rebuildGrid.run();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { rebuildGrid.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        var scroll = new ScrollView(host.dialogContext());
        scroll.addView(sheet);
        dialog.setContentView(scroll);
        var w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(-1, -2);
        }
        dialog.show();
    }

    private void applyGroup(ReviewBatch.Group g, String category, boolean rememberFuture) {
        if (saving) return;
        saving = true;
        lastBackup = data;
        String vendor = ReviewBatch.merchant(g.latest());
        host.saveDaily(d -> {
            DailyLedger next = d;
            int updated = 0;
            for (var m : g.items()) {
                if (next.category(m).isEmpty()) {
                    next = next.with("category:" + m.fingerprint(), category);
                    updated++;
                }
            }
            if (rememberFuture && !vendor.isEmpty()) {
                next = next.with("merchant:" + vendor, category)
                    .with("merchantdate:" + vendor, Long.toString(System.currentTimeMillis()));
            }
            lastBatchCount = updated;
            return next;
        }, () -> {
            saving = false;
            data = host.daily;
            categorizedCount += g.items().size();
            skippedGroups.remove(groupIndex);
            groupIndex++;
            draw();
        });
    }

    private void drawOneByOne() {
        var g = groups.get(groupIndex);
        if (singleIndex >= g.items().size()) {
            groupIndex++;
            mode = Mode.GROUP;
            draw();
            return;
        }
        var row = g.items().get(singleIndex);
        var suggestion = batch.suggest(row);
        var card = screen.card(body, screen.theme.surface());
        AwarenessCards.review(card, screen.theme, singleIndex, g.items().size(), DailyLedger.vendor(row),
            Trip.money(CategorySplit.paise(row.transaction().amount)), data.displayName(suggestion.category()), suggestion.reason());
        screen.text(body, "Swipe right to accept or left to skip.", 14, screen.theme.muted(), false);
        float[] start = {0};
        card.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) { start[0] = event.getX(); return true; }
            if (event.getAction() == MotionEvent.ACTION_UP && !saving) {
                float dx = event.getX() - start[0];
                if (dx > screen.dp(64)) saveSingle(row, suggestion.category());
                else if (dx < -screen.dp(64)) { singleIndex++; draw(); }
                else v.performClick();
            }
            return true;
        });
        screen.action(body, "Use " + data.displayName(suggestion.category()), () -> saveSingle(row, suggestion.category()));
        screen.action(body, "Choose Category", () -> {
            var choices = data.categories();
            new AlertDialog.Builder(host.dialogContext()).setTitle("Choose Category")
                .setItems(choices.stream().map(data::displayName).toArray(String[]::new), (dialog, i) -> saveSingle(row, choices.get(i))).show();
        });
        screen.action(body, "Back to Group", () -> { mode = Mode.GROUP; draw(); });
    }

    private void saveSingle(Ledger.Message row, String category) {
        if (saving) return;
        saving = true;
        lastBackup = data;
        host.saveDaily(d -> d.with("category:" + row.fingerprint(), category), () -> {
            saving = false;
            data = host.daily;
            categorizedCount++;
            singleIndex++;
            draw();
        });
    }

    private void drawSummary() {
        var card = screen.card(body, screen.theme.surface());
        screen.text(card, "Your Spending Is Sorted", 22, screen.theme.ink(), true);
        screen.text(card, "Every payment now has a place, so your totals are clearer.", 13, screen.theme.muted(), false);
        screen.gap(card, 6);
        screen.text(card, "Categorized: " + categorizedCount, 15, screen.theme.income(), true);
        screen.text(card, "Skipped for Later: " + skippedGroups.size() + " groups", 14, 0xFFF5C451, true);

        screen.gap(body, 6);
        screen.action(body, "See My Spending", screen::dismiss);
        if (!skippedGroups.isEmpty()) {
            screen.action(body, "Review " + skippedGroups.size() + " Skipped", () -> {
                groupIndex = skippedGroups.iterator().next();
                mode = Mode.GROUP;
                draw();
            });
        }
        if (lastBackup != null) {
            screen.action(body, "Undo Last Batch", () -> {
                DailyLedger restore = lastBackup;
                lastBackup = null;
                host.saveDaily(d -> restore, () -> {
                    data = host.daily;
                    categorizedCount = Math.max(0, categorizedCount - lastBatchCount);
                    Toast.makeText(host, "Last batch undone.", Toast.LENGTH_SHORT).show();
                    mode = Mode.OVERVIEW;
                    draw();
                });
            });
        }
    }

    private List<String> topCategories(int limit) {
        var list = new ArrayList<>(data.categories());
        list.sort((a, b) -> Integer.compare(usage.getOrDefault(b, 0), usage.getOrDefault(a, 0)));
        return list.subList(0, Math.min(limit, list.size()));
    }

    private GradientDrawable pillBg(int color) {
        var d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(screen.dp(14));
        return d;
    }
}
