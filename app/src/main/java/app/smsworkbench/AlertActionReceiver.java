package app.smsworkbench;

import android.app.*;
import android.content.*;

public final class AlertActionReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context,Intent intent) {
        String id=intent.getStringExtra("id");
        if(id==null) return;
        for(var entry:AlertHistory.read(context)) {
            if(!id.equals(entry.id())) continue;
            if("read".equals(intent.getAction())) {
                AlertHistory.mark(context,id);
                context.getSystemService(NotificationManager.class).cancel("smart:"+entry.type(),id.hashCode());
            } else if("snooze".equals(intent.getAction())) {
                context.getSystemService(NotificationManager.class).cancel("smart:"+entry.type(),id.hashCode());
                var retry=new Intent(context,AlertActionReceiver.class).setAction("remind").setData(intent.getData()).putExtra("id",id).putExtra("merchant_key",intent.getStringExtra("merchant_key"));
                var pending=PendingIntent.getBroadcast(context,id.hashCode(),retry,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
                context.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,System.currentTimeMillis()+3_600_000,pending);
            } else if("remind".equals(intent.getAction())) {
                var prefs=new NotificationPreferences(context);
                String preference=id.startsWith("weekly:")?"Weekly":entry.type();
                if(prefs.enabled(preference) && !prefs.quiet() && !entry.read()) SmartAlerts.deliver(context,entry,java.util.Objects.toString(intent.getStringExtra("merchant_key"),""));
            }
            return;
        }
    }
}
