package app.smsworkbench;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Small trip overview chart; full values are exposed to accessibility services. */
final class TripSpendChart extends View {
    private final List<Map.Entry<LocalDate,BigInteger>> days;
    private final ThemeTokens theme;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    TripSpendChart(Context context,Map<LocalDate,BigInteger> source,ThemeTokens theme) {
        super(context); this.theme=theme;
        var entries=new ArrayList<>(source.entrySet());
        days=entries.subList(Math.max(0,entries.size()-7),entries.size());
        setMinimumHeight(Math.round(dp(135)));
        setContentDescription("Spend by day. "+days.stream().map(e -> e.getKey()+": "+Trip.money(e.getValue()))
            .collect(java.util.stream.Collectors.joining(". ")));
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    }
    private float dp(float value) { return value*getResources().getDisplayMetrics().density; }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if(days.isEmpty()) return;
        double maximum=days.stream().map(Map.Entry::getValue).max(BigInteger::compareTo).orElse(BigInteger.ONE).max(BigInteger.ONE).doubleValue();
        float slot=getWidth()/(float)days.size(), floor=getHeight()-dp(30), height=floor-dp(12);
        paint.setTextAlign(Paint.Align.CENTER); paint.setTextSize(dp(11));
        var format=DateTimeFormatter.ofPattern("EEE",Locale.ENGLISH);
        for(int i=0;i<days.size();i++) {
            var entry=days.get(i); float center=slot*(i+.5f), width=Math.min(dp(48),slot*.7f);
            float bar=Math.max(dp(5),(float)(entry.getValue().doubleValue()/maximum)*height);
            paint.setColor(entry.getValue().doubleValue()==maximum?theme.accent():ThemeTokens.blend(theme.surface(),theme.ink(),.18));
            canvas.drawRoundRect(center-width/2,floor-bar,center+width/2,floor,dp(6),dp(6),paint);
            paint.setColor(theme.muted()); canvas.drawText(entry.getKey().format(format),center,getHeight()-dp(9),paint);
        }
    }
}
