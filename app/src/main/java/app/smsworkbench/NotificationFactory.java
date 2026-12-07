package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Pattern;

final class NotificationFactory {
    record UpiDebit(String header,String payee,BigDecimal amount,String balance,String reference) {}
    record CardSpend(String header,String merchant,BigDecimal amount,String outstanding,String reference,String category) {}
    record Otp(String header,String context,String code,long expiry) {}
    static final String GROUP="money";
    private static String match(String regex,String body) {
        var m=Pattern.compile(regex,Pattern.CASE_INSENSITIVE).matcher(body);
        return m.find()?m.group(1).trim():"";
    }
    static String money(BigDecimal n) {
        return MoneyFormat.longForm(n);
    }
    static String currency(String raw){return raw.isEmpty()?"":money(new BigDecimal(raw.replace(",","")));}
    private static final String AMOUNT="(?:INR|Rs\\.?|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)";
    static Awareness.Summary summary(Context c, Ledger.Message sms) {
        var prefs = new NotificationPreferences(c);
        boolean compare = prefs.level() > 0 && prefs.feature("comparison",true);
        String weekly = prefs.feature("weekly_allowance", true) ? WeeklyAllowanceNotifications.line(c, sms) : "";
        if (!prefs.feature("totals",true) && !compare && (WorkbenchStore.peekCached()==null || !"yes".equals(WorkbenchStore.peekCached().daily().get("terms:notification")))) return new Awareness.Summary(weekly, "");
        try {
            var saved = new WorkbenchStore(c).readHomeSummary();
            String comparison = "";
            var zone = java.time.ZoneId.systemDefault();
            if (compare && saved != null && saved.planDate().equals(java.time.LocalDate.now(zone))) {
                var plan = saved.plan();
                comparison = Awareness.comparison(sms.transaction().amount, plan.invitation().isEmpty() ? plan.dayBudget() : BigDecimal.ZERO,
                    PaydayPlan.amount(saved.daily().get("payday:income")));
            }
            var data = WorkbenchStore.peekCached();
            if(data!=null&&sms.transaction()!=null&&sms.transaction().kind==FinanceSms.Kind.EXPENSE&&"yes".equals(data.daily().get("terms:notification"))&&!WidgetPrivacy.hideAmounts(c)){
                String terms=PriceInTerms.of(sms.transaction().amount,PriceInTerms.config(data.daily(),saved==null?null:saved.plan().dayBudget())).line();if(!terms.isBlank())weekly=weekly.isBlank()?terms:weekly+"\n"+terms;
            }
            String monthly = prefs.feature("totals", true) && data != null ? LiveDebitTotals.line(c, data, sms, zone) : "";
            return new Awareness.Summary(weekly.isEmpty() ? monthly : weekly + (monthly.isEmpty() ? "" : "\n" + monthly), comparison);
        } catch (Exception unavailable) {
            return new Awareness.Summary(weekly, "");
        }
    }
    static Notification transaction(Context c,Ledger.Message sms,boolean card, Awareness.Summary summary) {
        var tx=sms.transaction();
        String bank=BankBalances.bankFor(sms); if(bank==null || bank.isEmpty()) bank="Bank";
        String merchant=CategoryReview.merchant(sms);
        String ref=match("\\b(?:ref(?:erence)?(?:\\s*(?:no|id))?|utr|rrn)[. :#-]*([a-z0-9-]{6,32})\\b",sms.body);
        String suffix=TransactionParties.cardSuffix(sms.body);
        boolean expense = tx.kind == FinanceSms.Kind.EXPENSE;
        boolean repayment = FinanceSms.cardPayment(sms.body);
        boolean incoming = tx.kind == FinanceSms.Kind.CREDIT || tx.kind == FinanceSms.Kind.REFUND;
        String amountText = (expense ? "−" : incoming ? "+" : "") + money(tx.amount);
        String header,party,metric,category=Ledger.category(sms);
        if(card) {
            var d=new CardSpend(bank+" Card"+(suffix.isEmpty()?"":" ••"+suffix),merchant,tx.amount,currency(match("outstanding(?: balance| amount)?[. :]*"+AMOUNT,sms.body)),ref,Ledger.category(sms));
            header=d.header();party=d.merchant();metric=d.outstanding();category=d.category().equals("Food")?"Food and dining":d.category();
        } else {
            var d=new UpiDebit(bank+(FinanceSms.isUpi(sms.body)?" · UPI":" · Debit"),merchant,tx.amount,currency(match("(?:avail(?:able)?|avl|closing)\\.?\\s*(?:a/c\\s*)?bal(?:ance)?[. :]*"+AMOUNT,sms.body)),ref);
            header=d.header();party=d.payee().isEmpty()?"": "Sent to "+d.payee();metric=d.balance();
        }
        if (!expense) {
            var details = new AlertDetails(tx, sms.body, sms.sender);
            header = details.heading;
            party = repayment ? "Credit card payment received" : tx.kind.label
                + (details.compact.equals(tx.kind.label) ? "" : " · " + details.compact);
            category = repayment ? "Payment recorded · Excluded from purchase spending" : tx.kind.label;
            var available = card ? CardAccounts.availableLimit(sms.body) : null;
            if (card) metric = available == null ? "" : money(available);
        }
        boolean salary = tx.kind == FinanceSms.Kind.CREDIT && "Salary".equals(MonthAnalytics.source(sms.body));
        boolean commitment = tx.kind == FinanceSms.Kind.BILL || "Loans & EMIs".equals(category);
        String quickLabel = salary ? "Update payday plan" : repayment ? "Review card balance"
            : tx.kind == FinanceSms.Kind.REFUND ? "Match refund" : commitment ? "Review commitment" : "Details";
        String quickAction = salary ? "payday" : repayment ? "accounts" : tx.kind == FinanceSms.Kind.REFUND ? "refund" : commitment ? "commitments" : "details";
        var open=activity(c,sms,quickAction);
        var b=base(c,false,header,amountText).setContentIntent(open).setWhen(sms.date).setShowWhen(true);
        var extras=new android.os.Bundle(); extras.putString("workbench_fingerprint",sms.fingerprint()); b.addExtras(extras);
        var theme=new ThemePreferences(c).resolve(c);
        b.setColor(theme.accent());
        if (!customCards(c)) {
            String detail = String.join("\n",java.util.Arrays.asList(party,category,metric,summary.total(),summary.comparison())).trim();
            b.setContentTitle(amountText+" · "+header).setContentText(summary.total().isEmpty()?party:summary.total())
                .setStyle(new Notification.BigTextStyle().bigText(detail));
            if (expense) b.addAction(new Notification.Action.Builder(null,"Change category",activity(c,sms,"category")).build());
            if (!ref.isEmpty()) b.addAction(new Notification.Action.Builder(null,"Copy ref",copy(c,"reference",ref,sms.fingerprint())).build());
            b.addAction(new Notification.Action.Builder(null,quickLabel,open).build());privacy(c,b,"Transaction alert",false);return b.build();
        }
        for(boolean big:new boolean[]{false,true}) {
            var v=new RemoteViews(c.getPackageName(), card?(big?R.layout.notif_card_expanded:R.layout.notif_card):(big?R.layout.notif_upi_expanded:R.layout.notif_upi));
            style(v,theme,false,big);
            String totals = big ? summary.total() : summary.total().split("\n", 2)[0];
            String contextLine = big && !summary.comparison().isEmpty()
                ? (totals.isEmpty() ? "" : totals+"\n") + summary.comparison() : totals;
            v.setTextViewText(R.id.notif_total,contextLine);
            v.setViewVisibility(R.id.notif_total,contextLine.isEmpty()?View.GONE:View.VISIBLE);
            v.setTextViewText(R.id.notif_header,header);
            v.setTextViewText(R.id.notif_amount,amountText);
            v.setTextViewText(R.id.notif_metric_label, !expense && card ? "Available credit" : card ? "Outstanding" : "Available balance");
            v.setTextViewText(R.id.notif_metric,metric);v.setViewVisibility(R.id.notif_side,metric.isEmpty()?View.GONE:View.VISIBLE);
            if(big){
                v.setTextViewText(R.id.notif_party,party);
                v.setTextViewText(R.id.notif_category,category.isEmpty() || "Other".equals(category) ? "Uncategorized" : category);
                v.setTextViewText(R.id.notif_details,"From  " + header + "\nTime  " + java.time.format.DateTimeFormatter.ofPattern("h:mm a",Locale.ENGLISH)
                    .format(java.time.Instant.ofEpochMilli(sms.date).atZone(java.time.ZoneId.systemDefault()))
                    + (ref.isEmpty()?"":"   ·   Ref ends " + ref.substring(Math.max(0,ref.length()-4)))
                    + (metric.isEmpty()?"":"\n" + (card ? (expense ? "Outstanding  " : "Available credit  ") : "Balance  ") + metric + " · bank reported"));
                String[] suggestions = {"Payments", "Household", "Other"};
                int[] suggestionIds = {R.id.notif_suggest_one, R.id.notif_suggest_two, R.id.notif_suggest_three};
                for(int i=0;i<suggestionIds.length;i++) {
                    v.setViewVisibility(suggestionIds[i], expense ? View.VISIBLE : View.GONE);
                    v.setTextViewText(suggestionIds[i],suggestions[i]);
                    var intent = new Intent(c,MainActivity.class).setAction(FinanceAlerts.OPEN_SPENDING)
                        .setData(Uri.parse("workbench://notice/category/" + sms.fingerprint()).buildUpon().appendQueryParameter("category",suggestions[i]).build())
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    v.setOnClickPendingIntent(suggestionIds[i],PendingIntent.getActivity(c,0,intent,PendingIntent.FLAG_IMMUTABLE));
                }
                v.setViewVisibility(R.id.notif_edit, expense ? View.VISIBLE : View.GONE);
                v.setOnClickPendingIntent(R.id.notif_edit,activity(c,sms,"category"));
                v.setTextViewText(R.id.notif_open,quickLabel);
                v.setOnClickPendingIntent(R.id.notif_open,open);
                v.setViewVisibility(R.id.notif_copy,ref.isEmpty()?View.GONE:View.VISIBLE);
                if(!ref.isEmpty())v.setOnClickPendingIntent(R.id.notif_copy,copy(c,"reference",ref,sms.fingerprint()));
                b.setCustomBigContentView(v);
            }else { b.setCustomContentView(v); b.setCustomHeadsUpContentView(v); }
        }
        privacy(c,b,"Transaction alert",false);
        return b.build();
    }
    static void updateCategory(Context c,Ledger.Message message,String category) {
        var manager=c.getSystemService(NotificationManager.class);
        for(var notice:manager.getActiveNotifications()) {
            if(!message.fingerprint().equals(notice.getNotification().extras.getString("workbench_fingerprint"))) continue;
            boolean card=CardAccounts.isCreditCard(message.body) || Trip.classify(message.body)==Trip.Method.CARD;
            try { FinanceAlerts.postTransaction(c,message.withCategory(category),card,summary(c,message)); }
            catch(SecurityException revoked) { /* Permission or component access may be revoked; preserve the existing fallback. */ }
        }
    }
    static Notification otp(Context c,Otp d,PendingIntent copy) {
        long left=Math.max(1,d.expiry()-System.currentTimeMillis());
        boolean locked=GateActivity.pinEnabled(c) || !new NotificationPreferences(c).feature("otp_visible", true);
        var b=base(c,true,d.header(),"OTP received").setContentIntent(copy).setWhen(d.expiry()).setShowWhen(true)
            .setUsesChronometer(true).setChronometerCountDown(true).setTimeoutAfter(left + 2000);
        if (!customCards(c)) return b.setStyle(null).setContentTitle(d.header()).setContentText(locked?"Unlock to copy":d.code())
            .addAction(new Notification.Action.Builder(null,locked?"Unlock to copy":"Copy code",copy).build()).build();
        for(boolean big:new boolean[]{false,true}){
            var v=new RemoteViews(c.getPackageName(),big?R.layout.notif_otp_expanded:R.layout.notif_otp);
            v.setTextViewText(R.id.notif_header,d.header());
            style(v,new ThemePreferences(c).resolve(c),true,big);
            v.setTextViewText(R.id.notif_amount,locked?"••• •••":d.code());
            v.setTextViewText(R.id.notif_copy,locked?"Unlock to copy":"Copy code");
            v.setOnClickPendingIntent(R.id.notif_copy,copy);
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
                if(!FinanceAlerts.canNotify(c,true) || !FinanceAlerts.optedIn(c,true)) return;
                for(var active:manager.getActiveNotifications()){
                    if(id==active.getId() && tag.equals(active.getTag()) && active.getNotification().when==otp.expiry()){
                        if (System.currentTimeMillis() >= otp.expiry()) {
                            var expired=new Notification.Builder(c,active.getNotification().getChannelId()).setSmallIcon(R.drawable.notif_shield)
                                .setContentTitle("Code expired").setContentText("Request a new code from the sender.")
                                .setOnlyAlertOnce(true).setLocalOnly(true).setTimeoutAfter(30000);
                            privacy(c,expired,"Code expired",true);
                            FinanceAlerts.post(c,tag,id,expired.build());
                            return;
                        }
                        try { manager.notify(tag,id,otp(c,otp,copy)); } catch(SecurityException revoked){return;}
                        handler.postDelayed(this,1000);
                        return;
                    }
                }
            }
        },1000);
    }
    private static boolean customCards(Context c) {
        return new NotificationPreferences(c).feature("cards",false) && c.getResources().getConfiguration().fontScale <= 1.35f;
    }

    private static void style(RemoteViews v,ThemeTokens t,boolean otp,boolean big) {
        v.setInt(R.id.notif_root,"setBackgroundColor",t.surface());
        v.setInt(R.id.notif_icon,"setColorFilter",otp?t.income():t.accent());
        v.setTextColor(R.id.notif_header,t.muted());
        v.setTextColor(R.id.notif_amount,otp?t.ink():t.expense());
        v.setTextColor(R.id.notif_metric,t.ink());
        if (!otp || big) v.setTextColor(R.id.notif_metric_label,t.muted());
        if (!otp) v.setTextColor(R.id.notif_total,t.ink());
        if (big) v.setTextColor(R.id.notif_party,t.ink());
        if (!otp && big) {
            v.setTextColor(R.id.notif_category,t.accent());
            v.setTextColor(R.id.notif_details,t.muted());
            for (int id:new int[]{R.id.notif_suggest_one,R.id.notif_suggest_two,R.id.notif_suggest_three,R.id.notif_open,R.id.notif_copy})
                pill(v,id,t.tint(),t.ink());
            pill(v,R.id.notif_edit,t.accent(),ThemeTokens.accessible(t.surface(),t.accent(),4.5));
        } else if (otp) {
            pill(v,R.id.notif_copy,t.accent(),ThemeTokens.accessible(t.surface(),t.accent(),4.5));
            if (big) v.setTextColor(R.id.notif_footer,t.muted());
        }
    }

    private static void pill(RemoteViews v,int id,int fill,int text) {
        v.setTextColor(id,text);
        if (android.os.Build.VERSION.SDK_INT >= 31)
            v.setColorStateList(id,"setBackgroundTintList",android.content.res.ColorStateList.valueOf(fill));
        else v.setInt(id,"setBackgroundColor",fill);
    }
    private static Notification.Builder base(Context c,boolean otp,String header,String text){
        var builder = new Notification.Builder(c,FinanceAlerts.deliveryChannel(c,otp)).setSmallIcon(otp?R.drawable.notif_shield:R.drawable.nav_spending)
            .setStyle(new Notification.DecoratedCustomViewStyle()).setContentTitle(header).setContentText(text).setVisibility(otp?Notification.VISIBILITY_PRIVATE:Notification.VISIBILITY_SECRET)
            .setGroup(GROUP).setOnlyAlertOnce(true).setAutoCancel(true).setLocalOnly(true);
        privacy(c,builder,otp?"OTP received":"Transaction alert",otp);
        return builder;
    }
    static void privacy(Context c,Notification.Builder builder,String label,boolean otp) {
        if (!otp && WidgetPrivacy.hideAmounts(c)) builder.setContentTitle(label).setContentText("Amounts are hidden")
            .setSubText(null).setTicker(null).setStyle(null).setCustomContentView(null).setCustomBigContentView(null).setCustomHeadsUpContentView(null);
        if(!otp&&WidgetPrivacy.hideAmounts(c)){for(String key:new String[]{Notification.EXTRA_BIG_TEXT,Notification.EXTRA_TEXT_LINES,Notification.EXTRA_SUMMARY_TEXT,Notification.EXTRA_SUB_TEXT})builder.getExtras().remove(key);}
        String mode=new NotificationPreferences(c).privacy();
        if (otp) mode="all";
        if (GateActivity.pinEnabled(c) && "show".equals(mode)) mode="amounts";
        builder.setPublicVersion(null);
        builder.setVisibility("all".equals(mode)?Notification.VISIBILITY_SECRET:otp || !"show".equals(mode)?Notification.VISIBILITY_PRIVATE:Notification.VISIBILITY_PUBLIC);
        if(otp || !"show".equals(mode)) builder.setPublicVersion(new Notification.Builder(c,FinanceAlerts.channel(otp))
            .setSmallIcon(otp?R.drawable.notif_shield:R.drawable.nav_spending).setContentTitle(label)
            .setContentText(otp?"Unlock to copy":"Contents hidden").setVisibility(Notification.VISIBILITY_PUBLIC).build());
    }
    static void otpCopied(Context c,String tag,int id) {
        var notice=new Notification.Builder(c,FinanceAlerts.OTP_CHANNEL).setSmallIcon(R.drawable.notif_shield)
            .setContentTitle("✓ Code copied").setContentText("Never share verification codes.")
            .setTimeoutAfter(30_000).setOnlyAlertOnce(true).setLocalOnly(true).setGroup(GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);
        privacy(c,notice,"OTP copied",true);
        try { c.getSystemService(NotificationManager.class).notify(tag,id,notice.build()); } catch(SecurityException revoked) { /* Permission or component access may be revoked; preserve the existing fallback. */ }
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
