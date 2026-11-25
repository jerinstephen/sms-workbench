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
        var border = new GradientDrawable();
        border.setCornerRadius(dp(12));
        border.setColor(color(android.R.attr.colorBackground));
        border.setStroke(dp(1), color(android.R.attr.colorControlNormal));
        setBackground(border);
        setPadding(dp(12), 0, dp(8), 0);
        setMinimumHeight(dp(48));
        setAdapter(new ArrayAdapter<String>(context, android.R.layout.simple_spinner_item, values) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                var row = (TextView) super.getView(position, recycled, parent);
                row.setText(getItem(position));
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
        var dialog = new AlertDialog.Builder(getContext()).setTitle(label)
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
