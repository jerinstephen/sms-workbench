package app.smsworkbench;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

final class FinancePanel {
    static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy");
    final MainActivity host;
    final ThemeTokens theme;
    final LinearLayout root;
    private final Dialog dialog;
    private final LinearLayout header;
    private final TextView heading;

    FinancePanel(MainActivity host, String title) {
        this.host = host;
        theme = host.themeTokens();
        dialog = new Dialog(host, ThemeAttrs.themeResId(host));
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        root = column();
        root.setBackgroundColor(theme.background());
        root.setFocusableInTouchMode(true);
        header = row();
        header.setPadding(dp(16), dp(8), dp(16), dp(10));
        root.addView(header);
        icon(header, R.drawable.trip_back, "Close " + title, dialog::dismiss);
        heading = text(header, title, 22, theme.ink(), true);
        heading.setPadding(dp(8), dp(5), 0, dp(5));
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        dialog.setContentView(root);
    }

    void dismiss() { dialog.dismiss(); }

    void onDismiss(Runnable listener) {
        dialog.setOnDismissListener(d -> { if (listener != null) listener.run(); });
    }

    void setTitle(String title) { heading.setText(title); }

    void menu(Consumer<View> showMenu) {
        var more = icon(header, R.drawable.finance_more, "More actions", () -> {});
        more.setOnClickListener(showMenu::accept);
    }

    Button headerAction(String label, Runnable action) {
        return action(header, label, action);
    }

    void show() {
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(theme.background()));
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            if (!host.screenshotsAllowed()) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setLayout(-1, -1);
        root.requestFocus();
    }

    ScrollView scroll() {
        var scroll = new ScrollView(host);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return scroll;
    }

    LinearLayout body() {
        var body = column();
        body.setPadding(dp(16), 0, dp(16), dp(16));
        return body;
    }

    void month(LinearLayout parent, YearMonth month, Consumer<YearMonth> select) {
        var row = row();
        parent.addView(row);
        icon(row, R.drawable.finance_previous, "Previous month", () -> select.accept(month.minusMonths(1)));
        var title = text(row, month.format(MONTH), 17, theme.ink(), true);
        title.setGravity(Gravity.CENTER);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        icon(row, R.drawable.trip_next, "Next month", () -> select.accept(month.plusMonths(1)));
    }

    LinearLayout card(LinearLayout parent, int color) {
        var card = column();
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        var bg = shape(color, ThemeTokens.CARD_RADIUS);
        if (color == theme.surface()) bg.setStroke(dp(1), theme.divider());
        card.setBackground(bg);
        var dimensions = new LinearLayout.LayoutParams(-1, -2);
        dimensions.topMargin = dp(8);
        parent.addView(card, dimensions);
        return card;
    }

    Button action(LinearLayout parent, String label, Runnable action) {
        var button = new Button(host.dialogContext());
        button.setText(label);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setTextColor(theme.ink());
        button.setMinHeight(dp(ThemeTokens.TOUCH));
        button.setMinimumHeight(dp(ThemeTokens.TOUCH));
        button.setPadding(dp(14), dp(5), dp(14), dp(5));
        button.setBackground(touch(theme.chip(), ThemeTokens.CHIP_RADIUS));
        button.setStateListAnimator(null);
        button.setOnClickListener(view -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(-2, -2));
        return button;
    }

    ImageButton icon(LinearLayout parent, int image, String label, Runnable action) {
        var button = new ImageButton(host);
        button.setImageResource(image);
        button.setColorFilter(theme.accent());
        button.setBackground(touch(theme.tint(), 12));
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setOnClickListener(view -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return button;
    }

    TextView text(LinearLayout parent, String text, int sp, int color, boolean bold) {
        var view = new TextView(host);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        parent.addView(view);
        return view;
    }

    GradientDrawable shape(int color, int radius) {
        var drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    RippleDrawable touch(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf((theme.accent() & 0xFFFFFF) | 0x33000000), shape(color, radius), null);
    }

    LinearLayout row() {
        var row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        return row;
    }

    LinearLayout column() {
        var column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    void gap(LinearLayout parent, int height) { parent.addView(new View(host), new LinearLayout.LayoutParams(1, dp(height))); }

    int dp(int size) { return Math.round(size * host.getResources().getDisplayMetrics().density); }
}
