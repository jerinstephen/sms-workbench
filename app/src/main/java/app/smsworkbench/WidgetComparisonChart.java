package app.smsworkbench;

import android.content.Context;
import android.graphics.*;
import android.widget.RemoteViews;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class WidgetComparisonChart {
    static void bind(Context context, RemoteViews views, LocalDate today, WidgetSpendingInsights insights,
            ExpenseForecast forecast) {
        double[] values = new double[7];
        values[0] = insights.yesterday().doubleValue();
        values[1] = insights.today().doubleValue();
        int count = forecast.sufficient() ? 7 : 2;
        double peak = Math.max(1, Math.max(values[0], values[1]));
        for (int i = 2; i < count; i++) {
            values[i] = forecast.daily(today.plusDays(i - 1));
            peak = Math.max(peak, values[i]);
        }
        var image = Bitmap.createBitmap(560, 164, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(image);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float baseline = 127;
        float[] heights = new float[count];
        for (int i = 0; i < count; i++) heights[i] = baseline - (float)(values[i] / peak) * 91;
        paint.setColor(context.getColor(R.color.widget_divider));
        for (int n = 0; n < 3; n++) canvas.drawLine(40, baseline - 45*n, 520, baseline - 45*n, paint);
        int recorded = context.getColor(R.color.widget_bar_today);
        int predicted = context.getColor(R.color.widget_bar_average);
        segment(canvas, paint, heights, 0, 1, recorded, false, baseline);
        if (count == 7) segment(canvas, paint, heights, 1, 6, predicted, true, baseline);
        var desc = new StringBuilder();
        var weekday = DateTimeFormatter.ofPattern("EEE", Locale.getDefault());
        for (int i = 0; i < 7; i++) {
            float x = 40 + 80*i;
            LocalDate date = today.plusDays(i - 1);
            String label = i == 0 ? "Yest." : i == 1 ? "Today" : date.format(weekday);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setColor(context.getColor(R.color.widget_secondary));
            paint.setTextSize(21);
            canvas.drawText(label, x, 157, paint);
            if (i >= count) continue;
            paint.setColor(i < 2 ? recorded : predicted);
            canvas.drawCircle(x, heights[i], 4.5f, paint);
            paint.setColor(context.getColor(R.color.widget_text));
            paint.setTextSize(22);
            String amount = compact(values[i]);
            paint.setTextSize(22 * Math.min(1f, 76f / Math.max(1f, paint.measureText(amount))));
            canvas.drawText(amount, x, heights[i] - 9, paint);
            desc.append(date).append(i == 1 ? " spent so far " : i == 0 ? " spent " : " forecast ")
                .append(Math.round(values[i])).append(" rupees. ");
        }
        views.setImageViewBitmap(R.id.focus_comparison_chart, image);
        views.setContentDescription(R.id.focus_comparison_chart, desc.toString());
    }

    private static String compact(double value) {
        if (value >= 100000) return String.format(Locale.getDefault(), "₹%.1fL", value / 100000);
        if (value >= 1000) return String.format(Locale.getDefault(), "₹%.1fk", value / 1000);
        return "₹" + Math.round(value);
    }

    private static void segment(Canvas canvas, Paint paint, float[] y, int start, int end, int color,
            boolean dashed, float baseline) {
        Path line = new Path();
        line.moveTo(40 + 80*start, y[start]);
        for (int i = start + 1; i <= end; i++) line.lineTo(40 + 80*i, y[i]);
        Path area = new Path(line);
        area.lineTo(40 + 80*end, baseline);
        area.lineTo(40 + 80*start, baseline);
        area.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setAlpha(dashed ? 38 : 62);
        canvas.drawPath(area, paint);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3.5f);
        if (dashed) paint.setPathEffect(new DashPathEffect(new float[]{8, 5}, 0));
        canvas.drawPath(line, paint);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
    }

    private WidgetComparisonChart() {}
}
