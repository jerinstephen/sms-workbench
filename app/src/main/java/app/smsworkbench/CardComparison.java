package app.smsworkbench;

import android.content.Context;
import android.graphics.*;
import android.widget.RemoteViews;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;

record CardComparison(Map<LocalDate, BigDecimal> purchases, ExpenseForecast forecast, BigDecimal saved, ExpenseForecast prior, String suffix, PostStatementSpend postStatement) {
    void bind(Context context, RemoteViews views, LocalDate today) {
        boolean ready = forecast.sufficient();
        double[] values = new double[10];
        BigDecimal actual = BigDecimal.ZERO;
        double prediction = 0, peak = 1;
        var description = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            LocalDate day = today.plusDays(i - 4);
            if (i < 5) {
                BigDecimal amount = purchases.getOrDefault(day, BigDecimal.ZERO);
                actual = actual.add(amount);
                values[i] = amount.doubleValue();
            } else if (ready) {
                values[i] = forecast.daily(day);
                prediction += values[i];
            } else continue;
            peak = Math.max(peak, values[i]);
            description.append(day).append(i < 5 ? " recorded " : " estimated ")
                .append(Math.round(values[i])).append(" rupees. ");
        }
        views.setTextViewText(R.id.cc_actual, FocusWidgetLayouts.spent(context, actual));
        String priorText = "Past 5-day estimate · insufficient earlier history";
        if (saved != null || prior.sufficient()) {
            double sum = 0;
            for (int i = 0; i < 5; i++) sum += prior.daily(today.minusDays(4 - i));
            BigDecimal expected = saved != null ? saved : BigDecimal.valueOf(sum).setScale(0, RoundingMode.HALF_UP);
            BigDecimal difference = actual.subtract(expected);
            String variance = difference.signum() == 0 ? "on estimate" : SpendingWidget.money(context, difference.abs())
                + (difference.signum() > 0 ? " above" : " below");
            priorText = (saved == null ? "Rebuilt 5-day estimate " : "Original 5-day forecast ") + SpendingWidget.money(context, expected) + " · " + variance + " so far";
        }
        views.setTextViewText(R.id.cc_prior_estimate, priorText);
        views.setTextViewText(R.id.cc_predicted, ready ? SpendingWidget.money(context,
            BigDecimal.valueOf(prediction).setScale(0, RoundingMode.HALF_UP)) : "—");
        if (!ready) views.setTextViewText(R.id.cc_predicted_period, "More history needed");

        var image = Bitmap.createBitmap(700, 216, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(image);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 10; i++) {
            float x = 35 + 70*i;
            float top = 145 - (float)(values[i] / peak) * 114;
            if (top < 145) {
                var bar = new Path();
                bar.addRoundRect(x-27, top, x+27, 145, 4, 4, Path.Direction.CW);
                paint.setColor(i < 5 ? FocusWidgetLayouts.SPENT_RED : 0xffffc553);
                if (i < 5) canvas.drawPath(bar, paint);
                else {
                    canvas.save();
                    canvas.clipPath(bar);
                    paint.setStrokeWidth(3);
                    for (float offset = -120; offset < 58; offset += 12)
                        canvas.drawLine(x-27+offset,145,x-27+offset+116,29,paint);
                    canvas.restore();
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawPath(bar, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
            }
            paint.setTextSize(21);
            paint.setColor(0xffe4ddee);
            canvas.drawText(Integer.toString(today.plusDays(i-4).getDayOfMonth()), x, 170, paint);
        }
        paint.setColor(0xffc5b8d7);
        paint.setStrokeWidth(2);
        canvas.drawLine(0,146,700,146,paint);
        paint.setPathEffect(new DashPathEffect(new float[]{5,5},0));
        canvas.drawLine(350,27,350,146,paint);
        paint.setPathEffect(null);
        paint.setTextSize(20);
        canvas.drawText("Today",350,20,paint);
        if (!ready) canvas.drawText("Forecast unavailable",525,91,paint);
        var fmt = DateTimeFormatter.ofPattern("d MMM");
        canvas.drawText(today.minusDays(4).format(fmt)+" – "+today.format(fmt),175,204,paint);
        canvas.drawText(today.plusDays(1).format(fmt)+" – "+today.plusDays(5).format(fmt),525,204,paint);
        views.setImageViewBitmap(R.id.cc_chart,image);
        views.setContentDescription(R.id.cc_chart,description.toString());
    }
}
