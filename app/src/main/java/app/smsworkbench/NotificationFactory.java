package app.smsworkbench;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.regex.Pattern;

final class NotificationFactory {
    record UpiDebit(String header,String payee,BigDecimal amount,String balance,String reference) {}
    record CardSpend(String header,String merchant,BigDecimal amount,String outstanding,String reference,String category) {}
    record Otp(String header,String code,String context,long expiry) {}
    static final String GROUP="money";
    private static String match(String regex,String body) {
        var m=Pattern.compile(regex,Pattern.CASE_INSENSITIVE).matcher(body);
        return m.find()?m.group(1).trim():"";
    }
    static String money(BigDecimal n) {
        var f=NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
        f.setMinimumFractionDigits(2); f.setMaximumFractionDigits(2);
        return "₹"+f.format(n);
    }
    static String currency(String raw){return raw.isEmpty()?"":money(new BigDecimal(raw.replace(",","")));}
    private static final String AMOUNT="(?:INR|Rs\\.?|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)";
    static Notification transaction(Context c,Ledger.Message sms,boolean card) {
        var tx=sms.transaction();
        String bank=BankBalances.bankFor(sms); if(bank==null || bank.isEmpty()) bank=sms.sender;
        String merchant=CategoryReview.merchant(sms.body);
        String ref=match("\\b(?:ref(?:erence)?(?:\\s*(?:no|id))?|utr|rrn)[. :#-]*([a-z0-9-]{6,32})\\b",sms.body);
        String suffix=TransactionParties.cardSuffix(sms.body);
        String header,party,metric,category="";
        if(card) {
            var d=new CardSpend(bank+" Card"+(suffix.isEmpty()?"":" ••"+suffix),merchant,tx.amount,currency(match("outstanding(?: balance| amount)?[. :]*"+AMOUNT,sms.body)),ref,Ledger.category(sms));
            header=d.header();party=d.merchant();metric=d.outstanding();category=d.category().equals("Food")?"Food and dining":d.category();
        } else {
            var d=new UpiDebit(bank+" · UPI",merchant,tx.amount,currency(match("(?:avail(?:able)?|avl|closing)\\.?\\s*(?:a/c\\s*)?bal(?:ance)?[. :]*"+AMOUNT,sms.body)),ref);
            header=d.header();party=d.payee().isEmpty()?"": "Sent to "+d.payee();metric=d.balance();
        }
        var open=activity(c,sms,"details");
        var b=base(c,false,header,"−"+money(tx.amount)).setContentIntent(open).setWhen(sms.date).setShowWhen(true);
        for(boolean big:new boolean[]{false,true}) {
            var v=new RemoteViews(c.getPackageName(), card?(big?R.layout.notif_card_expanded:R.layout.notif_card):(big?R.layout.notif_upi_expanded:R.layout.notif_upi));
            v.setTextViewText(R.id.notif_header,header);
            v.setTextViewText(R.id.notif_amount,"−"+money(tx.amount));
            v.setTextViewText(R.id.notif_metric,metric);v.setViewVisibility(R.id.notif_side,metric.isEmpty()?View.GONE:View.VISIBLE);
            if(big){
                v.setTextViewText(R.id.notif_party,party);
                if(card)v.setTextViewText(R.id.notif_category,category);
                v.setOnClickPendingIntent(R.id.notif_edit,activity(c,sms,"category"));
                v.setOnClickPendingIntent(R.id.notif_open,open);
                v.setViewVisibility(R.id.notif_copy,ref.isEmpty()?View.GONE:View.VISIBLE);
                if(!ref.isEmpty())v.setOnClickPendingIntent(R.id.notif_copy,copy(c,"reference",ref,sms.fingerprint()));
                b.setCustomBigContentView(v);
            }else b.setCustomContentView(v);
        }
        return b.build();
    }
    static Notification otp(Context c,Otp d,PendingIntent copy) {
        long left=Math.max(1,d.expiry()-System.currentTimeMillis());
        var b=base(c,true,d.header(),"OTP received").setContentIntent(copy).setWhen(d.expiry()).setShowWhen(true)
            .setUsesChronometer(true).setChronometerCountDown(true).setTimeoutAfter(Math.min(60_000,left))
            .setPublicVersion(new Notification.Builder(c,FinanceAlerts.OTP_CHANNEL).setSmallIcon(R.drawable.notif_shield).setContentTitle("OTP received").build());
        for(boolean big:new boolean[]{false,true}){
            var v=new RemoteViews(c.getPackageName(),big?R.layout.notif_otp_expanded:R.layout.notif_otp);
            v.setTextViewText(R.id.notif_header,d.header());
            String code=d.code();
            v.setTextViewText(R.id.notif_amount,code.length()==6?code.substring(0,3)+" "+code.substring(3):code);
            v.setTextViewText(R.id.notif_metric,String.format(Locale.ROOT,"%d:%02d",(left+999)/60000,((left+999)/1000)%60));
            if(big){v.setProgressBar(R.id.notif_progress,60000,(int)Math.min(60000,left),false);v.setTextViewText(R.id.notif_party,d.context());v.setOnClickPendingIntent(R.id.notif_copy,copy);b.setCustomBigContentView(v);}
            else b.setCustomContentView(v);
        }
        return b.build();
    }
    static void tick(Context c,String tag,int id,Otp otp,PendingIntent copy) {
        var handler=new android.os.Handler(android.os.Looper.getMainLooper());
        var manager=c.getSystemService(NotificationManager.class);
        handler.postDelayed(new Runnable(){
            public void run(){
                if(System.currentTimeMillis()>=otp.expiry() || !FinanceAlerts.canNotify(c,true) || !FinanceAlerts.optedIn(c,true)) return;
                for(var active:manager.getActiveNotifications()){
                    if(id==active.getId() && tag.equals(active.getTag()) && active.getNotification().when==otp.expiry()){
                        try { manager.notify(tag,id,otp(c,otp,copy)); } catch(SecurityException revoked){return;}
                        handler.postDelayed(this,1000);
                        return;
                    }
                }
            }
        },1000);
    }
    static String otpContext(String body){
        String merchant=match("\\b(?:at|for)\\s+([A-Za-z][A-Za-z &.-]{1,35}?)(?=\\s+(?:for|of|on|INR|Rs)|[.,;]|$)",body);
        String amount=currency(match(AMOUNT,body));
        return merchant+(merchant.isEmpty()||amount.isEmpty()?"":" · ")+amount;
    }
    private static Notification.Builder base(Context c,boolean otp,String header,String text){
        return new Notification.Builder(c,FinanceAlerts.channel(otp)).setSmallIcon(otp?R.drawable.notif_shield:R.drawable.nav_spending)
            .setStyle(new Notification.DecoratedCustomViewStyle()).setContentTitle(header).setContentText(text).setVisibility(otp?Notification.VISIBILITY_PRIVATE:Notification.VISIBILITY_SECRET)
            .setGroup(GROUP).setOnlyAlertOnce(true).setAutoCancel(true).setLocalOnly(true);
    }
    static PendingIntent copy(Context c,String action,String value,String key){
        var i=new Intent(c,MoneyCopyReceiver.class).setAction(action).setData(Uri.parse("workbench://copy/"+key)).putExtra("value",value)
            .putExtra("until",SystemClock.elapsedRealtime()+60000);
        return PendingIntent.getBroadcast(c,0,i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private static PendingIntent activity(Context c,Ledger.Message sms,String action){
        var i=new Intent(c,MainActivity.class).setAction(FinanceAlerts.OPEN_SPENDING).setData(Uri.parse("workbench://notice/"+action+"/"+sms.fingerprint()))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c,0,i,PendingIntent.FLAG_IMMUTABLE);
    }
}
