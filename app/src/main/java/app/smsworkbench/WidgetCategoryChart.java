package app.smsworkbench;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

record WidgetCategoryChart(Bitmap image, CharSequence legend) {
    private static final int[] COLORS = {0xff168774, 0xff729dea, 0xffe7a64c, 0xffad86d9};

    static WidgetCategoryChart from(List<WidgetSpendingInsights.Category> categories) {
        return from(categories, null);
    }

    static WidgetCategoryChart from(List<WidgetSpendingInsights.Category> categories, android.content.Context context) {
        if (categories.isEmpty()) return null;
        var total = categories.stream().map(WidgetSpendingInsights.Category::amount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        var icon = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(icon);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(14);
        var bounds = new RectF(10, 10, 86, 86);
        var legend = new SpannableStringBuilder();
        float offset = -90;
        int count = Math.min(categories.size(), COLORS.length);
        var used = BigDecimal.ZERO;
        for (int i = 0; i < count; i++) {
            var category = categories.get(i);
            boolean group = i == COLORS.length - 1 && categories.size() > COLORS.length;
            var amount = group ? total.subtract(used) : category.amount();
            var fraction = amount.divide(total, 8, RoundingMode.HALF_UP);
            float sweep = i == count - 1 ? 270 - offset : fraction.floatValue() * 360f;
            paint.setColor(COLORS[i]);
            if (count == 1) canvas.drawOval(bounds, paint);
            else if (sweep > 0) canvas.drawArc(bounds, offset + Math.min(1.2f, sweep / 4f),
                sweep - Math.min(2.4f, sweep / 2f), false, paint);
            offset += sweep;
            used = used.add(amount);
            if (i > 0) legend.append("\n");
            int mark = legend.length();
            legend.append("● ");
            legend.setSpan(new ForegroundColorSpan(COLORS[i]), mark, mark + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            legend.append(fraction.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toPlainString())
                .append("% ").append(group ? "Other categories" : category.name());
            if (context != null) legend.append("  ").append(FocusWidgetLayouts.spent(context, amount));
        }
        return new WidgetCategoryChart(icon, legend);
    }
}
