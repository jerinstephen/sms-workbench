package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.widget.TextView;
import java.math.BigDecimal;

/** Tabular-numeral TextView formatted through MoneyFormat. */
public class MoneyTextView extends TextView {
    public MoneyTextView(Context context) {
        this(context, null);
    }

    public MoneyTextView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setFontFeatureSettings("tnum");
        setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        setTextColor(ThemeAttrs.color(context, R.attr.wbText, 0xFFF4EFF3));
    }

    void setCompact(BigDecimal amount) {
        setText(MoneyFormat.compact(amount));
    }

    void setWhole(BigDecimal amount) {
        setText(MoneyFormat.whole(amount));
    }

    void setCompactPaise(long paise) {
        setText(MoneyFormat.compactPaise(paise));
    }

    void setSignedCompact(BigDecimal amount) {
        setText(MoneyFormat.signedCompact(amount));
    }
}
