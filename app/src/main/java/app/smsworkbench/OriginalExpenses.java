package app.smsworkbench;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class OriginalExpenses {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, d MMM");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private record Expense(Ledger.Message message, LocalDate date, String title, String details, BigDecimal amount, String searchable) {}

    private final FinancePanel screen;
    private final ZoneId zone;
    private final List<Ledger.Message> messages;
    private final FinanceAdjustments reconciled;
    private final DailyLedger data;
    private final LinearLayout monthBar;
    private final TextView count;
    private final TextView empty;
    private final ListView list;
    private final Rows rows = new Rows();
    private List<Expense> monthRows = Collections.emptyList();
    private String query = "";

    OriginalExpenses(MainActivity host, ZoneId zone, List<Ledger.Message> messages, FinanceAdjustments reconciled, DailyLedger data) {
        this.zone = zone;
        this.messages = messages;
        this.reconciled = reconciled;
        this.data = data;
        screen = new FinancePanel(host, "Original expense SMS");

        var controls = screen.body();
        controls.setPadding(screen.dp(16), 0, screen.dp(16), screen.dp(10));
        screen.root.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        monthBar = screen.column();
        controls.addView(monthBar);
        screen.gap(controls, 12);
        var searchField = screen.row();
        searchField.setBackground(screen.shape(screen.theme.surface(), 14));
        controls.addView(searchField, new LinearLayout.LayoutParams(-1, -2));
        var search = new EditText(host.dialogContext());
        search.setTextSize(14);
        search.setSingleLine();
        search.setHint("Search merchant or sender");
        search.setTextColor(screen.theme.ink());
        search.setHintTextColor(screen.theme.muted());
        search.setBackground(null);
        search.setPaddingRelative(screen.dp(14), screen.dp(6), screen.dp(14), screen.dp(6));
        search.setMinHeight(screen.dp(48));
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(screen.theme.muted()));
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.finance_search, 0, 0, 0);
        search.setCompoundDrawablePadding(screen.dp(10));
        searchField.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        var clear = screen.icon(searchField, R.drawable.finance_clear, "Clear search", () -> search.setText(""));
        clear.setBackground(screen.touch(screen.theme.surface(), 14));
        clear.setVisibility(View.GONE);
        search.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
            search.clearFocus();
            return true;
        });
        screen.gap(controls, 12);
        count = screen.text(controls, "", 13, screen.theme.muted(), true);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                filter();
            }
            @Override public void afterTextChanged(Editable text) {}
        });

        list = new ListView(host);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(screen.dp(8));
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setPadding(screen.dp(16), 0, screen.dp(16), screen.dp(16));
        list.setClipToPadding(true);
        list.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        list.setAdapter(rows);
        screen.root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        empty = screen.text(screen.root, "", 15, screen.theme.muted(), false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(screen.dp(16), screen.dp(14), screen.dp(16), screen.dp(14));
        list.setEmptyView(empty);

    }

    void open(YearMonth month) {
        select(month);
        screen.show();
    }

    private int generation;
    private void select(YearMonth month) {
        monthBar.removeAllViews();
        screen.month(monthBar, month, this::select);
        int request = ++generation;
        monthRows = Collections.emptyList();
        filter();
        empty.setText("Loading expenses...");
        screen.host.runOffMain(() -> {
            var expenses = new ArrayList<Expense>();
            for (var item : messages) {
                var received = Trip.effectiveInstant(item, zone).atZone(zone);
                if (!YearMonth.from(received).equals(month)) continue;
                var parts = data.allocations(reconciled, item);
                if (parts.isEmpty()) continue;
                var title = DailyLedger.vendor(item);
                var detail = TIME.format(received) + " · " + screen.host.paymentMethod(item);
                expenses.add(new Expense(item, received.toLocalDate(), title, detail, Ledger.total(parts),
                    (title + " " + item.sender).toLowerCase(Locale.ROOT)));
            }
            expenses.sort(Comparator.comparingLong((Expense expense) -> Trip.effectiveMs(expense.message(), zone)).reversed());
            return expenses;
        }, result -> {
            if (generation != request) return;
            monthRows = result;
            filter();
        });
    }

    private void filter() {
        rows.items = query.isEmpty() ? monthRows : monthRows.stream()
            .filter(expense -> expense.searchable().contains(query)).collect(java.util.stream.Collectors.toList());
        int n = rows.getCount();
        count.setText(n == 1 ? "1 SMS-detected expense" : n + " SMS-detected expenses");
        empty.setText(query.isEmpty() ? "No expense SMS for this month." : "No expenses match your search.");
        rows.notifyDataSetChanged();
        list.setSelection(0);
    }

    private final class Rows extends BaseAdapter {
        private List<Expense> items = Collections.emptyList();
        @Override public int getCount() { return items.size(); }
        @Override public Expense getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            var row = recycled instanceof ExpenseRow ? (ExpenseRow) recycled : new ExpenseRow();
            var item = getItem(position);
            boolean firstOfDay = position == 0 || !item.date().equals(getItem(position - 1).date());
            row.bind(item, firstOfDay, position == 0);
            return row;
        }
    }

    private final class ExpenseRow extends LinearLayout {
        private final LinearLayout card;
        private final TextView day, title, details, sender, amount;

        ExpenseRow() {
            super(screen.host);
            setOrientation(VERTICAL);
            day = screen.text(this, "", 13, screen.theme.muted(), true);
            if (android.os.Build.VERSION.SDK_INT >= 28) day.setAccessibilityHeading(true);

            card = screen.column();
            card.setMinimumHeight(screen.dp(74));
            card.setPadding(screen.dp(14), screen.dp(12), screen.dp(14), screen.dp(12));
            card.setBackground(screen.touch(screen.theme.surface(), 14));
            addView(card, new LinearLayout.LayoutParams(-1, -2));
            card.setFocusable(true);

            var config = getResources().getConfiguration();
            boolean stacked = config.fontScale >= 1.35f || config.screenWidthDp < 350;
            var heading = stacked ? screen.column() : screen.row();
            heading.setGravity(Gravity.TOP);
            card.addView(heading, new LinearLayout.LayoutParams(-1, -2));
            title = screen.text(heading, "", 15, screen.theme.ink(), true);
            amount = screen.text(heading, "", 15, screen.theme.expense(), true);
            if (stacked) {
                amount.setPadding(0, screen.dp(4), 0, 0);
            } else {
                title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                amount.setMaxWidth(screen.dp(149));
                amount.setGravity(Gravity.END);
                amount.setPaddingRelative(screen.dp(12), 0, 0, 0);
            }
            screen.gap(card, 6);
            details = screen.text(card, "", 13, screen.theme.muted(), false);
            sender = screen.text(card, "", 12, screen.theme.muted(), false);
            sender.setPadding(0, screen.dp(2), 0, 0);
        }

        void bind(Expense expense, boolean firstOfDay, boolean firstRow) {
            day.setVisibility(firstOfDay ? View.VISIBLE : View.GONE);
            if (firstOfDay) {
                day.setText(DAY.format(expense.date()));
                day.setPadding(screen.dp(2), screen.dp(firstRow ? 0 : 10), 0, screen.dp(7));
            }
            title.setText(expense.title());
            details.setText(expense.details());
            String source = expense.message().sender;
            sender.setText(source);
            sender.setVisibility(source.isEmpty() || source.equals(expense.title()) ? View.GONE : View.VISIBLE);
            amount.setText("−" + Trip.money(CategorySplit.paise(expense.amount())));
            card.setOnClickListener(view -> screen.host.showMessage(expense.message(), expense.amount()));
        }
    }
}
