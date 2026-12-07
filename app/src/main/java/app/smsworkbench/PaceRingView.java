package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Circular daily pace ring with tabular amount + calm status subtitle and full TalkBack summary. */
public class PaceRingView extends View {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint amountPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private float sweepRatio = 0f;
    private boolean pastPace = false;
    private String centerAmount = "₹0";
    private String centerSubtitle = "left today";

    public PaceRingView(Context context) {
        this(context, null);
    }

    public PaceRingView(Context context, AttributeSet attrs) {
        super(context, attrs);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        amountPaint.setTextAlign(Paint.Align.CENTER);
        amountPaint.setTypeface(Typeface.DEFAULT_BOLD);
        amountPaint.setFontFeatureSettings("tnum");

        subPaint.setTextAlign(Paint.Align.CENTER);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        applyTokens(null);
    }

    void applyTokens(ThemeTokens tokens) {
        var ctx = getContext();
        trackPaint.setColor(tokens != null ? tokens.chip() : ThemeAttrs.color(ctx, R.attr.wbChip, 0xFF2A2630));
        int okColor = tokens != null ? tokens.income() : ThemeAttrs.color(ctx, R.attr.wbOk, 0xFF7FD1B0);
        int amberColor = tokens != null ? tokens.attention() : ThemeAttrs.color(ctx, R.attr.wbAttention, 0xFFF2C26B);
        arcPaint.setColor(pastPace ? amberColor : okColor);
        amountPaint.setColor(tokens != null ? tokens.ink() : ThemeAttrs.color(ctx, R.attr.wbText, 0xFFF4EFF3));
        subPaint.setColor(tokens != null ? tokens.muted() : ThemeAttrs.color(ctx, R.attr.wbTextMuted, 0xFFA9A2AF));
        invalidate();
    }

    void bind(PaydayPlan.PaceSnapshot snap, ThemeTokens tokens) {
        if (snap == null || !snap.hasPayday()) {
            sweepRatio = 0f;
            pastPace = false;
            centerAmount = "—";
            centerSubtitle = "no pace set";
            setContentDescription("Today's pace is not set up yet.");
            applyTokens(tokens);
            return;
        }
        pastPace = snap.leftToday().signum() < 0;
        if (snap.pace().signum() <= 0) {
            sweepRatio = snap.spentToday().signum() > 0 ? 1f : 0f;
        } else if (pastPace) {
            sweepRatio = 1f;
        } else {
            sweepRatio = Math.max(0f, Math.min(1f, snap.leftToday()
                .divide(snap.pace(), 4, RoundingMode.HALF_UP).floatValue()));
        }
        if (pastPace) {
            centerAmount = MoneyFormat.whole(snap.leftToday().abs());
            centerSubtitle = "past pace";
            setContentDescription(centerAmount + " past today's pace of " + MoneyFormat.whole(snap.pace())
                + ". Tomorrow resets.");
        } else {
            centerAmount = MoneyFormat.whole(snap.leftToday());
            centerSubtitle = "left today";
            setContentDescription(centerAmount + " left today out of " + MoneyFormat.whole(snap.pace())
                + " daily pace. " + MoneyFormat.whole(snap.spentToday()) + " spent so far.");
        }
        applyTokens(tokens);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float fontScale = Math.max(1f, Math.min(1.35f, getResources().getConfiguration().fontScale));
        int desired = ThemeAttrs.dp(getContext(), Math.round(132 * (1f + (fontScale - 1f) * 0.45f)));
        int w = resolveSize(desired, widthMeasureSpec);
        int h = resolveSize(desired, heightMeasureSpec);
        int side = Math.min(w, h);
        setMeasuredDimension(side, side);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float fontScale = Math.min(1.35f, getResources().getConfiguration().fontScale);
        float stroke = Math.max(8f * density, getWidth() * 0.085f);
        trackPaint.setStrokeWidth(stroke);
        arcPaint.setStrokeWidth(stroke);

        float pad = stroke / 2f + 2f * density;
        oval.set(pad, pad, getWidth() - pad, getHeight() - pad);
        canvas.drawArc(oval, 0f, 360f, false, trackPaint);
        if (sweepRatio > 0f) {
            canvas.drawArc(oval, -90f, 360f * sweepRatio, false, arcPaint);
        }

        float maxInnerWidth = Math.max(10f, getWidth() - stroke * 2.5f);
        float amountSize = 22f * density * Math.min(1.25f, fontScale);
        amountPaint.setTextSize(amountSize);
        while (amountPaint.measureText(centerAmount) > maxInnerWidth && amountSize > 11f * density) {
            amountSize -= density;
            amountPaint.setTextSize(amountSize);
        }
        float subSize = Math.min(12f * density * fontScale, 15f * density);
        subPaint.setTextSize(subSize);
        while (subPaint.measureText(centerSubtitle) > maxInnerWidth && subSize > 9f * density) {
            subSize -= 0.5f * density;
            subPaint.setTextSize(subSize);
        }
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        canvas.drawText(centerAmount, cx, cy - 2f * density, amountPaint);
        canvas.drawText(centerSubtitle, cx, cy + 16f * density, subPaint);
    }
}
