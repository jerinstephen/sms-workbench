package app.smsworkbench;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class OriginalExpenses {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM · HH:mm");
    private record Expense(Ledger.Message message, String title, String details, BigDecimal amount, String searchable) {}

    private final FinancePanel screen;
    private final ZoneId zone;
    private final List<Ledger.Message> messages;
    private final FinanceAdjustments reconciled;
    private final DailyLedger data;
    private final LinearLayout monthBar;
    private final TextView count;
    private final TextView empty;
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
        controls.setPadding(screen.dp(16), 0, screen.dp(16), screen.dp(8));
        screen.root.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        monthBar = screen.column();
        controls.addView(monthBar);
        screen.gap(controls, 8);
        var search = new EditText(host.dialogContext());
        search.setTextSize(14);
        search.setSingleLine();
        search.setHint("Search merchant or sender");
        search.setTextColor(screen.theme.ink());
        search.setHintTextColor(screen.theme.muted());
        search.setBackground(screen.shape(screen.theme.surface(), 12));
        search.setPadding(screen.dp(12), 0, screen.dp(12), 0);
        search.setMinHeight(screen.dp(48));
        controls.addView(search, new LinearLayout.LayoutParams(-1, -2));
        screen.gap(controls, 8);
        count = screen.text(controls, "", 13, screen.theme.muted(), true);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                filter();
            }
            @Override public void afterTextChanged(Editable text) {}
        });

        var list = new ListView(host);
        list.setDividerHeight(screen.dp(1));
        list.setPadding(screen.dp(16), 0, screen.dp(16), screen.dp(12));
        list.setClipToPadding(false);
        list.setAdapter(rows);
        screen.root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        empty = screen.text(screen.root, "", 15, screen.theme.muted(), false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(screen.dp(16), screen.dp(14), screen.dp(16), screen.dp(14));
        list.setEmptyView(empty);
        list.setOnItemClickListener((parent, view, position, id) -> {
            var item = rows.getItem(position);
            host.showMessage(item.message(), item.amount());
        });
    }

    void open(YearMonth month) {
        select(month);
        screen.show();
    }

    private void select(YearMonth month) {
        monthBar.removeAllViews();
        screen.month(monthBar, month, this::select);
        var expenses = new ArrayList<Expense>();
        for (var item : messages) {
            var received = Instant.ofEpochMilli(item.date).atZone(zone);
            if (!YearMonth.from(received).equals(month)) continue;
            var parts = data.allocations(reconciled, item);
            if (parts.isEmpty()) continue;
            var title = DailyLedger.vendor(item);
            var detail = DATE.format(received) + " · " + screen.host.paymentMethod(item);
            expenses.add(new Expense(item, title, detail, Ledger.total(parts),
                (title + " " + item.sender).toLowerCase(Locale.ROOT)));
        }
        expenses.sort(Comparator.comparingLong((Expense expense) -> expense.message().date).reversed());
        monthRows = expenses;
        filter();
    }

    private void filter() {
        rows.items = query.isEmpty() ? monthRows : monthRows.stream()
            .filter(expense -> expense.searchable().contains(query)).collect(java.util.stream.Collectors.toList());
        int n = rows.getCount();
        count.setText(n == 1 ? "1 SMS-detected expense" : n + " SMS-detected expenses");
        empty.setText(query.isEmpty() ? "No expense SMS for this month." : "No expenses match your search.");
        rows.notifyDataSetChanged();
    }

    private final class Rows extends BaseAdapter {
        private List<Expense> items = Collections.emptyList();
        @Override public int getCount() { return items.size(); }
        @Override public Expense getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            var row = recycled instanceof ExpenseRow ? (ExpenseRow) recycled : new ExpenseRow();
            row.bind(getItem(position));
            return row;
        }
    }

    private final class ExpenseRow extends LinearLayout {
        private final TextView title, details, amount;

        ExpenseRow() {
            super(screen.host);
            setGravity(Gravity.CENTER_VERTICAL);
            setBaselineAligned(false);
            setMinimumHeight(screen.dp(68));
            setPadding(screen.dp(12), screen.dp(8), screen.dp(12), screen.dp(8));
            setBackground(screen.touch(screen.theme.surface(), 12));
            var labels = screen.column();
            addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            title = screen.text(labels, "", 15, screen.theme.ink(), true);
            details = screen.text(labels, "", 13, screen.theme.muted(), false);
            details.setPadding(0, screen.dp(3), 0, 0);
            amount = screen.text(this, "", 15, screen.theme.expense(), true);
            amount.setMaxWidth(screen.dp(142));
            amount.setGravity(Gravity.END);
            amount.setPadding(screen.dp(8), 0, 0, 0);
        }

        void bind(Expense expense) {
            title.setText(expense.title());
            details.setText(expense.details() + (expense.title().equals(expense.message().sender) || expense.message().sender.isEmpty()
                ? "" : "\n" + expense.message().sender));
            amount.setText("−" + Trip.money(CategorySplit.paise(expense.amount())));
        }
    }
}
