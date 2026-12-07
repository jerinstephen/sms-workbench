package app.smsworkbench;
import android.os.Bundle;
import android.content.*;
import android.widget.*;
import android.text.InputType;
import java.math.*;
import java.util.*;
import java.util.concurrent.*;
/** Worker-loaded perspectives, settings and waiting choices. No financial ledger writes. */
public final class MindfulProgrammeActivity extends GateActivity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    protected LinearLayout content;protected ThemeTokens theme;protected WorkbenchData data;
    private PriceInTerms.Config terms;private java.util.List<WaitListStore.Item> items;
    static Intent intent(Context c){return new Intent(c,MindfulProgrammeActivity.class);}
    @Override public void onCreate(Bundle b){super.onCreate(b);theme=themeTokens();var scroll=new ScrollView(this);content=new LinearLayout(this);content.setOrientation(1);int pad=ThemeAttrs.dp(this,20);content.setPadding(pad,pad,pad,pad);content.setBackgroundColor(theme.background());scroll.addView(content);setContentView(scroll);load();}
    @Override protected void onPinUnlocked(){if(content!=null)load();}
    @Override protected void onLockCleared(){data=null;items=null;terms=null;if(content!=null)content.removeAllViews();}
    protected void load(){if(!isUiUnlocked())return;long epoch=PreparedCache.clearEpoch();worker.execute(()->{try{var store=new WorkbenchStore(this);var saved=store.readFinanceState().data();var home=store.readHomeSummary();var prepared=PriceInTerms.config(saved.daily(),home==null?null:home.plan().dayBudget());var waiting=WaitListStore.read(this);runOnUiThread(()->{if(isDestroyed()||!isUiUnlocked()||epoch!=PreparedCache.clearEpoch())return;data=saved;terms=prepared;items=waiting;bind();});}catch(Exception e){SafeLog.failure("mindful-load",e);runOnUiThread(()->toast("Could not prepare your spending tools."));}});}
    protected void bind(){content.removeAllViews();label("Mindful Spending",24);button("Back",this::finish);button("Price In Goal Terms Settings",this::settings);label("Check Before You Buy",20);var price=field("Purchase Price",true,"");var result=label("Enter a price to see the perspective supported by your settings.",14);button("Check Price",()->{var n=PriceInTerms.positive(price.getText().toString());if(n==null){toast("Enter a positive price.");return;}String line=PriceInTerms.of(n,terms).line();result.setText(hidden()?"Amounts Hidden":line.isBlank()?"Confirm income or set an allowance or goal to see terms.":line);});label("Saved For Later",20);for(var item:items){if(!"WAITING".equals(item.status()))continue;label(item.name()+" \u00b7 "+money(BigDecimal.valueOf(item.amountPaise(),2)),17);String line=PriceInTerms.of(BigDecimal.valueOf(item.amountPaise(),2),terms).line();if(!hidden()&&!line.isBlank())label(line,14);button("Skipped",()->task(()->WaitListStore.markSkipped(this,item.id())));button("Bought",()->task(()->WaitListStore.markBought(this,item.id())));}extra();}
    protected void extra(){}
    protected boolean hidden(){return !isUiUnlocked()||WidgetPrivacy.hideAmountsSetting(this);}
    protected String money(BigDecimal n){return hidden()?"Amounts Hidden":MoneyFormat.whole(n);}
    protected void settings(){var box=new LinearLayout(this);box.setOrientation(1);var enabled=new CheckBox(this);enabled.setText("Show Price In Goal Terms");enabled.setChecked(terms.enabled());box.addView(enabled);var income=input(box,"Confirmed Monthly Take-Home",data.daily().get("terms:income").isEmpty()?data.daily().get("payday:income"):data.daily().get("terms:income"));var hours=input(box,"Hours Per Month (Default 160)",Integer.toString(terms.hours()));var notify=new CheckBox(this);notify.setText("Include Terms On Debit Notifications");notify.setChecked("yes".equals(data.daily().get("terms:notification")));box.addView(notify);var dialog=PrivacyDialog.builder(this).setTitle("Price In Goal Terms").setMessage("Confirm your take-home and work hours once. Leave income empty to hide work hours. These perspectives do not change your spending plan.").setView(box).setPositiveButton("Confirm",null).setNegativeButton("Cancel",null).create();dialog.show();dialog.getButton(-1).setOnClickListener(v->{try{int h=Integer.parseInt(hours.getText().toString());if(h<1||h>744)throw new NumberFormatException();String raw=income.getText().toString();if(!raw.isBlank()&&PriceInTerms.positive(raw)==null)throw new NumberFormatException();save(d->d.with("terms:enabled",enabled.isChecked()?"on":"off").with("terms:income",raw).with("terms:hours",Integer.toString(h)).with("terms:confirmed","yes").with("terms:notification",notify.isChecked()?"yes":"no"));dialog.dismiss();}catch(Exception e){toast("Enter valid income and hours from 1 to 744.");}});}
    protected void save(java.util.function.UnaryOperator<DailyLedger> change){task(()->{new WorkbenchStore(this).putDaily(change);CardProgrammeRepository.clear();});}
    @FunctionalInterface protected interface Work {void run() throws Exception;}
    protected void task(Work action){long epoch=PreparedCache.clearEpoch();worker.execute(()->{try{action.run();runOnUiThread(()->{if(!isDestroyed()&&isUiUnlocked()&&epoch==PreparedCache.clearEpoch())load();});}catch(Exception e){SafeLog.failure("mindful-save",e);runOnUiThread(()->toast("Could not save your choice."));}});}
    protected TextView label(String s,int size){var t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(theme.ink());t.setPadding(0,12,0,12);content.addView(t);if(size>=20)t.setAccessibilityHeading(true);return t;}
    protected void button(String s,Runnable action){var b=new Button(this);b.setAllCaps(false);b.setText(s);b.setMinHeight(ThemeAttrs.dp(this,48));b.setTextColor(theme.accent());b.setOnClickListener(v->action.run());content.addView(b);}
    protected EditText field(String s,boolean numeric,String initial){return input(content,s,initial,numeric);}
    protected EditText input(LinearLayout box,String s,String initial){return input(box,s,initial,true);}
    protected EditText input(LinearLayout box,String s,String initial,boolean numeric){var f=new EditText(this);f.setHint(s);f.setContentDescription(s);f.setText(initial);f.setMinHeight(ThemeAttrs.dp(this,48));if(numeric){f.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);if(hidden()&&!s.startsWith("Hours"))f.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());}box.addView(f);return f;}
    protected void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    @Override protected void onDestroy(){worker.shutdown();super.onDestroy();}
}
