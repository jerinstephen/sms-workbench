package app.smsworkbench;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.function.Consumer;

final class BalanceChart extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<BankBalances.Point> points;
    private final long firstDay, span;
    private final int accent, grid;
    private final Consumer<BankBalances.Point> select;
    private final float density;
    private final double min, max;
    private int selected;

    BalanceChart(Context context, List<BankBalances.Point> points, YearMonth month, int accent, int grid) {
        this(context, points, month.atDay(1), month.atEndOfMonth(), accent, grid, null);
    }

    BalanceChart(Context context, List<BankBalances.Point> points, LocalDate from, LocalDate until,
                 int accent, int grid, Consumer<BankBalances.Point> select) {
        super(context);
        this.points = points;
        firstDay = from.toEpochDay();
        span = Math.max(1, until.toEpochDay() - firstDay);
        this.accent = accent;
        this.grid = grid;
        this.select = select;
        density = context.getResources().getDisplayMetrics().density;
        double minVal = Double.POSITIVE_INFINITY;
        double maxVal = Double.NEGATIVE_INFINITY;
        for (int i = 0, n = points.size(); i < n; i++) {
            double v = points.get(i).snapshot().amount().doubleValue();
            if (v < minVal) minVal = v;
            if (v > maxVal) maxVal = v;
        }
        min = points.isEmpty() ? 0 : minVal;
        max = points.isEmpty() ? 0 : maxVal;
        setClickable(select != null && !points.isEmpty());
        setContentDescription("Daily balance chart. Activate to read the selected reported balance.");
    }

    private float x(int index) {
        float padding = 12 * density;
        return padding + (getWidth() - 2 * padding) * (points.get(index).day().toEpochDay() - firstDay) / span;
    }

    private float y(int index) {
        float padding = 12 * density;
        double value = points.get(index).snapshot().amount().doubleValue();
        double ratio = min == max ? .5 : (max - value) / (max - min);
        return padding + (getHeight() - 2 * padding) * (float) ratio;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (points.isEmpty() || getWidth() <= 24 * density || getHeight() <= 24 * density) return;
        float padding = 12 * density;
        float bottom = getHeight() - padding;
        for (int i = 0; i < 3; i++) {
            float y = padding + (bottom - padding) * i / 2;
            paint.setColor(grid);
            paint.setStrokeWidth(density);
            canvas.drawLine(padding, y, getWidth() - padding, y, paint);
        }
        var line = new Path();
        line.moveTo(x(0), y(0));
        for (int i = 1; i < points.size(); i++) line.lineTo(x(i), y(i));
        if (points.size() > 1) {
            var fill = new Path(line);
            fill.lineTo(x(points.size() - 1), bottom);
            fill.lineTo(x(0), bottom);
            fill.close();
            paint.setShader(new LinearGradient(0, padding, 0, bottom,
                (accent & 0x00FFFFFF) | 0x35000000, accent & 0x00FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawPath(fill, paint);
            paint.setShader(null);
        }
        paint.setColor(accent);
        paint.setStrokeWidth(2 * density);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawPath(line, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < points.size(); i++) canvas.drawCircle(x(i), y(i), (i == selected ? 4 : 2.7f) * density, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isClickable()) return super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            for (int i = 0; i < points.size(); i++)
                if (Math.abs(x(i) - event.getX()) < Math.abs(x(selected) - event.getX())) selected = i;
            invalidate();
            return performClick();
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        if (select == null || points.isEmpty()) return false;
        select.accept(points.get(selected));
        return true;
    }
}
