package app.smsworkbench;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

final class BreakdownBar extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float share;
    private final int accent;
    private final int track;

    BreakdownBar(Context context, double share, int accent, int track) {
        super(context);
        this.share = (float) Math.max(0, Math.min(1, share));
        this.accent = accent;
        this.track = track;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float radius = getHeight() / 2f;
        paint.setColor(track);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, paint);
        paint.setColor(accent);
        canvas.drawRoundRect(0, 0, getWidth() * share, getHeight(), radius, radius, paint);
    }
}
