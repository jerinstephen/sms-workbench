package app.smsworkbench;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.List;

/** Pre-rendered compact bitmaps (<= ~180dp) for RemoteViews rings, multi-color bars, and streak dots. */
final class WidgetBitmaps {
    record Segment(long weight, int color) {}

    private WidgetBitmaps() {}

    static int dp(Context context, int dp) {
        float density = context.getResources().getDisplayMetrics().density;
        return Math.max(1, Math.round(dp * density));
    }

    /** Crisp pace ring kept under ~160dp so RemoteViews stays well below bitmap limits. */
    static Bitmap paceRing(Context context, int sizeDp, double progressRatio, boolean pastPace, boolean notSetUp, ThemeTokens tokens) {
        int clampedDp = Math.max(36, Math.min(160, sizeDp));
        int px = dp(context, clampedDp);
        Bitmap bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        float stroke = Math.max(3f, px * 0.11f);
        float pad = stroke / 2f + 2f;
        RectF bounds = new RectF(pad, pad, px - pad, px - pad);

        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(stroke);
        track.setStrokeCap(Paint.Cap.ROUND);
        if (notSetUp) {
            track.setColor(tokens.muted());
            track.setAlpha(140);
            float dash = Math.max(4f, stroke * 1.15f);
            track.setPathEffect(new DashPathEffect(new float[]{dash, dash * 1.25f}, 0f));
            canvas.drawOval(bounds, track);
            return bitmap;
        }

        track.setColor(WidgetTheme.trackColor(tokens));
        canvas.drawOval(bounds, track);

        double clamped = Math.max(0.0, Math.min(1.0, progressRatio));
        float sweep = (float) (360.0 * (1.0 - clamped));
        if (pastPace) sweep = 360f;
        if (sweep > 0.5f) {
            Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeWidth(stroke);
            arc.setStrokeCap(Paint.Cap.ROUND);
            arc.setColor(pastPace ? WidgetTheme.amberText(tokens) : WidgetTheme.okColor(tokens));
            canvas.drawArc(bounds, -90f, sweep, false, arc);
        }
        return bitmap;
    }

    /** Horizontal rounded multi-segment bar (for Plan 4x2 and W5 This Month 4x2). */
    static Bitmap stackedBar(Context context, int widthDp, int heightDp, List<Segment> segments, boolean trailingDashedRest, ThemeTokens tokens) {
        int w = dp(context, Math.max(80, Math.min(240, widthDp)));
        int h = dp(context, Math.max(8, Math.min(28, heightDp)));
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        float radius = h / 2f;

        Path clip = new Path();
        clip.addRoundRect(new RectF(0f, 0f, w, h), radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(WidgetTheme.trackColor(tokens));
        canvas.drawRect(0f, 0f, w, h, bg);

        long total = 0L;
        if (segments != null) {
            for (var seg : segments) total += Math.max(0L, seg.weight());
        }
        if (total > 0L && segments != null) {
            float x = 0f;
            float gap = segments.size() > 1 ? Math.max(2f, dp(context, 2)) : 0f;
            for (int i = 0; i < segments.size(); i++) {
                var seg = segments.get(i);
                long val = Math.max(0L, seg.weight());
                if (val == 0L) continue;
                float segW = (i == segments.size() - 1) ? (w - x) : (w * ((float) val / (float) total));
                float right = Math.min(w, x + segW);
                if (trailingDashedRest && i == segments.size() - 1 && seg.color() == 0) {
                    Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    dashPaint.setColor(tokens.muted());
                    dashPaint.setAlpha(140);
                    dashPaint.setStyle(Paint.Style.STROKE);
                    dashPaint.setStrokeWidth(Math.max(2f, h * 0.25f));
                    dashPaint.setPathEffect(new DashPathEffect(new float[]{dp(context, 4), dp(context, 4)}, 0f));
                    canvas.drawLine(x + 2f, h / 2f, right - 2f, h / 2f, dashPaint);
                } else {
                    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                    p.setColor(seg.color());
                    canvas.drawRect(x, 0f, Math.max(x + 2f, right - (i < segments.size() - 1 ? gap : 0f)), h, p);
                }
                x = right;
            }
        }
        canvas.restore();
        return bitmap;
    }

    /** Crisp 28dp circular streak dot for W1 Week Streak (Monday through Sunday). */
    static Bitmap weekDayDot(Context context, WidgetStateRepository.DayStreakKind kind, ThemeTokens tokens) {
        int size = dp(context, 28);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        float cx = size / 2f;
        float cy = size / 2f;
        float r = size * 0.42f;
        float stroke = Math.max(2f, dp(context, 2));

        int okColor = WidgetTheme.okColor(tokens);
        int amberColor = WidgetTheme.amberText(tokens);
        int roseColor = WidgetTheme.roseColor(tokens);

        switch (kind) {
            case NO_SPEND -> {
                Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
                fill.setColor(okColor);
                canvas.drawCircle(cx, cy, r, fill);
                drawTick(canvas, cx, cy, r * 0.56f, tokens.dark() ? 0xFF0E2019 : 0xFFFFFFFF, stroke);
            }
            case UNDER_PACE -> {
                Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
                outline.setStyle(Paint.Style.STROKE);
                outline.setStrokeWidth(stroke);
                outline.setColor(okColor);
                canvas.drawCircle(cx, cy, r - stroke * 0.4f, outline);
                drawTick(canvas, cx, cy, r * 0.52f, okColor, stroke);
            }
            case OVER_PACE -> {
                Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                dot.setColor(amberColor);
                canvas.drawCircle(cx, cy, r * 0.36f, dot);
            }
            case TODAY -> {
                Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
                ring.setStyle(Paint.Style.STROKE);
                ring.setStrokeWidth(stroke);
                ring.setColor(roseColor);
                canvas.drawCircle(cx, cy, r - stroke * 0.4f, ring);
                Paint center = new Paint(Paint.ANTI_ALIAS_FLAG);
                center.setColor(roseColor);
                canvas.drawCircle(cx, cy, r * 0.25f, center);
            }
            case FUTURE -> {
                Paint dashed = new Paint(Paint.ANTI_ALIAS_FLAG);
                dashed.setStyle(Paint.Style.STROKE);
                dashed.setStrokeWidth(Math.max(1.5f, dp(context, 1)));
                dashed.setColor(tokens.muted());
                dashed.setAlpha(110);
                float dash = Math.max(3f, dp(context, 3));
                dashed.setPathEffect(new DashPathEffect(new float[]{dash, dash}, 0f));
                canvas.drawCircle(cx, cy, r - stroke * 0.4f, dashed);
            }
        }
        return bitmap;
    }

    private static void drawTick(Canvas canvas, float cx, float cy, float radius, int color, float stroke) {
        Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        tick.setStyle(Paint.Style.STROKE);
        tick.setStrokeWidth(stroke);
        tick.setStrokeCap(Paint.Cap.ROUND);
        tick.setStrokeJoin(Paint.Join.ROUND);
        tick.setColor(color);
        Path path = new Path();
        path.moveTo(cx - radius * 0.72f, cy + radius * 0.05f);
        path.lineTo(cx - radius * 0.16f, cy + radius * 0.58f);
        path.lineTo(cx + radius * 0.75f, cy - radius * 0.48f);
        canvas.drawPath(path, tick);
    }
}
