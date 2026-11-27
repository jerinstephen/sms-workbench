package app.smsworkbench;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;
import android.widget.RemoteViews;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class WidgetComparisonChart {
    static void bind(Context context, RemoteViews views, LocalDate today, ExpenseForecast forecast) {
        boolean ready = forecast != null && forecast.sufficient();
        views.setViewVisibility(R.id.daily_history, ready ? View.GONE : View.VISIBLE);
        views.setViewVisibility(R.id.daily_forecast_chart, ready ? View.VISIBLE : View.GONE);
        if (!ready) return;

        double[] values = new double[5];
        double peak = 0;
        for (int i = 0; i < values.length; i++) {
            values[i] = forecast.daily(today.plusDays(i + 1));
            peak = Math.max(peak, values[i]);
        }
        final int width = 720, baseline = 182;
        var bitmap = Bitmap.createBitmap(width, 218, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(bitmap);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextAlign(Paint.Align.CENTER);
        var weekdays = DateTimeFormatter.ofPattern("EEE", Locale.getDefault());
        var description = new StringBuilder("Five-day spending estimate. ");
        for (int i = 0; i < values.length; i++) {
            LocalDate date = today.plusDays(i + 1);
            float center = (i + .5f) * width / values.length;
            float top = baseline - (peak == 0 ? 0 : (float)(values[i] / peak) * 142);
            if (top < baseline) {
                var bar = new Path();
                float r = Math.min(9, baseline - top);
                bar.addRoundRect(center - 55, top, center + 55, baseline,
                    new float[]{r,r,r,r,0,0,0,0}, Path.Direction.CW);
                paint.setColor(0xff65ceae);
                canvas.drawPath(bar, paint);
            }
            paint.setColor(0xfff8f8f8);
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            paint.setTextSize(27);
            String amount = compact(values[i]);
            paint.setTextSize(27 * Math.min(1f, 134f / paint.measureText(amount)));
            canvas.drawText(amount, center, top - 9, paint);
            paint.setTypeface(Typeface.DEFAULT);
            paint.setColor(0xffccccce);
            paint.setTextSize(25);
            canvas.drawText(date.format(weekdays), center, baseline + 29, paint);
            description.append(date).append(", ").append(Math.round(values[i])).append(" rupees. ");
        }
        paint.setColor(0xff9a9a9c);
        paint.setStrokeWidth(1.5f);
        canvas.drawLine(0, baseline, width, baseline, paint);
        views.setImageViewBitmap(R.id.daily_forecast_chart, bitmap);
        views.setContentDescription(R.id.daily_forecast_chart, description.toString());
    }

    private static String compact(double value) {
        if (value >= 100000) return String.format(Locale.getDefault(), "₹%.1fL", value / 100000);
        if (value >= 1000) return String.format(Locale.getDefault(), "₹%.1fk", value / 1000);
        return "₹" + Math.round(value);
    }

    private WidgetComparisonChart() {}
}
