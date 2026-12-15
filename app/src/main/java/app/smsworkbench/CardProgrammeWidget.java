package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.*;
import android.os.Build;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;
import java.math.*;
import java.util.*;

/** Responsive card states share the legacy input values, theme and privacy classifier. */
final class CardProgrammeWidget {
    static void publish(Context c,AppWidgetManager manager,int[] ids,CardWidgetPresentation data,int privacy) {
        if(ids.length==0)return;
        var compact=render(c,data,privacy,"compact");
        var ring=render(c,data,privacy,"ring");
        var wide=render(c,data,privacy,"wide");
        if(Build.VERSION.SDK_INT>=31){
            var sizes=new LinkedHashMap<SizeF,RemoteViews>();sizes.put(new SizeF(130,130),ring);sizes.put(new SizeF(240,60),compact);sizes.put(new SizeF(240,155),wide);
            manager.updateAppWidget(ids,new RemoteViews(sizes));
        }else for(int id:ids){var opts=manager.getAppWidgetOptions(id);int h=opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,160),w=opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,250);manager.updateAppWidget(id,h<100?compact:w<220?ring:wide);}
    }
    static RemoteViews render(Context c,CardWidgetPresentation data,int privacy,String size) {
        var theme=WidgetTheme.tokens(c);boolean locked=privacy==R.string.widget_pin_hidden,hidden=privacy==R.string.widget_card_hidden || privacy==R.string.widget_amounts_hidden;
        boolean setup=data==null||!data.configured();
        boolean over=data!=null&&data.leftToday()!=null&&data.dayBudget()!=null&&data.spentToday().compareTo(data.dayBudget())>0;
        var state=WidgetState.classify(locked,hidden,setup,false,over,false);
        var v=new RemoteViews(c.getPackageName(),"ring".equals(size)?R.layout.card_programme_widget_ring:"compact".equals(size)?R.layout.card_programme_widget_compact:R.layout.card_programme_widget);
        WidgetTheme.applySurface(c,v,theme);
        int amber=WidgetTheme.amberText(theme);
        for(int id:new int[]{R.id.card_widget_title,R.id.card_widget_subtitle,R.id.card_widget_bill,R.id.card_widget_left})v.setTextColor(id,theme.muted());
        for(int id:new int[]{R.id.card_widget_value,R.id.card_widget_outstanding})v.setTextColor(id,theme.ink());
        v.setTextColor(R.id.card_widget_status,theme.income());
        v.setTextColor(R.id.card_widget_plan,ThemeTokens.accessible(theme.ink(),0xFF262B35,4.5));
        v.setInt(R.id.card_widget_check,"setColorFilter",theme.accent());
        String card=data==null?"":data.id();
        int reqBase=(card.hashCode()&0x0FFF)*4;
        v.setOnClickPendingIntent(R.id.widget_root,tap(c,card,"detail",880+reqBase));
        v.setOnClickPendingIntent(R.id.card_widget_check,tap(c,card,"buy",881+reqBase));
        v.setOnClickPendingIntent(R.id.card_widget_plan,tap(c,card,"payment",882+reqBase));
        v.setViewVisibility(R.id.card_widget_plan,View.GONE);
        if(state==WidgetState.Kind.LOCKED||state==WidgetState.Kind.HIDDEN){
            v.setTextViewText(R.id.card_widget_title,"Credit Card");v.setTextViewText(R.id.card_widget_value,"\u20b9 \u2022\u2022\u2022\u2022");
            v.setTextViewText(R.id.card_widget_status,locked?"Locked":"Hidden");v.setTextViewText(R.id.card_widget_subtitle,locked?"Tap To Unlock":"Open Workbench To Review");
            v.setTextViewText(R.id.card_widget_outstanding,"");v.setTextViewText(R.id.card_widget_bill,"");v.setTextViewText(R.id.card_widget_left,"");
            v.setViewVisibility(R.id.card_widget_check,View.GONE);
            v.setViewVisibility(R.id.card_widget_bar,"compact".equals(size)?View.GONE:View.VISIBLE);
            v.setImageViewBitmap(R.id.card_widget_bar,"ring".equals(size)?PaydayWidgetGraphics.lockedRing(c,theme.muted())
                :PaydayWidgetGraphics.progressBar(c,0f,theme.muted(),WidgetTheme.trackColor(theme)));
            return v;
        }
        if(state==WidgetState.Kind.NOT_SET_UP){
            boolean unavailable=privacy==R.string.widget_unavailable;
            v.setTextViewText(R.id.card_widget_title,"Credit Card");
            v.setTextViewText(R.id.card_widget_status,unavailable?"Refreshing":"Set Up");
            v.setTextViewText(R.id.card_widget_value,unavailable?"\u2014":"Set Up");
            v.setTextViewText(R.id.card_widget_subtitle,unavailable?"Open App To Refresh":"Tap To Set Up");
            v.setTextViewText(R.id.card_widget_outstanding,"");v.setTextViewText(R.id.card_widget_bill,"");v.setTextViewText(R.id.card_widget_left,"");
            v.setViewVisibility(R.id.card_widget_check,View.GONE);
            v.setViewVisibility(R.id.card_widget_bar,"compact".equals(size)?View.GONE:View.VISIBLE);
            v.setImageViewBitmap(R.id.card_widget_bar,"ring".equals(size)?PaydayWidgetGraphics.setupRing(c,theme.muted())
                :PaydayWidgetGraphics.progressBar(c,0f,theme.muted(),WidgetTheme.trackColor(theme)));
            return v;
        }
        boolean due=data.dueSoon();v.setTextViewText(R.id.card_widget_title,data.title());
        v.setTextViewText(R.id.card_widget_status,due?"Due In "+data.dueDays()+" Days":over?"Over Today":"On Track");
        v.setTextColor(R.id.card_widget_status,due||over?amber:theme.income());
        v.setViewVisibility(R.id.card_widget_bar,"compact".equals(size)?View.GONE:View.VISIBLE);
        if(due){
            v.setTextViewText(R.id.card_widget_value,"ring".equals(size)?Long.toString(data.dueDays()):money(data.bill()));
            v.setTextViewText(R.id.card_widget_subtitle,"ring".equals(size)?"Days Until Due":data.aggregate()?"Estimated Bills Remaining":"Still To Pay");
            v.setTextViewText(R.id.card_widget_left,data.paid()!=null&&data.statement()!=null?money(data.paid())+" Of "+money(data.statement())+" Paid":"Cycle Spend "+money(data.cycleSpend()));
            v.setViewVisibility(R.id.card_widget_plan,"wide".equals(size)?View.VISIBLE:View.GONE);
            v.setViewVisibility(R.id.card_widget_check,View.GONE);
        }else{
            v.setViewVisibility(R.id.card_widget_check,"ring".equals(size)?View.GONE:View.VISIBLE);
            BigDecimal hero=data.leftToday()!=null?data.leftToday():data.bill()!=null?data.bill():data.cycleSpend();
            String heroLabel=data.leftToday()!=null?"Left Today Of "+money(data.dayBudget()):data.bill()!=null?"Estimated Bills Remaining":"Cycle Spend";
            v.setTextViewText(R.id.card_widget_value,money(hero));
            v.setTextViewText(R.id.card_widget_subtitle,heroLabel);
            v.setTextViewText(R.id.card_widget_left,data.leftCycle()!=null?"Left In Cycle "+money(data.leftCycle()):"Cycle Spend "+money(data.cycleSpend()));
        }
        v.setTextViewText(R.id.card_widget_outstanding,("ring".equals(size)?"Outstanding ":"Total Outstanding ")+money(data.outstanding()));
        v.setTextViewText(R.id.card_widget_bill,"ring".equals(size)?(due?money(data.bill())+" To Pay":data.dueDays()==null?"Bill "+money(data.bill()):"Bill Due In "+data.dueDays()+" Days"):
            "Bill "+money(data.bill())+(data.due()==null?"":" Due "+data.due()));
        float fraction="ring".equals(size) ? (due ? Math.min(1,data.dueDays()/31f) : ratio(data.leftToday(),data.dayBudget()))
            : data.statement()!=null&&data.statement().signum()>0&&due?ratio(data.paid(),data.statement()):ratio(data.spentToday(),data.dayBudget());
        v.setImageViewBitmap(R.id.card_widget_bar,"ring".equals(size)?PaydayWidgetGraphics.ring(c,fraction,due||over?amber:theme.accent(),WidgetTheme.trackColor(theme)):
            PaydayWidgetGraphics.progressBar(c,fraction,due||over?amber:theme.accent(),WidgetTheme.trackColor(theme)));
        return v;
    }
    private static String money(BigDecimal n){return n==null?"Unavailable":MoneyFormat.whole(n);}
    private static float ratio(BigDecimal n,BigDecimal d){return n==null||d==null||d.signum()<=0?0:Math.max(0,Math.min(1,n.divide(d,4,RoundingMode.HALF_UP).floatValue()));}
    private static PendingIntent tap(Context c,String card,String route,int code){return PendingIntent.getActivity(c,code,CardProgrammeActivity.intent(c,card,route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
}
