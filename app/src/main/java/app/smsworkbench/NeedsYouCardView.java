package app.smsworkbench;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** Amber "Needs You" prompt card with up to 3 one-tap action chips. */
public class NeedsYouCardView extends WorkbenchCardView {
    record Action(String label, boolean primary, Runnable click) {}

    public NeedsYouCardView(Context context) {
        this(context, null);
    }

    public NeedsYouCardView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void bind(String headerLabel, String title, String subtitle, String footer, List<Action> actions, ThemeTokens tokens) {
        removeAllViews();
        setVariant(VARIANT_ATTENTION, tokens);
        var ctx = getContext();
        int ink = tokens != null ? tokens.ink() : ThemeAttrs.color(ctx, R.attr.wbText, 0xFFF4EFF3);
        int muted = tokens != null ? tokens.muted() : ThemeAttrs.color(ctx, R.attr.wbTextMuted, 0xFFA9A2AF);
        int amber = tokens != null ? tokens.attention() : ThemeAttrs.color(ctx, R.attr.wbAttention, 0xFFF2C26B);

        var topRow = new LinearLayout(ctx);
        topRow.setOrientation(HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        var dot = new View(ctx);
        dot.setBackground(ThemeAttrs.rounded(ctx, amber, 99, 0));
        int dotSize = ThemeAttrs.dp(ctx, 8);
        var dotLp = new LayoutParams(dotSize, dotSize);
        dotLp.setMarginEnd(ThemeAttrs.dp(ctx, 8));
        topRow.addView(dot, dotLp);

        var label = new SectionLabelView(ctx);
        label.setText(headerLabel);
        label.setTextColor(amber);
        topRow.addView(label);
        addView(topRow);

        var titleView = new TextView(ctx);
        titleView.setText(title);
        titleView.setTextSize(17);
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleView.setTextColor(ink);
        titleView.setPadding(0, ThemeAttrs.dp(ctx, 8), 0, ThemeAttrs.dp(ctx, 4));
        addView(titleView);

        if (subtitle != null && !subtitle.isEmpty()) {
            var bodyView = new TextView(ctx);
            bodyView.setText(subtitle);
            bodyView.setTextSize(14);
            bodyView.setTextColor(muted);
            bodyView.setPadding(0, 0, 0, ThemeAttrs.dp(ctx, 12));
            addView(bodyView);
        }

        if (actions != null && !actions.isEmpty()) {
            var chipRow = new LinearLayout(ctx);
            chipRow.setOrientation(HORIZONTAL);
            for (int i = 0; i < actions.size(); i++) {
                var a = actions.get(i);
                var chip = new WorkbenchChipView(ctx);
                chip.setText(a.label());
                chip.setChipState(a.primary() ? WorkbenchChipView.State.ACTIVE : WorkbenchChipView.State.NORMAL, tokens);
                chip.setOnClickListener(v -> a.click().run());
                var lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                if (i < actions.size() - 1) lp.setMarginEnd(ThemeAttrs.dp(ctx, 8));
                chipRow.addView(chip, lp);
            }
            addView(chipRow);
        }

        if (footer != null && !footer.isEmpty()) {
            var footView = new TextView(ctx);
            footView.setText(footer);
            footView.setTextSize(12);
            footView.setTextColor(muted);
            footView.setPadding(0, ThemeAttrs.dp(ctx, 10), 0, 0);
            addView(footView);
        }
    }
}
