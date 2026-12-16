package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;
import app.smsworkbench.core.logging.SafeLog;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.math.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/** Full-screen card routes. The worker prepares data; UI callbacks bind models and collect choices. */
public final class CardProgrammeActivity extends GateActivity {
    static final String CARD = "card_id", ROUTE = "card_route";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ThemeTokens theme;
    private LinearLayout content;
    private TextView title, subtitle;
    private CardProgrammeRepository.Data data;
    private CardDetailModel.Prepared card;
    private String selected, route;
    private boolean busy;
    static Intent intent(Context context, String card, String route) {
        return new Intent(context, CardProgrammeActivity.class).putExtra(CARD, card).putExtra(ROUTE, route)
            .setData(new android.net.Uri.Builder().scheme("workbench").authority("card").appendPath(route)
                .appendQueryParameter("card", Objects.toString(card, "")).build());
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        selected = getIntent().getStringExtra(CARD);
        route = getIntent().getStringExtra(ROUTE);
        if (route == null) route = "detail";
        theme = themeTokens();
        setContentView(R.layout.screen_card_programme);
        findViewById(R.id.card_programme_root).setBackgroundColor(theme.background());
        content = findViewById(R.id.card_programme_content);
        title = findViewById(R.id.card_programme_title);
        subtitle = findViewById(R.id.card_programme_subtitle);
        title.setTextColor(theme.ink()); subtitle.setTextColor(theme.muted());
        findViewById(R.id.card_programme_back).setOnClickListener(v -> { if (!"detail".equals(route)) { route="detail"; bind(); } else finish(); });
        String[] tabs = {"Today", "Activity", "Insights", "Accounts"};
        int[] ids = {R.id.card_nav_home,R.id.card_nav_activity,R.id.card_nav_insights,R.id.card_nav_accounts};
        for (int i=0;i<ids.length;i++) {
            String tab=tabs[i];
            findViewById(ids[i]).setOnClickListener(v -> {
                startActivity(new Intent(this,MainActivity.class).putExtra(MainActivity.TAB_EXTRA,tab)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)); finish();
            });
        }
        load();
    }
    @Override protected void onPinUnlocked() { if (content != null) load(); }
    @Override protected void onLockCleared() { data=null; card=null; if(content!=null)content.removeAllViews(); }
    private void load() {
        if (busy || !isUiUnlocked()) return;
        busy=true;
        long epoch=PreparedCache.clearEpoch();
        String target=selected;
        if(data==null) { content.removeAllViews(); text(content,"Preparing Your Card",18,true); }
        worker.execute(() -> {
            try {
                var prepared=CardProgrammeRepository.load(this,target);
                runOnUiThread(() -> {
                    busy=false;
                    if(isDestroyed() || !isUiUnlocked() || epoch!=PreparedCache.clearEpoch()) return;
                    if(!Objects.equals(target,selected)){load();return;}
                    data=prepared;
                    card=data.cards().stream().filter(c->c.account().id().toString().equals(selected)).findFirst()
                        .orElse(data.cards().isEmpty()?null:data.cards().get(0));
                    if(card!=null)selected=card.account().id().toString();
                    bind();
                    String action=getIntent().getStringExtra("card_notice_action");
                    String event=getIntent().getStringExtra("card_notice_id");
                    getIntent().removeExtra("card_notice_action");
                    if("paid".equals(action)&&event!=null&&event.startsWith("refundwatch:"))save(d->d.with("paid:"+event,"1"),"Follow-Up Closed");
                    else if("paid".equals(action))alreadyPaid();
                    else if("snooze".equals(action)&&event!=null)save(d->d.with("snooze:"+event,Long.toString(System.currentTimeMillis()+86_400_000L)).with("notified:"+event,""),"Reminder Snoozed");
                });
            } catch(Exception error) {
                SafeLog.failure("card-programme-load",error);
                runOnUiThread(() -> {busy=false;if(!isDestroyed()){content.removeAllViews();note(content,"Your card could not be prepared. Try again.");button(content,"Try Again",this::load);}});
            }
        });
    }
    private boolean hidden() { return !isUiUnlocked() || WidgetPrivacy.hideAmountsSetting(this); }
    private String money(BigDecimal value) { return hidden()?"Amounts Hidden":value==null?"Unavailable":MoneyFormat.whole(value); }
    private void bind() {
        if(!isUiUnlocked() || data==null)return;
        content.removeAllViews();
        title.setText("buy".equals(route)?"Check Before You Buy":"payment".equals(route)?"Plan Payment":"Card Detail");
        subtitle.setText(card==null?"Credit Cards":card.title());
        if(card==null) {note(content,BuildConfig.PHONE_SMS?"No credit card is detected yet. Connect bank SMS or import a statement SMS backup from Settings.":"Import a statement SMS XML backup from Settings to enable card tracking. Card tools stay hidden until card data is available."); return;}
        if(data.cards().size()>1)button(content,"Choose Card",()->PrivacyDialog.builder(this).setTitle("Choose Card")
            .setItems(data.cards().stream().map(CardDetailModel.Prepared::title).toArray(String[]::new),(d,i)->{
                selected=data.cards().get(i).account().id().toString();CardProgrammeRepository.clear();load();}).show());
        if("payment".equals(route)) payment(); else if("buy".equals(route)) buy(); else if("charges".equals(route)) charges(); else detail();
    }
    private void detail() {
        var bill=panel("Total Due");
        text(bill,money(card.statement().total()),32,true);
        note(bill,card.paymentDate()==null?"Set a due date in Card Settings":dueLabel(card.paymentDate()));
        duo(bill,"Minimum Due",money(card.statement().minimum()),"Paid Since Statement",money(card.billing().paid()));
        progress(bill,card.billing().paid(),card.statement().total());
        note(bill,"Estimated from your statement SMS and matched repayments.");
        actions(bill,"Plan Payment",()->move("payment"),"Mark Paid",this::alreadyPaid);
        if(card.billing().quoted())warning(bill,"This amount is quoted in an EMI offer. Check your bank statement before paying.");
        if(card.partPaid()) {
            var part=panel("Still To Pay");text(part,money(card.billing().remaining()),28,true);
            warning(part,"Worth a look. Paying the remaining amount by the due date avoids interest on this statement.");
            row(part,"Estimated Interest Next Month",money(card.estimatedInterest()));
            note(part,"Estimate based on "+card.annualRate().stripTrailingZeros().toPlainString()+"% a year. Your bank statement shows the exact figure.");
            button(part,"Edit Rate",()->rate());
        }
        var limit=panel("Limit Used");text(limit,hidden()?"Hidden":card.used(),28,true);
        row(limit,"Total Outstanding",money(card.liability()==null?null:card.liability().amount()));
        note(limit,card.liability()!=null&&card.liability().estimated()?"Estimated using your existing credit calculation.":"Reported in your card SMS.");
        row(limit,"Credit Limit",money(card.billing().limit()));row(limit,"Available Credit",money(card.liability()==null?null:card.liability().available()));
        if(!hidden() && card.liability()!=null && card.billing().limit()!=null) {
            var bar=new LimitMarkerView(this,theme,card.liability().amount(),card.billing().limit(),card.marker());
            limit.addView(bar,new LinearLayout.LayoutParams(-1,dp(28)));
        }
        if(card.aboveMarker()&&!hidden())warning(limit,"Worth a look. Above your "+card.marker()+"% marker. Paying part of the bill early brings it down.");
        button(limit,"Edit Marker",this::marker);
        var cycle=panel("This Cycle");row(cycle,"Cycle Spend",money(card.billing().spending()));
        row(cycle,"Cycle Plan",money(card.plan()));progress(cycle,card.billing().spending(),card.plan());
        row(cycle,"Left In Cycle",money(card.leftInCycle()));
        if(card.dailyPace()!=null)note(cycle,money(card.dailyPace())+" a day to stay on plan");
        note(cycle,card.billing().cycle()==null?"Set up your billing cycle":card.daysToStatement()+" days to statement");
        button(cycle,"Card Settings",this::settings);button(content,"Check Before You Buy",()->move("buy"));
        button(content,"Fees And EMIs",()->move("charges"));
        button(content,"Refund Follow-Up",this::refundWatch);
    }
    private void payment() {
        if(card.paymentDate()==null){note(content,"Set a payment due date in Card Settings first.");button(content,"Card Settings",this::settings);return;}
        var amountPanel=panel("How Much To Pay");
        var choice=new Spinner(this);choice.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Total Due","Minimum","Other"}));amountPanel.addView(choice);
        var amount=number(amountPanel,"Payment Amount",card.billing().remaining()==null?"":card.billing().remaining().toPlainString());
        var banks=panel("Pay From");var account=new Spinner(this);
        account.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,data.payment().accounts().stream().map(CardPaymentPlan.Account::title).toArray(String[]::new)));banks.addView(account);
        var output=new LinearLayout(this);output.setOrientation(LinearLayout.VERTICAL);banks.addView(output);
        Runnable preview=()->{
            output.removeAllViews();var value=CardDetailModel.positive(amount.getText().toString());int idx=account.getSelectedItemPosition();
            if(value==null){note(output,"Enter a positive payment amount.");return;}
            if(idx<0 || idx>=data.payment().accounts().size()){note(output,"No reliable bank balance is available. Add a bank balance or import a balance SMS in Accounts.");return;}
            var bank=data.payment().accounts().get(idx);var estimate=CardPaymentPlan.project(data.payment(),bank,value);
            row(output,"Estimated Balance",money(bank.balance()));row(output,"After Paying The Card",money(estimate.afterPayment()));
            text(output,"Coming Up Before "+card.paymentDate(),16,true);
            for(var c:bank.commitments())row(output,c.title()+" \u00b7 "+c.dueDate(),money(CategorySplit.rupees(c.remainingUnpaidPaise())));
            row(output,"Left After Commitments",money(estimate.leftAfterCommitments()));
            if(data.payment().hasUnassignedCommitments())note(output,"Includes unassigned commitments conservatively. Known commitments on another account are shown with that account.");
            if(estimate.shortfall())warning(output,"Worth a look. This payment and the upcoming commitments exceed the estimated balance. You can choose another account or amount.");
            note(output,"Estimated from SMS. Check your bank for the live balance. Already posted payments are not deducted again.");
        };
        choice.setOnItemSelectedListener(selected(i->{if(i<2){var n=i==0?card.billing().remaining():card.statement().minimum();amount.setText(n==null?"":n.toPlainString());}preview.run();}));
        account.setOnItemSelectedListener(selected(i->preview.run()));button(banks,"Preview Payment",preview);
        var reminders=panel("Remind Me");var leads=new LinkedHashSet<Integer>(List.of(0,3));
        for(int lead:List.of(0,1,3,7)) {
            var check=new CheckBox(this);check.setText(lead==0?"Due Day":lead+(lead==1?" Day":" Days"));check.setChecked(leads.contains(lead));
            check.setOnCheckedChangeListener((v,on)->{if(on)leads.add(lead);else leads.remove(lead);});reminders.addView(check);
        }
        button(reminders,"Set Reminders",()->{
            var value=CardDetailModel.positive(amount.getText().toString());
            if(value==null||leads.isEmpty()){toast("Enter an amount and choose at least one reminder.");return;}
            new NotificationPreferences(this).featureSet("reminders",true);
            if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},41);
            var chosen=Set.copyOf(leads);save(d->CardJournalData.reminders(d,selected,card.account().id().issuer(),card.paymentDate(),value,chosen),"Reminders Saved");
        });
        button(content,"I Already Paid",this::alreadyPaid);preview.run();
    }
    private void buy() {
        var entry=panel("Amount");var amount=number(entry,"Purchase Price","");var name=new EditText(this);name.setHint("Purchase Name");name.setContentDescription("Purchase Name");entry.addView(name);
        var result=new LinearLayout(this);result.setOrientation(LinearLayout.VERTICAL);content.addView(result);
        Runnable preview=()->{
            result.removeAllViews();var price=CardDetailModel.positive(amount.getText().toString());if(price==null)return;
            var impact=CardPurchaseImpact.from(card,price);
            if(!hidden()){String terms=PriceInTerms.of(price,PriceInTerms.config(data.source().daily(),card.dailyPace())).line();if(!terms.isBlank())note(result,terms);}
            button(result,"Price In Goal Terms Settings",()->startActivity(MindfulProgrammeActivity.intent(this)));
            text(result,"What It Does To This Card",18,true);row(result,"Cycle Spend",money(card.billing().spending())+" \u2192 "+money(impact.cycleAfter()));
            row(result,"Available Credit",money(card.liability()==null?null:card.liability().available())+" \u2192 "+money(impact.creditAfter()));
            row(result,"Limit Used",hidden()?"Hidden":card.used()+" \u2192 "+(impact.usedAfter()==null?"Unavailable":impact.usedAfter()+"%"));
            if(card.plan()!=null&&!hidden())row(result,"Share Of Cycle Plan",price.multiply(new BigDecimal("100")).divide(card.plan(),0,RoundingMode.HALF_UP)+"%");
            text(result,"Interest-Free Days If You Buy Today",18,true);
            for(var window:CardPurchaseImpact.windows(data.cards(),data.day())) {
                row(result,window.title(),window.days()+" days"+(window.longest()?" \u00b7 Longest Window":""));
                note(result,"Statement "+window.statement()+" \u00b7 Due "+window.due());
            }
            note(result,"Estimated from configured card cycles. This is a plan, not a live bank quote.");
        };
        button(entry,"Check Impact",preview);
        button(content,"Wait 24 Hours",()->purchaseAction(amount,name,"wait"));
        button(content,"I Will Buy It",()->purchaseAction(amount,name,"buy"));
        button(content,"Skip It",()->purchaseAction(amount,name,"skip"));
    }
    private void purchaseAction(EditText amount,EditText name,String action) {
        var value=CardDetailModel.positive(amount.getText().toString());if(value==null){toast("Enter a positive purchase price.");return;}
        long paise;try{paise=CategorySplit.paise(value);}catch(ArithmeticException invalid){toast("Enter a smaller amount.");return;}
        String label=name.getText().toString();long epoch=PreparedCache.clearEpoch();
        worker.execute(()->{
            try {
                var item=WaitListStore.add(this,label,paise,System.currentTimeMillis());
                if("buy".equals(action))WaitListStore.markBought(this,item.id());else if("skip".equals(action))WaitListStore.markSkipped(this,item.id());
                runOnUiThread(()->{if(!isDestroyed()&&isUiUnlocked()&&epoch==PreparedCache.clearEpoch()){toast("wait".equals(action)?"Saved For 24 Hours":"skip".equals(action)?"Saved By Skipping":"Choice Saved; No Spend Added");move("detail");}});
            }catch(Exception error){SafeLog.failure("card-purchase-choice",error);runOnUiThread(()->toast("Your choice could not be saved."));}
        });
    }
    private void charges() {
        var prepared=data.charges().get(selected);
        var fees=panel("Fees And Charges");row(fees,"This Year",money(prepared.yearlyFees()));
        for(var fee:prepared.fees())row(fees,fee.kind()+" \u00b7 "+fee.date(),money(fee.amount()));
        if(prepared.fees().isEmpty())note(fees,"No explicit posted fee charges were identified in the saved SMS.");
        var emis=panel("EMI Instalments");
        for(var emi:prepared.emis())row(emis,emi.title()+" \u00b7 "+emi.instalment()+" Of "+emi.total(),money(emi.amount()));
        if(prepared.emis().isEmpty())note(emis,"No reliable instalment counts are available. EMI offers are not treated as new spending.");
        if(prepared.billOffer())warning(emis,"This statement amount was quoted in a bill offer. Check your bank statement before making a payment.");
        note(emis,"Interest components are shown only when a posted charge explicitly identifies them; offers are not repayment schedules.");
    }
    private void refundWatch() {
        var purchases=card.account().recent();
        if(purchases.isEmpty()){toast("No saved card purchase is available to follow up.");return;}
        PrivacyDialog.builder(this).setTitle("Choose Purchase For Refund Follow-Up")
            .setItems(purchases.stream().map(p->DailyLedger.vendor(p.message())+" \u00b7 "+money(p.amount())).toArray(String[]::new),(dialog,index)->{
                var purchase=purchases.get(index).message();
                PrivacyDialog.builder(this).setTitle("Refund Follow-Up").setMessage("Remind you in 7 days if no fully linked refund is recorded? You can close or snooze the reminder. Saved SMS may be incomplete.")
                    .setPositiveButton("Watch For 7 Days",(d,w)->{new NotificationPreferences(this).featureSet("reminders",true);save(j->CardChargeInsights.watchRefund(j,selected,purchase,data.day(),7),"Refund Follow-Up Saved");})
                    .setNegativeButton("Cancel",null).show();
            }).show();
    }

    private void alreadyPaid() {
        var payments=card.account().payments();
        String message=payments.isEmpty()?"No matching card payment is available yet. Import a bank debit or wait for your bank SMS. Closing reminders does not invent a payment or change your balances."
            :"Matched payments are already included in Paid Since Statement. Closing reminders does not deduct them again.";
        PrivacyDialog.builder(this).setTitle("I Already Paid").setMessage(message)
            .setPositiveButton("Close Reminders",(d,w)->save(j->CardJournalData.closeCardReminders(j,selected),"Reminders Closed"))
            .setNegativeButton("Keep Reminders",null).show();
    }
    private void marker(){editNumber("Limit Marker (%)",Integer.toString(card.marker()),1,100,value->save(d->d.with("card-marker:"+selected,value.toPlainString()),"Marker Saved"));}
    private void rate(){editNumber("Annual Interest Rate (%)",card.annualRate().toPlainString(),0,1000,value->save(d->d.with("card-rate:"+selected,value.toPlainString()),"Rate Saved"));}
    private void editNumber(String heading,String value,int min,int max,java.util.function.Consumer<BigDecimal> done) {
        var box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);var field=number(box,heading,value);
        var dialog=PrivacyDialog.builder(this).setTitle(heading).setView(box).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{try{var n=new BigDecimal(field.getText().toString());if(n.compareTo(BigDecimal.valueOf(min))<0||n.compareTo(BigDecimal.valueOf(max))>0||(heading.startsWith("Limit Marker")&&n.stripTrailingZeros().scale()>0))throw new NumberFormatException();done.accept(n);dialog.dismiss();}catch(NumberFormatException e){toast("Enter a value from "+min+" to "+max+".");}});
    }
    private void settings() {
        var prefs=getSharedPreferences("card_settings",MODE_PRIVATE);var box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        var close=number(box,"Statement Day (1-31)",Integer.toString(prefs.getInt("close:"+selected,19)));
        var due=number(box,"Due Day (1-31)",Integer.toString(prefs.getInt("due:"+selected,8)));
        var limit=number(box,"Credit Limit",prefs.getString("limit:"+selected,""));var budget=number(box,"Cycle Plan",prefs.getString("budget:"+selected,""));
        var dialog=PrivacyDialog.builder(this).setTitle("Card Settings").setView(box).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{try{
            int a=Integer.parseInt(close.getText().toString()),b=Integer.parseInt(due.getText().toString());var cap=CardDetailModel.positive(limit.getText().toString());var plan=CardDetailModel.positive(budget.getText().toString());
            if(a<1||a>31||b<1||b>31||cap==null)throw new NumberFormatException();
            save(d->CardJournalData.settings(d,selected,a,b,cap.toPlainString(),plan==null?"":plan.toPlainString(),card.marker(),card.annualRate()),"Card Settings Saved");dialog.dismiss();
        }catch(NumberFormatException invalid){toast("Enter days from 1 to 31 and a positive credit limit.");}});
    }
    private void save(java.util.function.UnaryOperator<DailyLedger> update,String message) {
        long epoch=PreparedCache.clearEpoch();worker.execute(()->{try{
            var store=new WorkbenchStore(this);var saved=store.putDaily(update);CardJournal.syncPreferences(this,saved.daily());
            BillNotifier.schedule(this,saved);CardProgrammeRepository.clear();WidgetUpdater.updateAll(this);
            runOnUiThread(()->{if(!isDestroyed()&&isUiUnlocked()&&epoch==PreparedCache.clearEpoch()){toast(message);load();}});
        }catch(Exception error){SafeLog.failure("card-programme-save",error);runOnUiThread(()->toast("Your change could not be saved."));}});
    }
    private void move(String next){route=next;bind();}
    private LinearLayout panel(String heading){var p=new WorkbenchCardView(this);p.setVariant(WorkbenchCardView.VARIANT_SURFACE,theme);var lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=getResources().getDimensionPixelSize(R.dimen.card_gap);content.addView(p,lp);text(p,heading,16,true);return p;}
    private TextView text(LinearLayout parent,String value,int size,boolean bold){var t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(theme.ink());if(bold)t.setTypeface(null,android.graphics.Typeface.BOLD);t.setPadding(0,dp(6),0,dp(6));parent.addView(t);if(bold&&android.os.Build.VERSION.SDK_INT>=28)t.setAccessibilityHeading(true);return t;}
    private void note(LinearLayout p,String value){text(p,value,13,false).setTextColor(theme.muted());}
    private void warning(LinearLayout p,String value){var t=text(p,value,14,false);t.setTextColor(theme.attention());t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);}
    private void row(LinearLayout p,String label,String value){text(p,label,13,false).setTextColor(theme.muted());text(p,value,18,true);}
    private void duo(LinearLayout p,String label1,String value1,String label2,String value2) {
        var group=new LinearLayout(this);group.setOrientation(LinearLayout.HORIZONTAL);p.addView(group);
        String[] labels={label1,label2},values={value1,value2};
        for(int i=0;i<2;i++){var cell=new LinearLayout(this);cell.setOrientation(LinearLayout.VERTICAL);cell.setPadding(dp(10),dp(8),dp(10),dp(8));cell.setBackground(ThemeAttrs.rounded(this,theme.surfaceRaised(),12,0));var lp=new LinearLayout.LayoutParams(0,-2,1);if(i>0)lp.setMarginStart(dp(8));group.addView(cell,lp);text(cell,labels[i],12,false).setTextColor(theme.muted());text(cell,values[i],17,true);}
    }
    private void actions(LinearLayout p,String primary,Runnable first,String secondary,Runnable second){
        var row=new LinearLayout(this);p.addView(row);String[] labels={primary,secondary};Runnable[] tasks={first,second};
        for(int i=0;i<2;i++){var b=new Button(this);b.setAllCaps(false);b.setText(labels[i]);b.setMinHeight(dp(48));b.setTextColor(i==0?theme.onHero():theme.accent());b.setBackground(ThemeAttrs.rounded(this,i==0?theme.hero():theme.tint(),14,0));int n=i;b.setOnClickListener(v->tasks[n].run());var lp=new LinearLayout.LayoutParams(0,-2,1);if(i>0)lp.setMarginStart(dp(8));row.addView(b,lp);}
    }
    private void button(LinearLayout p,String label,Runnable action){var b=new Button(this);b.setText(label);b.setAllCaps(false);b.setMinHeight(dp(48));b.setTextColor(theme.accent());b.setOnClickListener(v->action.run());p.addView(b,new LinearLayout.LayoutParams(-1,-2));}
    private EditText number(LinearLayout p,String label,String initial){text(p,label,14,false);var f=new EditText(this);f.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);f.setSingleLine(true);f.setText(initial);f.setContentDescription(label);if(hidden()&&Set.of("Payment Amount","Purchase Price","Credit Limit","Cycle Plan").contains(label))f.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());f.setMinimumHeight(dp(48));p.addView(f);return f;}
    private void progress(LinearLayout p,BigDecimal value,BigDecimal total){if(hidden()||value==null||total==null||total.signum()<=0)return;var bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);bar.setMax(1000);bar.setProgress(value.multiply(BigDecimal.valueOf(1000)).divide(total,0,RoundingMode.DOWN).max(BigDecimal.ZERO).min(BigDecimal.valueOf(1000)).intValue());bar.setProgressTintList(android.content.res.ColorStateList.valueOf(theme.accent()));p.addView(bar,new LinearLayout.LayoutParams(-1,dp(10)));}
    private AdapterView.OnItemSelectedListener selected(java.util.function.IntConsumer action){return new AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> a,View v,int i,long id){action.accept(i);}public void onNothingSelected(AdapterView<?> a){}};}
    private String dueLabel(LocalDate due){long days=due.toEpochDay()-data.day().toEpochDay();return days<0?"Worth a look. Due "+due:days==0?"Due Today":"Due In "+days+" Days \u00b7 "+due.format(DateTimeFormatter.ofPattern("d MMM"));}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);if(request==41){if(grants.length>0&&grants[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)worker.execute(()->{try{BillNotifier.schedule(this,new WorkbenchStore(this).readFinanceState().data());}catch(Exception e){SafeLog.failure("card-reminder-permission",e);}});else toast("Reminders are saved. Enable notifications in Android Settings to receive them.");}}
    @Override protected void onDestroy(){worker.shutdown();super.onDestroy();}
    private static final class LimitMarkerView extends View {
        final android.graphics.Paint paint=new android.graphics.Paint(3);final ThemeTokens theme;final float fraction,marker;
        LimitMarkerView(Context c,ThemeTokens t,BigDecimal used,BigDecimal total,int pct){super(c);theme=t;fraction=Math.min(1,Math.max(0,used.divide(total,4,RoundingMode.HALF_UP).floatValue()));marker=pct/100f;setContentDescription("Limit used "+used.multiply(BigDecimal.valueOf(100)).divide(total,0,RoundingMode.HALF_UP)+" percent. Marker "+pct+" percent.");}
        @Override protected void onDraw(android.graphics.Canvas c){float y=getHeight()/2f,h=8*getResources().getDisplayMetrics().density;paint.setColor(theme.border());c.drawRoundRect(0,y-h/2,getWidth(),y+h/2,h,h,paint);paint.setColor(fraction>marker?theme.attention():theme.accent());c.drawRoundRect(0,y-h/2,getWidth()*fraction,y+h/2,h,h,paint);paint.setColor(theme.ink());paint.setStrokeWidth(2*getResources().getDisplayMetrics().density);c.drawLine(getWidth()*marker,y-h,getWidth()*marker,y+h,paint);}
    }
}
