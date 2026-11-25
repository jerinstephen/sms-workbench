package app.smsworkbench;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;

final class SpendingPie extends View {
    private final List<Map.Entry<String, BigDecimal>> rows;
    private final float[] ends;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Consumer<String> open;
    private int selected;
    private final int accent, surface;
    static int color(int accent, int i) {
        if (i == 0) return accent;
        float[] hsv = new float[3];
        Color.colorToHSV(accent, hsv);
        hsv[0] = (hsv[0] + i * 137.5f) % 360;
        hsv[1] = Math.max(.45f, hsv[1]);
        return Color.HSVToColor(hsv);
    }

    SpendingPie(Context context, SpendingReport report, Consumer<String> open, int accent, int surface) {
        super(context);
        this.rows = report.ranked;
        this.open = open;
        this.accent = accent;
        this.surface = surface;
        ends = new float[rows.size()];
        BigDecimal running = BigDecimal.ZERO;
        for (int i = 0; i < ends.length; i++) {
            running = running.add(rows.get(i).getValue());
            ends[i] = (float)(360 * running.doubleValue() / report.total.doubleValue());
        }
        ends[ends.length - 1] = 360;
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); // Accessible category rows follow the chart.
    }
    private float radius() { return Math.min(getWidth(), getHeight()) * .46f; }
    @Override protected void onDraw(Canvas canvas) {
        float x = getWidth()/2f, y = getHeight()/2f, r = radius(), start = 0;
        for (int i = 0; i < ends.length; i++) {
            paint.setColor(color(accent, i));
            canvas.drawArc(x-r,y-r,x+r,y+r,start-90,ends[i]-start,true,paint);
            start = ends[i];
        }
        paint.setColor(surface);
        canvas.drawCircle(x, y, r * .58f, paint);
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            float x=e.getX()-getWidth()/2f, y=e.getY()-getHeight()/2f;
            if (Math.hypot(x,y) <= radius() && Math.hypot(x,y) >= radius() * .58f) {
                double angle=(Math.toDegrees(Math.atan2(y,x))+450)%360;
                selected=0;
                while (selected+1<ends.length && angle>=ends[selected]) selected++;
                performClick();
            }
        }
        return true;
    }
    @Override public boolean performClick() {
        super.performClick();
        open.accept(rows.get(selected).getKey());
        return true;
    }
}
