package app.smsworkbench;

import android.app.AlertDialog;
import android.view.MotionEvent;
import android.widget.LinearLayout;

final class BulkReview {
    private final FinancePanel screen;
    private final LinearLayout body;
    private final ReviewBatch batch;
    private final DailyLedger data;
    private int index;
    private boolean saving;

    BulkReview(MainActivity host, ReviewBatch batch, DailyLedger data) {
        this.batch=batch;
        this.data=data;
        screen=new FinancePanel(host,"Review spending");
        body=screen.body();
        screen.scroll().addView(body);
    }

    void open() { draw(); screen.show(); }

    private void draw() {
        body.removeAllViews();
        var card=screen.card(body,screen.theme.surface());
        if (index >= batch.pending.size()) {
            screen.text(card,"Review complete",22,screen.theme.ink(),true);
            screen.text(card,"Come back when another expense needs a category.",16,screen.theme.muted(),false);
            screen.action(body,"Done",screen::dismiss);
            return;
        }
        var row=batch.pending.get(index);
        var suggestion=batch.suggest(row);
        screen.text(card,(index+1)+" of "+batch.pending.size(),14,screen.theme.muted(),false);
        screen.text(card,DailyLedger.vendor(row),22,screen.theme.ink(),true);
        screen.text(card,Trip.money(CategorySplit.paise(row.transaction().amount)),30,screen.theme.ink(),true);
        screen.text(card,"Suggested · "+data.displayName(suggestion.category()),18,screen.theme.accent(),true);
        screen.text(card,suggestion.reason(),15,screen.theme.muted(),false);
        screen.text(body,"Swipe right to accept or left to skip.",14,screen.theme.muted(),false);
        float[] start={0};
        card.setOnTouchListener((v,event) -> {
            if (event.getAction()==MotionEvent.ACTION_DOWN) { start[0]=event.getX(); return true; }
            if (event.getAction()==MotionEvent.ACTION_UP && !saving) {
                float dx=event.getX()-start[0];
                if (dx > screen.dp(64)) save(row,suggestion.category());
                else if (dx < -screen.dp(64)) next();
                else v.performClick();
            }
            return true;
        });
        screen.action(body,"Use "+data.displayName(suggestion.category()),()->save(row,suggestion.category()));
        screen.action(body,"Choose category",()->{
            var choices=data.categories();
            new AlertDialog.Builder(screen.host.dialogContext()).setTitle("Choose category")
                .setItems(choices.stream().map(data::displayName).toArray(String[]::new),(dialog,i)->save(row,choices.get(i))).show();
        });
        screen.action(body,"Skip",()->{if (!saving) next();});
    }

    private void next() { index++; draw(); }
    private void save(Ledger.Message row,String category) {
        if (saving) return;
        String merchant=ReviewBatch.merchant(row);
        saving=true;
        screen.host.saveDaily(d->d.with("category:"+row.fingerprint(),category),()->{
            saving=false;
            boolean offer=batch.record(merchant,category);
            next();
            if (!offer || !new NotificationPreferences(screen.host).feature("learn",true)) return;
            new AlertDialog.Builder(screen.host.dialogContext()).setTitle("Make this automatic?")
                .setMessage("Use "+data.displayName(category)+" for future expenses at "+merchant+"?")
                .setNegativeButton("Keep reviewing",null).setPositiveButton("Use for future expenses",(dialog,which)->
                    screen.host.saveDaily(d->d.with("merchant:"+merchant,category)
                        .with("merchantdate:"+merchant,Long.toString(System.currentTimeMillis())),()->{})).show();
        });
    }
}
