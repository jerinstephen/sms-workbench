package app.smsworkbench;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.widget.TextView;

/** 12sp semibold tracked section label styled via design tokens. */
public class SectionLabelView extends TextView {
    public SectionLabelView(Context context) {
        this(context, null);
    }

    public SectionLabelView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setTextSize(12);
        setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        setAllCaps(true);
        setLetterSpacing(0.06f);
        setTextColor(ThemeAttrs.color(context, R.attr.wbTextMuted, 0xFFA9A2AF));
    }
}
