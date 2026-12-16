package app.smsworkbench;

import android.content.Context;
import android.graphics.*;

final class MoneyWidgetGraphics {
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

    private static int px(Context context, float dp) {
        return Math.max(1, Math.round(dp * context.getResources().getDisplayMetrics().density));
    }
}
