package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Full-screen category expense browser with cached entries, ListView recycling, multi-select, and bulk move. */
final class CategoryExpensesPanel {
    private static final DateTimeFormatter MONTH_YEAR = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH);

    private enum SortMode { BIGGEST, NEWEST, BY_PAYEE }

    private record Entry(Ledger.Message message, String payee, String payeeKey, String dateStr, BigDecimal amount) {}

    private static final class RowHolder {
        final CheckBox check;
        final TextView title;
        final TextView date;
        final TextView amount;

        RowHolder(CheckBox check, TextView title, TextView date, TextView amount) {
            this.check = check;
            this.title = title;
            this.date = date;
            this.amount = amount;
        }
    }

    private final MainActivity host;
    private final String category;
    private final YearMonth month;
    private final ZoneId zone;
    private final FinancePanel screen;

    private final TextView subtitleView;
    private final EditText searchView;
    private final LinearLayout chipRow;
    private final ListView listView;
    private final TextView emptyView;
    private final TextView footerHint;
    private final LinearLayout bottomBar;
    private final LinearLayout undoBar;
    private final TextView undoText;
    private final Button changeBtn;
    private final TextView splitNote;
    private final Button headerSelectBtn;

    private final List<Entry> allEntries = new ArrayList<>();
    private final List<Entry> visibleEntries = new ArrayList<>();
    private final BaseAdapter adapter;

    private BigDecimal totalAll = BigDecimal.ZERO;
    private SortMode sortMode = SortMode.BIGGEST;
    private String searchQuery = "";
    private boolean selecting;
    private final Set<Ledger.Message> selected = Collections.newSetFromMap(new IdentityHashMap<>());
    private BigDecimal selectedTotal = BigDecimal.ZERO;
    private DailyLedger lastBackup;
    private volatile int loadSeq;
    private long requestedAt;
    private volatile int filterSeq;
    private volatile boolean closed;

    private record LoadResult(List<Entry> entries, BigDecimal total, Set<Ledger.Message> validSet, long elapsedMs) {}

    CategoryExpensesPanel(MainActivity host, String category, YearMonth month, ZoneId zone) {
        this.host = host;
        this.category = category;
        this.month = month;
        this.zone = zone;
        this.screen = new FinancePanel(host, host.daily.displayName(category));
        this.screen.onDismiss(() -> {
            closed = true;
            host.flushPendingRefresh();
        });
        this.headerSelectBtn = screen.headerAction("Select", this::toggleSelectMode);

        // Top fixed section (subtitle, search, chips)
        var topWrap = screen.column();
        topWrap.setPadding(screen.dp(16), 0, screen.dp(16), screen.dp(4));
        screen.root.addView(topWrap, new LinearLayout.LayoutParams(-1, -2));

        this.subtitleView = screen.text(topWrap, "", 13, screen.theme.muted(), false);

        this.searchView = new EditText(host.dialogContext());
        searchView.setHint("Search Payee");
        searchView.setTextColor(screen.theme.ink());
        searchView.setHintTextColor(screen.theme.muted());
        searchView.setBackground(screen.shape(screen.theme.surface(), 12));
        searchView.setPadding(screen.dp(14), screen.dp(10), screen.dp(14), screen.dp(10));
        searchView.setMinimumHeight(screen.dp(48));
        var searchLp = new LinearLayout.LayoutParams(-1, -2);
        searchLp.topMargin = screen.dp(8);
        topWrap.addView(searchView, searchLp);
        searchView.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString();
                if (!q.equals(searchQuery)) {
                    searchQuery = q;
                    applyFilterAndSort();
                }
            }
        });

        var chipsScroll = new HorizontalScrollView(host.dialogContext());
        chipsScroll.setHorizontalScrollBarEnabled(false);
        this.chipRow = screen.row();
        chipRow.setPadding(0, screen.dp(8), 0, screen.dp(4));
        chipsScroll.addView(chipRow);
        topWrap.addView(chipsScroll);

        // Recycled ListView for smooth scrolling and instant checkbox updates
        this.listView = new ListView(host.dialogContext());
        listView.setDivider(new android.graphics.drawable.ColorDrawable(screen.theme.tint()));
        listView.setDividerHeight(screen.dp(1));
        listView.setPadding(screen.dp(16), 0, screen.dp(16), 0);
        listView.setClipToPadding(false);

        this.adapter = new BaseAdapter() {
            @Override public int getCount() { return visibleEntries.size(); }
            @Override public Object getItem(int pos) { return visibleEntries.get(pos); }
            @Override public long getItemId(int pos) { return pos; }

            @Override public View getView(int pos, View convertView, ViewGroup parent) {
                LinearLayout row;
                RowHolder holder;
                if (convertView instanceof LinearLayout existing && existing.getTag() instanceof RowHolder h) {
                    row = existing;
                    holder = h;
                } else {
                    row = screen.row();
                    row.setMinimumHeight(screen.dp(52));
                    row.setPadding(0, screen.dp(8), 0, screen.dp(8));

                    var cb = new CheckBox(host.dialogContext());
                    cb.setMinWidth(screen.dp(48));
                    cb.setMinHeight(screen.dp(48));
                    cb.setFocusable(false);
                    cb.setFocusableInTouchMode(false);
                    row.addView(cb);

                    var info = screen.column();
                    var title = screen.text(info, "", 15, screen.theme.ink(), true);
                    var date = screen.text(info, "", 12, screen.theme.muted(), false);
                    row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

                    var amt = screen.text(row, "", 15, screen.theme.ink(), true);
                    holder = new RowHolder(cb, title, date, amt);
                    row.setTag(holder);
                }

                var entry = visibleEntries.get(pos);
                boolean split = entry.message().hasSplit();
                holder.title.setText(entry.payee());
                holder.date.setText(split ? entry.dateStr() + " · Split" : entry.dateStr());
                holder.amount.setText(money(entry.amount()));

                holder.check.setVisibility(selecting ? View.VISIBLE : View.GONE);
                holder.check.setEnabled(!split);
                holder.check.setOnCheckedChangeListener(null);
                holder.check.setChecked(selecting && selected.contains(entry.message()));
                holder.check.setOnClickListener(v -> toggleEntry(entry, holder.check));
                return row;
            }
        };
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < 0 || pos >= visibleEntries.size()) return;
            var entry = visibleEntries.get(pos);
            if (selecting) {
                RowHolder h = view.getTag() instanceof RowHolder rh ? rh : null;
                toggleEntry(entry, h != null ? h.check : null);
            } else {
                host.editCategoryInPanel(entry.message(), bulkChanged -> {
                    if (closed) {
                        host.flushPendingRefresh();
                        return;
                    }
                    if (bulkChanged) reloadAndDrawAsync();
                    else onSingleEntryEdited(entry);
                });
            }
        });
        screen.root.addView(listView, new LinearLayout.LayoutParams(-1, 0, 1));

        this.emptyView = screen.text(screen.root, "", 14, screen.theme.muted(), false);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(screen.dp(16), screen.dp(24), screen.dp(16), screen.dp(24));
        emptyView.setVisibility(View.GONE);

        this.footerHint = screen.text(screen.root, "Tap an expense to open it. Use Select to change many at once.",
            12, screen.theme.muted(), false);
        footerHint.setGravity(Gravity.CENTER);
        footerHint.setPadding(screen.dp(16), screen.dp(6), screen.dp(16), screen.dp(8));

        // Sticky bottom bar + Undo snackbar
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
        screen.action(undoBar, "Undo", this::undoLastMove);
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
        subtitleView.setText("Loading Expenses...");
        searchView.setVisibility(View.GONE);
        footerHint.setVisibility(View.GONE);
        headerSelectBtn.setVisibility(View.GONE);
        listView.setVisibility(View.GONE);
        emptyView.setVisibility(View.GONE);
        bottomBar.setVisibility(View.GONE);
        screen.show();
        reloadAndDrawAsync();
    }

    private void reloadAndDrawAsync() {
        final int seq = ++loadSeq;
        long revision = WorkbenchStore.revision();
        requestedAt = System.nanoTime();
        var reader = host.categoryReaderFor(category, month);
        host.readCategory(() -> {
            if (closed || seq != loadSeq) return null;
            long t0 = System.nanoTime();
            var expenses = reader.run();
            var entries = new ArrayList<Entry>();
            var validSet = Collections.newSetFromMap(new IdentityHashMap<Ledger.Message, Boolean>());
            BigDecimal sum = BigDecimal.ZERO;
            for (var expense : expenses) {
                if (closed || seq != loadSeq) return null;
                var m = expense.message();
                long effectiveMs = Trip.effectiveMs(m, zone);
                BigDecimal amt = CategorySplit.rupees(expense.paise());
                String merchant = CategoryReview.merchant(m);
                String payee = !merchant.isEmpty() ? merchant : SenderHeader.bankLabel(m.sender);
                String dateStr = SHORT_DATE.format(Instant.ofEpochMilli(effectiveMs).atZone(zone));
                entries.add(new Entry(m, payee, DailyLedger.key(payee), dateStr, amt));
                sum = sum.add(amt);
                validSet.add(m);
            }
            long elapsedMs = Math.round((System.nanoTime() - t0) / 1e6);
            android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                "category_panel_load_ms=%d entries=%d", elapsedMs, entries.size()));
            return new LoadResult(entries, sum, validSet, elapsedMs);
        }, res -> {
            if (closed || seq != loadSeq) return;
            if (revision != WorkbenchStore.revision()) {
                reloadAndDrawAsync();
                return;
            }
            if (res == null) {
                subtitleView.setText("Could not load expenses. Reopen this category to retry.");
                return;
            }
            allEntries.clear();
            allEntries.addAll(res.entries());
            totalAll = res.total();
            selected.retainAll(res.validSet());
            recomputeSelectedTotal();
            refreshChrome();
            sortedMode = null;
            applyFilterAndSort();
        });
    }

    private void onSingleEntryEdited(Entry edited) {
        // An explicit category replaces the entire allocation. Automatic assignments
        // need the committed ledger, so refresh those through the worker after saving.
        String target = host.displayedCategory(edited.message());
        if (target.isEmpty() || category.equals(target)) return;
        if (!allEntries.remove(edited)) return;
        sortedMode = null;
        filterSeq++;
        loadSeq++;
        visibleEntries.remove(edited);
        totalAll = totalAll.subtract(edited.amount());
        if (selected.remove(edited.message())) recomputeSelectedTotal();
        updateHeaderCounts();
        searchView.setVisibility(!selecting && !allEntries.isEmpty() ? View.VISIBLE : View.GONE);
        footerHint.setVisibility(!selecting && !allEntries.isEmpty() ? View.VISIBLE : View.GONE);
        headerSelectBtn.setVisibility(allEntries.isEmpty() ? View.GONE : View.VISIBLE);
        updateBottomBar();
        boolean empty = visibleEntries.isEmpty();
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            emptyView.setText(allEntries.isEmpty()
                ? "No expenses left in " + host.daily.displayName(category) + " for " + MONTH_YEAR.format(month.atDay(1)) + "."
                : "No matching expenses.");
        }
        adapter.notifyDataSetChanged();
    }

    private void recomputeSelectedTotal() {
        BigDecimal sum = BigDecimal.ZERO;
        for (var e : allEntries) {
            if (selected.contains(e.message())) sum = sum.add(e.amount());
        }
        selectedTotal = sum;
    }

    private void toggleEntry(Entry entry, CheckBox check) {
        if (entry.message().hasSplit()) return;
        boolean nowSelected;
        if (selected.contains(entry.message())) {
            selected.remove(entry.message());
            selectedTotal = selectedTotal.subtract(entry.amount());
            nowSelected = false;
        } else {
            selected.add(entry.message());
            selectedTotal = selectedTotal.add(entry.amount());
            nowSelected = true;
        }
        if (check != null && check.isChecked() != nowSelected) {
            check.setChecked(nowSelected);
        }
        updateHeaderCounts();
        updateBottomBar();
    }

    private void toggleSelectMode() {
        selecting = !selecting;
        if (!selecting) {
            selected.clear();
            selectedTotal = BigDecimal.ZERO;
        }
        refreshChrome();
        adapter.notifyDataSetChanged();
    }

    private void refreshChrome() {
        updateHeaderCounts();
        searchView.setVisibility(!selecting && !allEntries.isEmpty() ? View.VISIBLE : View.GONE);
        footerHint.setVisibility(!selecting && !allEntries.isEmpty() ? View.VISIBLE : View.GONE);
        headerSelectBtn.setVisibility(allEntries.isEmpty() ? View.GONE : View.VISIBLE);
        rebuildChips();
        updateBottomBar();
    }

    private void updateHeaderCounts() {
        if (selecting) {
            screen.setTitle(selected.size() + " Selected");
            headerSelectBtn.setText("Done");
            subtitleView.setText(money(selectedTotal) + " of " + money(totalAll));
        } else {
            screen.setTitle(host.daily.displayName(category));
            headerSelectBtn.setText("Select");
            subtitleView.setText(MONTH_YEAR.format(month.atDay(1)) + " · " + allEntries.size()
                + (allEntries.size() == 1 ? " expense" : " expenses") + " · " + money(totalAll));
        }
    }

    private void rebuildChips() {
        chipRow.removeAllViews();
        if (allEntries.isEmpty()) return;
        if (selecting) {
            var selectAll = screen.action(chipRow, "Select All " + allEntries.size(), () -> {
                for (var e : allEntries) {
                    if (!e.message().hasSplit()) selected.add(e.message());
                }
                recomputeSelectedTotal();
                updateHeaderCounts();
                updateBottomBar();
                adapter.notifyDataSetChanged();
            });
            selectAll.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));

            var samePayee = screen.action(chipRow, "Same Payee", () -> {
                var payees = new HashSet<String>();
                for (var e : allEntries) {
                    if (selected.contains(e.message())) payees.add(e.payeeKey());
                }
                if (payees.isEmpty()) {
                    Toast.makeText(host, "Select an expense first.", Toast.LENGTH_SHORT).show();
                    return;
                }
                for (var e : allEntries) {
                    if (!e.message().hasSplit() && payees.contains(e.payeeKey())) selected.add(e.message());
                }
                recomputeSelectedTotal();
                updateHeaderCounts();
                updateBottomBar();
                adapter.notifyDataSetChanged();
            });
            var spLp = new LinearLayout.LayoutParams(-2, -2);
            spLp.setMarginStart(screen.dp(8));
            samePayee.setLayoutParams(spLp);

            var clearBtn = screen.action(chipRow, "Clear", () -> {
                selected.clear();
                selectedTotal = BigDecimal.ZERO;
                updateHeaderCounts();
                updateBottomBar();
                adapter.notifyDataSetChanged();
            });
            var clLp = new LinearLayout.LayoutParams(-2, -2);
            clLp.setMarginStart(screen.dp(8));
            clearBtn.setLayoutParams(clLp);
        } else {
            addSortChip("Biggest First", SortMode.BIGGEST, false);
            addSortChip("Newest", SortMode.NEWEST, true);
            addSortChip("By Payee", SortMode.BY_PAYEE, true);
        }
    }

    private void addSortChip(String label, SortMode mode, boolean marginStart) {
        boolean active = sortMode == mode;
        var chip = screen.action(chipRow, label, () -> {
            if (sortMode == mode) return;
            sortMode = mode;
            rebuildChips();
            applyFilterAndSort();
        });
        chip.setBackground(screen.touch(active ? screen.theme.accent() : screen.theme.tint(), 20));
        chip.setTextColor(active ? ThemeTokens.accessible(screen.theme.onHero(), screen.theme.accent(), 4.5) : screen.theme.ink());
        var lp = new LinearLayout.LayoutParams(-2, -2);
        if (marginStart) lp.setMarginStart(screen.dp(8));
        chip.setLayoutParams(lp);
    }

    private SortMode sortedMode;
    private List<Entry> sortedEntries = List.of();

    private void applyFilterAndSort() {
        int request = ++filterSeq;
        var mode = sortMode;
        String filter = DailyLedger.key(searchQuery);
        var ready = mode == sortedMode ? sortedEntries : null;
        var source = ready == null ? List.copyOf(allEntries) : ready;
        host.readCategory(() -> {
            if (closed || request != filterSeq) return null;
            List<Entry> sorted = source;
            if (ready == null) {
                sorted = new ArrayList<>(source);
                sorted.sort((a, b) -> switch (mode) {
                    case BIGGEST -> b.amount().compareTo(a.amount());
                    case NEWEST -> Long.compare(b.message().date, a.message().date);
                    case BY_PAYEE -> {
                        int c = a.payee().compareToIgnoreCase(b.payee());
                        yield c != 0 ? c : b.amount().compareTo(a.amount());
                    }
                });
            }
            var matches = new ArrayList<Entry>();
            for (var entry : sorted) {
                if (filter.isEmpty() || entry.payeeKey().contains(filter)) matches.add(entry);
            }
            return List.of(sorted, matches);
        }, result -> {
            if (closed || request != filterSeq || result == null) return;
            sortedMode = mode;
            sortedEntries = result.get(0);
            visibleEntries.clear();
            visibleEntries.addAll(result.get(1));
            showFilteredRows();
            if (requestedAt != 0) {
                long start = requestedAt;
                requestedAt = 0;
                int seq = loadSeq;
                listView.postOnAnimation(() -> {
                    if (!closed && seq == loadSeq) android.util.Log.i("SmsWorkbenchPerf",
                        "category_request_to_frame_ms=" + (System.nanoTime() - start) / 1_000_000L);
                });
            }
        });
    }

    private void showFilteredRows() {
        boolean empty = visibleEntries.isEmpty();
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            emptyView.setText(allEntries.isEmpty()
                ? "No expenses left in " + host.daily.displayName(category) + " for " + MONTH_YEAR.format(month.atDay(1)) + "."
                : "No matching expenses.");
        }
        adapter.notifyDataSetChanged();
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
        BigDecimal sum = selectedTotal;

        var sheet = host.privateDialog();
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
            host.saveDailyDeferred(d -> {
                DailyLedger next = d;
                for (var m : itemsToMove) {
                    if (m.hasSplit()) continue;
                    next = next.with("category:" + m.fingerprint(), target);
                    if (rememberFuture) {
                        String vendor = DailyLedger.key(CategoryReview.merchant(m));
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
                selectedTotal = BigDecimal.ZERO;
                selecting = false;
                undoText.setText("Moved " + itemsToMove.size() + (itemsToMove.size() == 1 ? " expense" : " expenses")
                    + " to " + host.daily.displayName(target));
                undoBar.setVisibility(View.VISIBLE);
                reloadAndDrawAsync();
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
        host.saveDailyDeferred(d -> restore, () -> {
            undoBar.setVisibility(View.GONE);
            Toast.makeText(host, "Restored previous categories.", Toast.LENGTH_SHORT).show();
            reloadAndDrawAsync();
        });
    }

    private String money(BigDecimal amount) {
        return MoneyFormat.compact(amount);
    }
}
