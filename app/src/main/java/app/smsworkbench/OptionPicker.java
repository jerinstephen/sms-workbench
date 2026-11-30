package app.smsworkbench;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** A compact selection field with a full-width, single-choice sheet. */
final class OptionPicker extends Spinner {
    private final String label;
    OptionPicker(Context context, String label, String[] values, int index) {
        super(context, Spinner.MODE_DIALOG);
        this.label = label;
        var theme = new ThemePreferences(context).resolve(context);
        var border = new GradientDrawable();
        border.setCornerRadius(dp(12));
        border.setColor(theme.tint());
        setBackground(border);
        setPadding(dp(12), 0, dp(8), 0);
        setMinimumHeight(dp(48));
        setAdapter(new ArrayAdapter<String>(context, android.R.layout.simple_spinner_item, values) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                var row = (TextView) super.getView(position, recycled, parent);
                row.setText(getItem(position));
                row.setTextColor(theme.ink());
                row.setTextSize(14);
                row.setPadding(dp(8),dp(8),dp(8),dp(8));
                row.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.trip_down, 0);
                return row;
            }
        });
        setSelection(Math.max(0, index));
        setContentDescription(label);
    }
    @Override public boolean performClick() {
        var labels = new String[getCount()];
        for (int i = 0; i < labels.length; i++) labels[i] = getItemAtPosition(i).toString();
        var theme = new ThemePreferences(getContext()).resolve(getContext());
        var context = new ContextThemeWrapper(getContext(),theme.dark()?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert);
        if ("Spending category".equals(label)) {
            var panel = new LinearLayout(context);
            panel.setOrientation(LinearLayout.VERTICAL);
            var search = new EditText(context);
            search.setSingleLine();
            search.setHint("Search all categories");
            panel.addView(search);
            var list = new ListView(context);
            panel.addView(list, new LinearLayout.LayoutParams(-1, dp(280)));
            var sheet = new AlertDialog.Builder(context).setTitle(label).setView(panel)
                .setNegativeButton("Cancel", null).create();
            var positions = new java.util.ArrayList<Integer>();
            java.util.function.Consumer<String> filter = query -> {
                positions.clear();
                var visible = new java.util.ArrayList<String>();
                for (int i = 0; i < labels.length; i++) {
                    if (!labels[i].toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT))) continue;
                    positions.add(i);
                    visible.add(labels[i]);
                }
                list.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_list_item_1, visible));
            };
            var quick = new LinearLayout(context);
            quick.setOrientation(LinearLayout.VERTICAL);
            panel.addView(quick, 0);
            LinearLayout line = null;
            int count = 0;
            for (String category : DailyLedger.QUICK_CATEGORIES) {
                int index = java.util.Arrays.asList(labels).indexOf(category);
                if (index < 0) continue;
                if (count++ % 3 == 0) {
                    line = new LinearLayout(context);
                    quick.addView(line);
                }
                var button = new Button(context);
                button.setAllCaps(false);
                button.setText(category);
                button.setOnClickListener(v -> { setSelection(index); sheet.dismiss(); });
                line.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
            }
            filter.accept("");
            search.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) { quick.setVisibility(s.length() == 0 ? View.VISIBLE : View.GONE); filter.accept(s.toString()); }
                public void afterTextChanged(android.text.Editable value) {}
            });
            list.setOnItemClickListener((parent, row, index, id) -> { setSelection(positions.get(index)); sheet.dismiss(); });
            sheet.show();
            return true;
        }
        var dialog = new AlertDialog.Builder(context).setTitle(label)
            .setSingleChoiceItems(labels, getSelectedItemPosition(), (sheet, index) -> {
                setSelection(index);
                sheet.dismiss();
            }).setNegativeButton("Cancel", null).create();
        dialog.show();
        var window = dialog.getWindow();
        if (window != null) {
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        return true;
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private int color(int attr) {
        var value = new TypedValue();
        getContext().getTheme().resolveAttribute(attr, value, true);
        return value.resourceId != 0 ? getContext().getColorStateList(value.resourceId).getDefaultColor() : value.data;
    }
}
