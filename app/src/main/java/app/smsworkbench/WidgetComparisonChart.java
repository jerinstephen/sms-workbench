package app.smsworkbench;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import java.math.BigDecimal;
import java.math.RoundingMode;

final class WidgetComparisonChart {
    static Bitmap draw(Context context, BigDecimal today, BigDecimal yesterday, BigDecimal average) {
        int width = 480;
        int baseline = 110;
        var bitmap = Bitmap.createBitmap(width, 116, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(bitmap);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        var values = new BigDecimal[]{today, yesterday, average};
        var colors = new int[]{R.color.widget_bar_today, R.color.widget_bar_yesterday, R.color.widget_bar_average};
        var peak = today.max(yesterday).max(average);
        paint.setColor(context.getColor(R.color.widget_divider));
        paint.setAlpha(90);
        canvas.drawLine(0, baseline / 2f, width, baseline / 2f, paint);
        if (peak.signum() > 0) {
            for (int i = 0; i < values.length; i++) {
                float height = values[i].divide(peak, 8, RoundingMode.HALF_UP).floatValue() * (baseline - 2);
                if (height <= 0) continue;
                float center = (i + .5f) * width / values.length;
                paint.setColor(context.getColor(colors[i]));
                var bar = new android.graphics.Path();
                float radius = Math.min(8, height / 2);
                bar.addRoundRect(center - 32, baseline - height, center + 32, baseline,
                    new float[]{radius, radius, radius, radius, 0, 0, 0, 0}, android.graphics.Path.Direction.CW);
                canvas.drawPath(bar, paint);
            }
        }
        paint.setColor(context.getColor(R.color.widget_divider));
        canvas.drawLine(0, baseline, width, baseline, paint);
        return bitmap;
    }

    private WidgetComparisonChart() {}
}
