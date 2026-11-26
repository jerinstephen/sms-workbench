package app.smsworkbench;

import android.content.Context;
import android.content.res.Configuration;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

final class AmountStyle {
    static CharSequence amount(Context context, FinanceSms.Kind kind, String amount) {
        boolean incoming = kind == FinanceSms.Kind.CREDIT || kind == FinanceSms.Kind.REFUND;
        if (!incoming && kind != FinanceSms.Kind.EXPENSE) return amount;
        boolean dark = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        int color = incoming ? (dark ? 0xff83dfa2 : 0xff126132) : (dark ? 0xffffa6a6 : 0xffa5222b);
        var styled = new SpannableString((incoming ? "+" : "−") + amount);
        styled.setSpan(new ForegroundColorSpan(color), 0, styled.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return styled;
    }
}
