package app.smsworkbench;
import android.content.*;import android.content.pm.PackageManager;import android.net.Uri;import java.time.*;import java.util.*;
final class CoverageRepository {
 record Data(ParsingCoverage.Prepared coverage,List<TeachingRules.Rule> rules,long activateAfter,LocalDate day,boolean phoneRead){}
 private static final PreparedCache<PreparedCache.Key,Data> CACHE=new PreparedCache<>(2);
 static Data load(Context c)throws Exception{
  if(!BuildConfig.PHONE_SMS)throw new IllegalStateException("SMS coverage unavailable in manual mode");var store=new WorkbenchStore(c);long epoch=PreparedCache.clearEpoch();var saved=store.read();long revision=WorkbenchStore.revision();var rows=new LinkedHashMap<String,Ledger.Message>();long latest=System.currentTimeMillis(),highestId=0;for(var m:saved.inbox().messages()){rows.put(m.fingerprint(),m);latest=Math.max(latest,m.date);}
  boolean canRead=c.checkSelfPermission(android.Manifest.permission.READ_SMS)==PackageManager.PERMISSION_GRANTED;
  if(canRead)try(var cursor=c.getContentResolver().query(Uri.parse("content://sms/inbox"),new String[]{"_id","address","body","date","type"},null,null,"_id DESC")){if(cursor!=null)while(cursor.moveToNext()){long id=cursor.getLong(0);highestId=Math.max(highestId,id);String sender=cursor.getString(1),body=cursor.getString(2);if(sender==null||body==null||!BankSmsScope.mightInclude(cursor.getInt(4),sender,body))continue;var m=new Ledger.Message(sender,body,cursor.getLong(3),cursor.getInt(4),false);if(!ParsingCoverage.financialLooking(m))continue;rows.putIfAbsent(m.fingerprint(),m);latest=Math.max(latest,m.date);}}
  var zone=ZoneId.systemDefault();var day=LocalDate.now(zone);var key=new PreparedCache.Key("Coverage:"+highestId+":"+canRead,YearMonth.from(day),false,revision,zone);var hit=CACHE.get(key);if(hit!=null&&hit.day().equals(day))return hit;var result=new Data(ParsingCoverage.prepare(List.copyOf(rows.values())),TeachingRules.from(saved.daily()),latest,day,canRead);if(WorkbenchStore.revision()==revision)CACHE.putIfCurrentEpoch(key,result,epoch);return result;
 }
}
