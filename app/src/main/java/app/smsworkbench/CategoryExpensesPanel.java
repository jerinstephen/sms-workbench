package app.smsworkbench;

import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Full-screen category expense browser with multi-select and bulk category move. */
final class CategoryExpensesPanel {
    private static final DateTimeFormatter MONTH_YEAR = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH);

    private enum SortMode { BIGGEST, NEWEST, BY_PAYEE }

    private final MainActivity host;
    private final String category;
    private final YearMonth month;
    private final ZoneId zone;
    private final FinancePanel screen;
    private final LinearLayout body;
    private final LinearLayout bottomBar;
    private final LinearLayout undoBar;
    private final TextView undoText;
    private final Button undoBtn;
    private final Button changeBtn;
    private final TextView splitNote;
    private final Button headerSelectBtn;

    private SortMode sortMode = SortMode.BIGGEST;
    private String searchQuery = "";
    private boolean selecting;
    private final Set<Ledger.Message> selected = Collections.newSetFromMap(new IdentityHashMap<>());
    private DailyLedger lastBackup;

    CategoryExpensesPanel(MainActivity host, String category, YearMonth month, ZoneId zone) {
        this.host = host;
        this.category = category;
        this.month = month;
        this.zone = zone;
        this.screen = new FinancePanel(host, host.daily.displayName(category));
        this.headerSelectBtn = screen.headerAction("Select", this::toggleSelectMode);
        this.body = screen.body();
        screen.scroll().addView(body);

        this.bottomBar = screen.column();
        bottomBar.setBackgroundColor(screen.theme.surface());
        bottomBar.setPadding(screen.dp(16), screen.dp(8), screen.dp(16), screen.dp(12));
        screen.root.addView(bottomBar, new LinearLayout.LayoutParams(-1, -2));

        this.undoBar = screen.row();
        undoBar.setBackground(screen.shape(screen.theme.hero(), 12));
        undoBar.setPadding(screen.dp(12), screen.dp(6), screen.dp(8), screen.dp(6));
        undoBar.setVisibility(View.GONE);
        this.undoText = screen.text(undoBar, "", 13, screen.theme.onHero(), true);
        undoText.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        this.undoBtn = screen.action(undoBar, "Undo", this::undoLastMove);
        var undoLp = new LinearLayout.LayoutParams(-1, -2);
        undoLp.bottomMargin = screen.dp(8);
        bottomBar.addView(undoBar, undoLp);

        this.changeBtn = screen.action(bottomBar, "Change Category", this::openMoveSheet);
        changeBtn.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        this.splitNote = screen.text(bottomBar, "Split expenses are skipped and keep their split.", 12, screen.theme.muted(), false);
        splitNote.setGravity(Gravity.CENTER);
        splitNote.setPadding(0, screen.dp(6), 0, 0);
    }

    void open() {
        draw();
        screen.show();
    }

    private void toggleSelectMode() {
        selecting = !selecting;
        if (!selecting) selected.clear();
        draw();
    }

    private List<Ledger.Message> matchingItems() {
        DailyLedger data = host.daily;
        var matches = new ArrayList<Ledger.Message>();
        for (var m : host.messages) {
            var alloc = data.allocations(host.adjustments, m);
            if (alloc.containsKey(category)
                    && month.equals(YearMonth.from(Instant.ofEpochMilli(m.date).atZone(zone)))) {
                matches.add(m);
            }
        }
        return matches;
    }

    private BigDecimal itemAmount(Ledger.Message m) {
        var amt = host.daily.allocations(host.adjustments, m).get(category);
        return amt == null ? BigDecimal.ZERO : amt;
    }

    private String payeeLabel(Ledger.Message m) {
        String merchant = CategoryReview.merchant(m.body);
        if (!merchant.isEmpty()) return merchant;
        return SenderHeader.bankLabel(m.sender);
    }

    private void draw() {
        body.removeAllViews();
        DailyLedger data = host.daily;
        var allMatches = matchingItems();

        BigDecimal totalAll = BigDecimal.ZERO;
        for (var m : allMatches) totalAll = totalAll.add(itemAmount(m));

        // Prune selected items no longer in category
        var validSet = Collections.newSetFromMap(new IdentityHashMap<Ledger.Message, Boolean>());
        validSet.addAll(allMatches);
        selected.retainAll(validSet);

        if (selecting) {
            screen.setTitle(selected.size() + " Selected");
            headerSelectBtn.setText("Done");
        } else {
            screen.setTitle(data.displayName(category));
            headerSelectBtn.setText("Select");
        }
        headerSelectBtn.setVisibility(allMatches.isEmpty() ? View.GONE : View.VISIBLE);

        // Subtitle
        BigDecimal selectedTotal = BigDecimal.ZERO;
        for (var m : selected) selectedTotal = selectedTotal.add(itemAmount(m));
        String subtitleText = selecting
            ? money(selectedTotal) + " of " + money(totalAll)
            : MONTH_YEAR.format(month.atDay(1)) + " · " + allMatches.size()
                + (allMatches.size() == 1 ? " expense" : " expenses") + " · " + money(totalAll);
        screen.text(body, subtitleText, 13, screen.theme.muted(), false);

        if (allMatches.isEmpty()) {
            var empty = screen.card(body, screen.theme.surface());
            screen.text(empty, "No expenses left in " + data.displayName(category) + " for " + MONTH_YEAR.format(month.atDay(1)) + ".",
                14, screen.theme.muted(), false);
            updateBottomBar();
            return;
        }

        // Search bar in browse mode
        if (!selecting) {
            var search = new EditText(host.dialogContext());
            search.setHint("Search Payee");
            search.setText(searchQuery);
            search.setSelection(searchQuery.length());
            search.setTextColor(screen.theme.ink());
            search.setHintTextColor(screen.theme.muted());
            search.setBackground(screen.shape(screen.theme.surface(), 12));
            search.setPadding(screen.dp(14), screen.dp(10), screen.dp(14), screen.dp(10));
            search.setMinimumHeight(screen.dp(48));
            var searchLp = new LinearLayout.LayoutParams(-1, -2);
            searchLp.topMargin = screen.dp(8);
            body.addView(search, searchLp);
            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    String q = s.toString();
                    if (!q.equals(searchQuery)) {
                        searchQuery = q;
                        drawListSection(allMatches);
                    }
                }
            });
        }

        // Chips row
        var chipsScroll = new HorizontalScrollView(host.dialogContext());
        chipsScroll.setHorizontalScrollBarEnabled(false);
        var chipRow = screen.row();
        chipRow.setPadding(0, screen.dp(8), 0, screen.dp(4));
        chipsScroll.addView(chipRow);
        body.addView(chipsScroll);

        if (selecting) {
            var selectAll = screen.action(chipRow, "Select All " + allMatches.size(), () -> {
                for (var m : allMatches) if (!m.hasSplit()) selected.add(m);
                draw();
            });
            selectAll.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));

            var samePayee = screen.action(chipRow, "Same Payee", () -> {
                var payees = new HashSet<String>();
                for (var m : selected) payees.add(DailyLedger.key(payeeLabel(m)));
                if (payees.isEmpty()) {
                    Toast.makeText(host, "Select an expense first.", Toast.LENGTH_SHORT).show();
                    return;
                }
                for (var m : allMatches) {
                    if (!m.hasSplit() && payees.contains(DailyLedger.key(payeeLabel(m)))) selected.add(m);
                }
                draw();
            });
            var spLp = new LinearLayout.LayoutParams(-2, -2);
            spLp.setMarginStart(screen.dp(8));
            samePayee.setLayoutParams(spLp);

            var clearBtn = screen.action(chipRow, "Clear", () -> {
                selected.clear();
                draw();
            });
            var clLp = new LinearLayout.LayoutParams(-2, -2);
            clLp.setMarginStart(screen.dp(8));
            clearBtn.setLayoutParams(clLp);
        } else {
            addSortChip(chipRow, "Biggest First", SortMode.BIGGEST, false);
            addSortChip(chipRow, "Newest", SortMode.NEWEST, true);
            addSortChip(chipRow, "By Payee", SortMode.BY_PAYEE, true);
        }

        var listHost = screen.column();
        listHost.setTag("list_host");
        body.addView(listHost);
        renderRows(listHost, allMatches);

        if (!selecting) {
            var hint = screen.text(body, "Tap an expense to open it. Use Select to change many at once.", 12, screen.theme.muted(), false);
            hint.setGravity(Gravity.CENTER);
            hint.setPadding(0, screen.dp(12), 0, screen.dp(8));
        }

        updateBottomBar();
    }

    private void drawListSection(List<Ledger.Message> allMatches) {
        var listHost = (LinearLayout) body.findViewWithTag("list_host");
        if (listHost != null) renderRows(listHost, allMatches);
    }

    private void renderRows(LinearLayout container, List<Ledger.Message> allMatches) {
        container.removeAllViews();
        String filter = DailyLedger.key(searchQuery);
        var visible = new ArrayList<Ledger.Message>();
        for (var m : allMatches) {
            if (!filter.isEmpty() && !DailyLedger.key(payeeLabel(m)).contains(filter)) continue;
            visible.add(m);
        }
        visible.sort((a, b) -> switch (sortMode) {
            case BIGGEST -> itemAmount(b).compareTo(itemAmount(a));
            case NEWEST -> Long.compare(b.date, a.date);
            case BY_PAYEE -> {
                int c = payeeLabel(a).compareToIgnoreCase(payeeLabel(b));
                yield c != 0 ? c : itemAmount(b).compareTo(itemAmount(a));
            }
        });

        var listCard = screen.card(container, screen.theme.surface());
        if (visible.isEmpty()) {
            screen.text(listCard, "No matching expenses.", 13, screen.theme.muted(), false);
            return;
        }

        for (int i = 0; i < visible.size(); i++) {
            var item = visible.get(i);
            var row = screen.row();
            row.setMinimumHeight(screen.dp(48));
            row.setPadding(0, screen.dp(8), 0, screen.dp(8));

            if (selecting) {
                var cb = new CheckBox(host.dialogContext());
                cb.setMinWidth(screen.dp(48));
                cb.setMinHeight(screen.dp(48));
                cb.setEnabled(!item.hasSplit());
                cb.setChecked(selected.contains(item));
                cb.setOnClickListener(v -> {
                    if (item.hasSplit()) return;
                    if (cb.isChecked()) selected.add(item);
                    else selected.remove(item);
                    draw();
                });
                row.addView(cb);
            }

            var info = screen.column();
            String label = payeeLabel(item);
            screen.text(info, label, 15, screen.theme.ink(), true);
            String dateStr = SHORT_DATE.format(Instant.ofEpochMilli(item.date).atZone(zone))
                + (item.hasSplit() ? " · Split" : "");
            screen.text(info, dateStr, 12, screen.theme.muted(), false);
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            screen.text(row, money(itemAmount(item)), 15, screen.theme.ink(), true);

            row.setClickable(true);
            row.setOnClickListener(v -> {
                if (selecting) {
                    if (!item.hasSplit()) {
                        if (selected.contains(item)) selected.remove(item);
                        else selected.add(item);
                        draw();
                    }
                } else {
                    host.editCategory(item, this::draw);
                }
            });
            listCard.addView(row);

            if (i + 1 < visible.size()) {
                var div = new View(host.dialogContext());
                div.setBackgroundColor(screen.theme.tint());
                listCard.addView(div, new LinearLayout.LayoutParams(-1, screen.dp(1)));
            }
        }
    }

    private void addSortChip(LinearLayout parent, String label, SortMode mode, boolean marginStart) {
        boolean active = sortMode == mode;
        var chip = screen.action(parent, label, () -> {
            sortMode = mode;
            draw();
        });
        chip.setBackground(screen.touch(active ? screen.theme.accent() : screen.theme.tint(), 20));
        chip.setTextColor(active ? ThemeTokens.accessible(screen.theme.onHero(), screen.theme.accent(), 4.5) : screen.theme.ink());
        var lp = new LinearLayout.LayoutParams(-2, -2);
        if (marginStart) lp.setMarginStart(screen.dp(8));
        chip.setLayoutParams(lp);
    }

    private void updateBottomBar() {
        boolean showUndo = undoBar.getVisibility() == View.VISIBLE;
        if (selecting) {
            bottomBar.setVisibility(View.VISIBLE);
            changeBtn.setVisibility(View.VISIBLE);
            splitNote.setVisibility(View.VISIBLE);
            changeBtn.setEnabled(!selected.isEmpty());
            changeBtn.setAlpha(selected.isEmpty() ? 0.45f : 1f);
            changeBtn.setBackground(screen.touch(screen.theme.accent(), 14));
            changeBtn.setTextColor(ThemeTokens.accessible(screen.theme.onHero(), screen.theme.accent(), 4.5));
        } else {
            changeBtn.setVisibility(View.GONE);
            splitNote.setVisibility(View.GONE);
            bottomBar.setVisibility(showUndo ? View.VISIBLE : View.GONE);
        }
    }

    private void openMoveSheet() {
        if (selected.isEmpty()) return;
        var itemsToMove = new ArrayList<>(selected);
        BigDecimal sum = BigDecimal.ZERO;
        for (var m : itemsToMove) sum = sum.add(itemAmount(m));

        var sheet = new Dialog(host.dialogContext());
        sheet.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        var root = screen.column();
        root.setBackgroundColor(screen.theme.surface());
        root.setPadding(screen.dp(16), screen.dp(12), screen.dp(16), screen.dp(16));
        sheet.setContentView(root);

        var handle = new View(host.dialogContext());
        var hBg = new GradientDrawable();
        hBg.setColor(screen.theme.muted());
        hBg.setCornerRadius(screen.dp(3));
        handle.setBackground(hBg);
        var hLp = new LinearLayout.LayoutParams(screen.dp(36), screen.dp(4));
        hLp.gravity = Gravity.CENTER_HORIZONTAL;
        hLp.bottomMargin = screen.dp(12);
        root.addView(handle, hLp);

        screen.text(root, "Move " + itemsToMove.size() + (itemsToMove.size() == 1 ? " Expense" : " Expenses"), 20, screen.theme.ink(), true);
        screen.text(root, money(sum) + " · from " + host.daily.displayName(category), 13, screen.theme.muted(), false);

        var search = new EditText(host.dialogContext());
        search.setHint("Search Categories");
        search.setTextColor(screen.theme.ink());
        search.setHintTextColor(screen.theme.muted());
        search.setBackground(screen.shape(screen.theme.tint(), 12));
        search.setPadding(screen.dp(12), screen.dp(10), screen.dp(12), screen.dp(10));
        search.setMinimumHeight(screen.dp(48));
        var sLp = new LinearLayout.LayoutParams(-1, -2);
        sLp.topMargin = screen.dp(10);
        sLp.bottomMargin = screen.dp(10);
        root.addView(search, sLp);

        var gridScroll = new ScrollView(host.dialogContext());
        var gridHost = screen.column();
        gridScroll.addView(gridHost);
        root.addView(gridScroll, new LinearLayout.LayoutParams(-1, screen.dp(240)));

        var futureCheck = new CheckBox(host.dialogContext());
        futureCheck.setText("Also use for future payments to these payees");
        futureCheck.setTextColor(screen.theme.ink());
        futureCheck.setMinHeight(screen.dp(48));
        root.addView(futureCheck);

        var applyBtn = screen.action(root, "Move", () -> {});
        applyBtn.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        var note = screen.text(root, "Totals update right away. You can undo after.", 12, screen.theme.muted(), false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, screen.dp(6), 0, 0);

        var candidates = new ArrayList<String>();
        for (String id : host.daily.categories()) {
            if (!id.equals(category) && !Ledger.EXCLUDED.equals(id)) candidates.add(id);
        }
        final String[] chosen = {candidates.isEmpty() ? "Other" : candidates.get(0)};

        Runnable drawGrid = () -> {
            gridHost.removeAllViews();
            String q = DailyLedger.key(search.getText().toString());
            var filtered = new ArrayList<String>();
            for (String id : candidates) {
                String label = host.daily.displayName(id);
                if (q.isEmpty() || DailyLedger.key(label).contains(q)) filtered.add(id);
            }
            LinearLayout pair = null;
            for (int i = 0; i < filtered.size(); i++) {
                if (i % 2 == 0) {
                    pair = screen.row();
                    var pLp = new LinearLayout.LayoutParams(-1, -2);
                    pLp.bottomMargin = screen.dp(8);
                    gridHost.addView(pair, pLp);
                }
                String id = filtered.get(i);
                boolean isSelected = id.equals(chosen[0]);
                var chip = screen.action(pair, host.daily.displayName(id), () -> {
                    chosen[0] = id;
                    applyBtn.setText("Move to " + host.daily.displayName(id));
                });
                chip.setBackground(screen.touch(isSelected ? screen.theme.accent() : screen.theme.tint(), 12));
                chip.setTextColor(isSelected ? ThemeTokens.accessible(screen.theme.onHero(), screen.theme.accent(), 4.5) : screen.theme.ink());
                var cLp = new LinearLayout.LayoutParams(0, -2, 1);
                if (i % 2 == 0) cLp.setMarginEnd(screen.dp(8));
                chip.setLayoutParams(cLp);
            }
            applyBtn.setText("Move to " + host.daily.displayName(chosen[0]));
            applyBtn.setBackground(screen.touch(screen.theme.accent(), 14));
            applyBtn.setTextColor(ThemeTokens.accessible(screen.theme.onHero(), screen.theme.accent(), 4.5));
        };

        // Re-render grid on selection tap as well
        Runnable[] drawRef = new Runnable[1];
        drawRef[0] = () -> {
            gridHost.removeAllViews();
            String q = DailyLedger.key(search.getText().toString());
            var filtered = new ArrayList<String>();
            for (String id : candidates) {
                String label = host.daily.displayName(id);
                if (q.isEmpty() || DailyLedger.key(label).contains(q)) filtered.add(id);
            }
            LinearLayout pair = null;
            for (int i = 0; i < filtered.size(); i++) {
                if (i % 2 == 0) {
                    pair = screen.row();
                    var pLp = new LinearLayout.LayoutParams(-1, -2);
                    pLp.bottomMargin = screen.dp(8);
                    gridHost.addView(pair, pLp);
                }
                String id = filtered.get(i);
                boolean isSelected = id.equals(chosen[0]);
                var chip = screen.action(pair, host.daily.displayName(id), () -> {
                    chosen[0] = id;
                    drawRef[0].run();
                });
                chip.setBackground(screen.touch(isSelected ? screen.theme.accent() : screen.theme.tint(), 12));
                chip.setTextColor(isSelected ? ThemeTokens.accessible(screen.theme.onHero(), screen.theme.accent(), 4.5) : screen.theme.ink());
                var cLp = new LinearLayout.LayoutParams(0, -2, 1);
                if (i % 2 == 0) cLp.setMarginEnd(screen.dp(8));
                chip.setLayoutParams(cLp);
            }
            applyBtn.setText("Move to " + host.daily.displayName(chosen[0]));
            applyBtn.setBackground(screen.touch(screen.theme.accent(), 14));
            applyBtn.setTextColor(ThemeTokens.accessible(screen.theme.onHero(), screen.theme.accent(), 4.5));
        };

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { drawRef[0].run(); }
        });

        applyBtn.setOnClickListener(v -> {
            String target = chosen[0];
            boolean rememberFuture = futureCheck.isChecked();
            DailyLedger backup = host.daily;
            host.saveDaily(d -> {
                DailyLedger next = d;
                for (var m : itemsToMove) {
                    if (m.hasSplit()) continue;
                    next = next.with("category:" + m.fingerprint(), target);
                    if (rememberFuture) {
                        String vendor = DailyLedger.key(CategoryReview.merchant(m.body));
                        if (!vendor.isEmpty()) {
                            next = next.with("merchant:" + vendor, target)
                                .with("merchantdate:" + vendor, Long.toString(System.currentTimeMillis()));
                        }
                    }
                }
                return next;
            }, () -> {
                lastBackup = backup;
                sheet.dismiss();
                selected.clear();
                selecting = false;
                undoText.setText("Moved " + itemsToMove.size() + (itemsToMove.size() == 1 ? " expense" : " expenses")
                    + " to " + host.daily.displayName(target));
                undoBar.setVisibility(View.VISIBLE);
                draw();
            });
        });

        drawRef[0].run();
        if (sheet.getWindow() != null) {
            sheet.getWindow().setGravity(Gravity.BOTTOM);
            sheet.show();
            sheet.getWindow().setLayout(-1, -2);
        } else {
            sheet.show();
        }
    }

    private void undoLastMove() {
        if (lastBackup == null) return;
        DailyLedger restore = lastBackup;
        lastBackup = null;
        host.saveDaily(d -> restore, () -> {
            undoBar.setVisibility(View.GONE);
            Toast.makeText(host, "Restored previous categories.", Toast.LENGTH_SHORT).show();
            draw();
        });
    }

    private String money(BigDecimal amount) {
        return Trip.money(CategorySplit.paise(amount));
    }
}
