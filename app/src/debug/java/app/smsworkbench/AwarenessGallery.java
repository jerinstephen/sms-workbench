package app.smsworkbench;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.*;
import java.math.BigDecimal;

/** Debug fixtures only. This activity never opens the inbox or posts a notification. */
public final class AwarenessGallery extends Activity {
    private String mode = "dark";
    private ThemePalette palette = ThemePalette.ROSE;
    private boolean empty, large;
    @Override public void onCreate(Bundle state) { super.onCreate(state); draw(); }

    private void draw() {
        var config = new Configuration(getResources().getConfiguration());
        config.fontScale = large ? 2f : 1f;
        Context context = createConfigurationContext(config);
        var theme = ThemeTokens.resolve(palette,mode,false,palette.primary,palette.secondary);
        var scroll = new ScrollView(context);
        scroll.setBackgroundColor(theme.background());
        var page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        int padding=(int)(18*getResources().getDisplayMetrics().density);
        page.setPadding(padding,padding*2,padding,padding*2);
        scroll.addView(page); setContentView(scroll);
        AwarenessCards.line(page,"Spending awareness gallery",24,theme.ink(),true);
        for (String value : new String[]{"light","dark","amoled"}) control(page,value,()->{mode=value;draw();});
        for (var p : ThemePalette.values()) {
            control(page, "Palette: " + p.name(), () -> { palette = p; draw(); });
        }
        control(page,empty?"Show sample data":"Show empty states",()->{empty=!empty;draw();});
        control(page,large?"Use standard text":"Use 200% text",()->{large=!large;draw();});
        var hero=card(page,theme.hero(),padding);
        var plan=new PaydayPlan.Today(new BigDecimal("620"),new BigDecimal("180"),new BigDecimal("440"),10,empty?"Add a balance to your payday plan":"");
        AwarenessCards.home(hero,theme,plan);
        var review=card(page,theme.surface(),padding);
        AwarenessCards.review(review,theme,0,empty?0:3,"Beach shack","₹486","Food","The SMS mentions dining.");
        var bill=card(page,theme.surface(),padding);
        AwarenessCards.line(bill,"Bill reminder",20,theme.ink(),true);
        AwarenessCards.line(bill,empty?"Add a bill to set a reminder":"EMI · ₹10,005 due on Monday",16,theme.muted(),false);
        AwarenessCards.timing(context,bill,theme,3);
        var alert=card(page,theme.surface(),padding);
        AwarenessCards.line(alert,"Spending alert",20,theme.ink(),true);
        if (empty) AwarenessCards.line(alert,"Enable transaction alerts to see new spending.",16,theme.muted(),false);
        else {
            AwarenessCards.line(alert,"−₹486 · Swiggy",24,theme.expense(),true);
            AwarenessCards.line(alert,"Food: ₹26,925 of ₹31,000 · based on SMS detected",16,theme.ink(),false);
            AwarenessCards.line(alert,"About 0.8 days of safe-to-spend",15,theme.muted(),false);
        }
        var otp=card(page,theme.surface(),padding);
        AwarenessCards.line(otp,"Verification codes",20,theme.ink(),true);
        for (String value : empty ? new String[]{"Enable OTP alerts to copy a new code."} :
                new String[]{"••• ••• · Unlock to copy","Code ready · Copy code","Code copied","Code expired"})
            AwarenessCards.line(otp,value,16,theme.ink(),false);
        var settings=card(page,theme.surface(),padding);
        AwarenessCards.line(settings,"Mindful spending level",20,theme.ink(),true);
        AwarenessCards.line(settings,"Gentle · Balanced · Strict",16,theme.accent(),true);

        var widgets = card(page, theme.surface(), padding);
        AwarenessCards.line(widgets, "Widget states (" + palette.name() + " · " + mode + ")", 20, theme.ink(), true);
        int track = WidgetTheme.trackColor(theme);
        int amber = WidgetTheme.amberText(theme);
        String[][] states = {
            {"UPI Safe to Spend · On track", "₹120 left today of ₹420 · Payday in 10 days"},
            {"Card Safe to Spend · Due in 8d", "₹200 left today of ₹200 · Cycle spend ₹6,250"},
            {"Combined 4x1 · Split", "₹620 a day · UPI ₹420 · Card ₹200"},
            {"Over today (Amber)", "₹0 of ₹420 · " + WidgetState.statusLabel(WidgetState.Kind.OVER_TODAY, "₹80", "") + " · " + WidgetState.footerLabel(WidgetState.Kind.OVER_TODAY, "₹412", "", "")},
            {"PIN locked", WidgetState.statusLabel(WidgetState.Kind.LOCKED, "", "")},
            {"Not set up", WidgetState.statusLabel(WidgetState.Kind.NOT_SET_UP, "", "") + " · " + WidgetState.footerLabel(WidgetState.Kind.NOT_SET_UP, "", "", "")},
            {"Stale", WidgetState.statusLabel(WidgetState.Kind.STALE, "", "2:05 pm")},
            {"Daily / Credit Cards / Monthly / Outlook", "Synced with " + palette.name() + " theme tokens"}
        };
        for (int i = 0; i < states.length; i++) {
            AwarenessCards.line(widgets, states[i][0], 15, i == 3 ? amber : theme.ink(), true);
            AwarenessCards.line(widgets, states[i][1], 13, theme.muted(), false);
            var bar = new ImageView(context);
            bar.setImageBitmap(PaydayWidgetGraphics.progressBar(context, i == 3 ? 1f : 0.65f, i == 3 ? amber : theme.accent(), track));
            widgets.addView(bar, new LinearLayout.LayoutParams(-1, padding / 2));
        }
    }
    private LinearLayout card(LinearLayout parent,int color,int padding) {
        var child=new LinearLayout(parent.getContext()); child.setOrientation(LinearLayout.VERTICAL);
        var fill=new GradientDrawable(); fill.setColor(color); fill.setCornerRadius(padding);
        child.setBackground(fill); child.setPadding(padding,padding,padding,padding);
        var params=new LinearLayout.LayoutParams(-1,-2); params.topMargin=padding/2; parent.addView(child,params);
        return child;
    }
    private void control(LinearLayout parent,String label,Runnable action) {
        var b=new Button(parent.getContext()); b.setText(label); b.setAllCaps(false);
        b.setOnClickListener(v->action.run()); parent.addView(b);
    }
}
