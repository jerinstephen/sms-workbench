package app.smsworkbench;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.*;

final class AwarenessCards {
    static TextView line(LinearLayout parent,String value,int size,int color,boolean bold) {
        var text = new TextView(parent.getContext());
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(size);
        if (bold) text.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        parent.addView(text);
        return text;
    }

    static void home(LinearLayout card,ThemeTokens theme,PaydayPlan.Today plan) {
        line(card,"Safe to spend",16,theme.onHero(),true);
        if (!plan.invitation().isEmpty()) { line(card,plan.invitation(),18,theme.onHero(),true); return; }
        line(card,Trip.money(CategorySplit.paise(plan.left()))+" left today",32,theme.onHero(),true);
        line(card,plan.caption(),15,theme.onHero(),false);
        line(card,"Spent today "+Trip.money(CategorySplit.paise(plan.spent()))+" · based on SMS detected",13,theme.onHero(),false);
    }

    static void review(LinearLayout card,ThemeTokens theme,int index,int count,String merchant,String amount,String category,String reason) {
        if (count==0) {
            line(card,"Review complete",22,theme.ink(),true);
            line(card,"Come back when another expense needs a category.",16,theme.muted(),false);
            return;
        }
        line(card,(index+1)+" of "+count,14,theme.muted(),false);
        line(card,merchant,22,theme.ink(),true);
        line(card,amount,30,theme.ink(),true);
        line(card,"Suggested · "+category,18,theme.accent(),true);
        line(card,reason,15,theme.muted(),false);
    }

    static RadioGroup timing(Context context,LinearLayout parent,ThemeTokens theme,long selected) {
        var timing = new RadioGroup(context);
        var scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(timing);
        parent.addView(scroll);
        timing.setOrientation(LinearLayout.HORIZONTAL);
        float density=context.getResources().getDisplayMetrics().density;
        for (int days : new int[]{7,3,1,0}) {
            var chip=new RadioButton(context);
            chip.setId(android.view.View.generateViewId());
            chip.setTag(days);
            chip.setText(days == 0 ? "Due day" : days == 1 ? "1 day" : days+" days");
            chip.setContentDescription(days == 0 ? "On the due day" : days+" days before the due date");
            chip.setButtonDrawable(null);
            chip.setGravity(android.view.Gravity.CENTER);
            chip.setTextColor(theme.ink());
            chip.setMinHeight((int)(48*density));
            chip.setMinWidth((int)(66*density));
            chip.setOnCheckedChangeListener((button,checked)->{
                var fill=new GradientDrawable();
                fill.setColor(checked?theme.accent():theme.tint());
                fill.setCornerRadius(24*density);
                chip.setBackground(fill);
                chip.setTextColor(checked?ThemeTokens.accessible(theme.surface(),theme.accent(),4.5):theme.ink());
            });
            timing.addView(chip);
            if (days==selected) timing.check(chip.getId());
        }
        if (timing.getCheckedRadioButtonId()==-1) timing.check(timing.getChildAt(3).getId());
        return timing;
    }
}
