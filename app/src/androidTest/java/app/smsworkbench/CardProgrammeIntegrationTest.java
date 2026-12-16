package app.smsworkbench;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.math.*;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public final class CardProgrammeIntegrationTest {
    @Test public void cardRoutes() throws Exception {
        assumeTrue("Dedicated synthetic emulator only",Build.MODEL.startsWith("sdk_gphone"));
        var instrument=InstrumentationRegistry.getInstrumentation();var context=instrument.getTargetContext();
        var store=new WorkbenchStore(context);var original=store.read();var prefs=context.getSharedPreferences("card_settings",0);var oldPrefs=new HashMap<>(prefs.getAll());
        boolean hidden=WidgetPrivacy.hideAmountsSetting(context);String theme=new ThemePreferences(context).mode();
        CardProgrammeActivity opened=null;
        try {
            var rows=new ArrayList<Ledger.Message>();
            try(var input=instrument.getContext().getAssets().open("card_programme.tsv")){
                var reader=new java.io.BufferedReader(new java.io.InputStreamReader(input,java.nio.charset.StandardCharsets.UTF_8));String line;
                while((line=reader.readLine())!=null){String[] p=line.split("\t",4);rows.add(new Ledger.Message(p[0],p[3],LocalDateTime.parse(p[2]).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),1,false));}
            }
            store.putInbox(new Archive.State(rows,Set.of()));
            var cards=CardAccounts.index(rows,ZoneId.systemDefault(),FinanceAdjustments.EMPTY,DailyLedger.EMPTY);
            for(var c:cards)prefs.edit().putInt("close:"+c.id(),28).putInt("due:"+c.id(),18).putString("limit:"+c.id(),"150000").putString("budget:"+c.id(),"30000").commit();
            WidgetPrivacy.setHideAmounts(context,false);
            long started=SystemClock.uptimeMillis();
            opened=(CardProgrammeActivity)instrument.startActivitySync(CardProgrammeActivity.intent(context,cards.get(0).id().toString(),"detail").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            var activity=opened;await(instrument,()->texts(activity).contains("Total Due"));
            android.util.Log.i("CardProgrammeTest","Prepared screen ms="+(SystemClock.uptimeMillis()-started));
            assertTrue(texts(activity).contains("Minimum Due"));assertTrue(texts(activity).contains("Total Outstanding"));
            click(instrument,activity,"Plan Payment");await(instrument,()->texts(activity).contains("How Much To Pay"));
            assertTrue(texts(activity).contains("Left After Commitments")||texts(activity).stream().anyMatch(t->t.startsWith("No reliable bank balance")));
            instrument.runOnMainSync(()->activity.findViewById(R.id.card_programme_back).performClick());
            click(instrument,activity,"Check Before You Buy");await(instrument,()->texts(activity).contains("Interest-Free Days If You Buy Today")||texts(activity).contains("Check Impact"));
            instrument.runOnMainSync(()->activity.finish());opened=null;
            var pause=WaitListStore.add(context,"Synthetic Card Purchase",849900,System.currentTimeMillis());
            var backup=store.readForBackup();var decoded=WorkbenchData.decode(backup.encode());assertFalse(decoded.daily().get("aux:pause:"+pause.id()).isEmpty());
            var db=WorkbenchDatabase.open(context);db.getOpenHelper().getWritableDatabase().execSQL("DELETE FROM pause_items WHERE id=?",new Object[]{pause.id()});
            store.restore(decoded);assertTrue(WaitListStore.read(context).stream().anyMatch(p->p.id().equals(pause.id())));
            db.getOpenHelper().getWritableDatabase().execSQL("DELETE FROM pause_items WHERE id=?",new Object[]{pause.id()});WaitListStore.skippedTotalPaiseSync(context);
        } finally {
            if(opened!=null){var closing=opened;instrument.runOnMainSync(closing::finish);}
            store.putInbox(original.inbox());store.putDaily(ignored->original.daily());
            var edit=prefs.edit().clear();for(var e:oldPrefs.entrySet()){if(e.getValue() instanceof Integer n)edit.putInt(e.getKey(),n);else if(e.getValue() instanceof String t)edit.putString(e.getKey(),t);else if(e.getValue() instanceof Boolean b)edit.putBoolean(e.getKey(),b);}edit.commit();
            WidgetPrivacy.setHideAmounts(context,hidden);new ThemePreferences(context).setMode(theme);CardProgrammeRepository.clear();
        }
    }
    private static List<String> texts(CardProgrammeActivity a){var result=new ArrayList<String>();collect(a.getWindow().getDecorView(),result);return result;}
    private static void collect(View v,List<String> out){if(v.getVisibility()!=View.VISIBLE)return;if(v instanceof TextView t)out.add(t.getText().toString());if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)collect(g.getChildAt(i),out);}
    private static void click(android.app.Instrumentation i,CardProgrammeActivity a,String text){i.runOnMainSync(()->{var found=find(a.getWindow().getDecorView(),text);assertNotNull(text,found);found.performClick();});}
    private static View find(View v,String label){if(v instanceof TextView t&&t.getText().toString().equals(label)&&v.isClickable())return v;if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){var r=find(g.getChildAt(i),label);if(r!=null)return r;}return null;}
    private static void await(android.app.Instrumentation i,java.util.function.BooleanSupplier condition)throws Exception {long end=SystemClock.uptimeMillis()+60000;while(SystemClock.uptimeMillis()<end){var ready=new java.util.concurrent.atomic.AtomicBoolean();i.runOnMainSync(()->ready.set(condition.getAsBoolean()));if(ready.get())return;Thread.sleep(50);}fail("Card screen did not become ready");}
}
