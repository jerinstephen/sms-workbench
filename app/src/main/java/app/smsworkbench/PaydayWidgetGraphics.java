package app.smsworkbench;

import android.content.Context;
import android.graphics.*;

final class PaydayWidgetGraphics {
    static final int UPI_ACCENT = 0xFFE87EA1;
    static final int CARD_ACCENT = 0xFFB589F5;
    static final int AMBER = 0xFFF5C451;
    static final int TRACK = 0xFF2D323D;
    static final int ON_TRACK_BG = 0xFF1A3A2B;
    static final int ON_TRACK_TEXT = 0xFF7BE0A8;
    static final int AMBER_BG = 0xFF3E3219;

    static Bitmap ring(Context context, float fraction, int color, int trackColor) {
        int size = px(context, 92);
        float stroke = px(context, 8);
        var bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(bitmap);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setStrokeCap(Paint.Cap.ROUND);
        var bounds = new RectF(stroke, stroke, size - stroke, size - stroke);
        paint.setColor(trackColor);
        canvas.drawOval(bounds, paint);
        float clamped = Math.max(0f, Math.min(1f, fraction));
        if (clamped > 0f) {
            paint.setColor(color);
            canvas.drawArc(bounds, -90f, 360f * clamped, false, paint);
        }
        return bitmap;
    }

    static Bitmap ring(Context context, float fraction, int color) {
        return ring(context, fraction, color, TRACK);
    }

    static Bitmap lockedRing(Context context, int iconColor) {
        int size = px(context, 92);
        float stroke = px(context, 7);
        var bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(bitmap);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(TRACK);
        var bounds = new RectF(stroke, stroke, size - stroke, size - stroke);
        canvas.drawOval(bounds, paint);

        paint.setColor(iconColor);
        paint.setStrokeWidth(px(context, 2.2f));
        float cx = size / 2f;
        float cy = size / 2f;
        float w = px(context, 10);
        float h = px(context, 8);
        canvas.drawRoundRect(new RectF(cx - w, cy - h * 0.2f, cx + w, cy + h), px(context, 2), px(context, 2), paint);
        canvas.drawArc(new RectF(cx - w * 0.6f, cy - h * 1.1f, cx + w * 0.6f, cy + h * 0.1f), 180, 180, false, paint);
        return bitmap;
    }

    static Bitmap setupRing(Context context, int color) {
        int size = px(context, 82);
        float stroke = px(context, 2.5f);
        var bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(bitmap);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(0xFF5A6070);
        paint.setPathEffect(new DashPathEffect(new float[]{px(context, 5), px(context, 5)}, 0));
        var bounds = new RectF(stroke * 2, stroke * 2, size - stroke * 2, size - stroke * 2);
        canvas.drawOval(bounds, paint);

        paint.setPathEffect(null);
        paint.setColor(color);
        float cx = size / 2f;
        float cy = size / 2f;
        float r = px(context, 9);
        canvas.drawRoundRect(new RectF(cx - r, cy - r * 0.8f, cx + r, cy + r), px(context, 2), px(context, 2), paint);
        canvas.drawLine(cx - r, cy - r * 0.25f, cx + r, cy - r * 0.25f, paint);
        return bitmap;
    }

    static Bitmap progressBar(Context context, float fraction, int color, int trackColor) {
        int width = px(context, 260);
        int height = px(context, 8);
        var bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(bitmap);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = height / 2f;
        paint.setColor(trackColor);
        canvas.drawRoundRect(new RectF(0, 0, width, height), r, r, paint);
        float fillW = Math.max(0f, Math.min(1f, fraction)) * width;
        if (fillW > 0f) {
            paint.setColor(color);
            canvas.drawRoundRect(new RectF(0, 0, Math.max(height, fillW), height), r, r, paint);
        }
        return bitmap;
    }

    static Bitmap progressBar(Context context, float fraction, int color) {
        return progressBar(context, fraction, color, TRACK);
    }

    static Bitmap splitBar(Context context, int upiPercent, int upiColor, int cardColor) {
        int width = px(context, 140);
        int height = px(context, 8);
        var bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(bitmap);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = height / 2f;
        paint.setColor(cardColor);
        canvas.drawRoundRect(new RectF(0, 0, width, height), r, r, paint);
        float split = Math.max(0.08f, Math.min(0.92f, upiPercent / 100f)) * width;
        paint.setColor(upiColor);
        canvas.drawRoundRect(new RectF(0, 0, split, height), r, r, paint);
        return bitmap;
    }

    static Bitmap paceDots(Context context, int total, int filled, int color) {
        int dot = px(context, 6);
        int gap = px(context, 4);
        int width = total * dot + Math.max(0, total - 1) * gap;
        var bitmap = Bitmap.createBitmap(width, dot, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(bitmap);
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < total; i++) {
            paint.setColor(i < filled ? color : TRACK);
            float cx = i * (dot + gap) + dot / 2f;
            canvas.drawCircle(cx, dot / 2f, dot / 2f, paint);
        }
        return bitmap;
    }

    private static int px(Context context, float dp) {
        return Math.max(1, Math.round(dp * context.getResources().getDisplayMetrics().density));
    }
}
