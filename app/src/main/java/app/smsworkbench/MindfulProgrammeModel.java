package app.smsworkbench;
import java.math.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
/** Perspectives over already-resolved SPEND rows. No alternative spending classifier. */
final class MindfulProgrammeModel {
    record Leak(String merchant,int count,long paise,long previousPaise,int previousCount) {}
    record Autopay(String key,String merchant,String cadence,LocalDate next,long paise,long annualPaise,long changePaise,String status) {}
    record Prepared(List<Leak> leaks,List<Autopay> autopays,YearMonth month,long threshold) {}
    static String normalize(String merchant){return merchant==null?"":merchant.toUpperCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+"," ").trim().replaceAll("\\s+"," ");}
    static String id(String raw){return UUID.nameUUIDFromBytes(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();}
    static Prepared prepare(List<ParsedSmsIndex.Row> rows,DailyLedger d,LocalDate today,ZoneId zone,long now){
        var month=YearMonth.from(today);long threshold=15000;try{long configured=Long.parseLong(d.get("leaks:threshold"));if(configured>0&&configured<=10000000)threshold=configured;}catch(Exception ignored){}
        var small=new TreeMap<String,long[]>();var recurring=new TreeMap<String,List<ParsedSmsIndex.Row>>();
        for(var r:rows){if(!r.countsAsSpend(now)||r.date()>now)continue;String merchant=normalize(r.merchantDisplay()==null||r.merchantDisplay().isBlank()?r.merchant():r.merchantDisplay());if(merchant.isBlank()||merchant.equals("UNKNOWN")||merchant.equals("OTHER"))continue;var date=Instant.ofEpochMilli(r.date()).atZone(zone).toLocalDate();var ym=YearMonth.from(date);
            if(r.effectiveSpendPaise()<threshold&&(ym.equals(month)||ym.equals(month.minusMonths(1)))){var counts=small.computeIfAbsent(merchant,k->new long[4]);int offset=ym.equals(month)?0:2;counts[offset]+=r.effectiveSpendPaise();counts[offset+1]++;}
            if(!date.isBefore(today.minusDays(800)))recurring.computeIfAbsent(merchant+"|"+Objects.toString(r.bank(),"")+"|"+Objects.toString(r.cardLast4(),""),k->new ArrayList<>()).add(r);
        }
        var leaks=new ArrayList<Leak>();small.forEach((m,v)->{if(v[1]>=5)leaks.add(new Leak(m,(int)v[1],v[0],v[2],(int)v[3]));});leaks.sort(Comparator.comparingLong(Leak::paise).reversed());
        var autopays=new ArrayList<Autopay>();
        recurring.forEach((key,list)->{String id=id(key);String status=d.get("autopay:status:"+id);if("not".equals(status))return;list.sort(Comparator.comparingLong(ParsedSmsIndex.Row::date));if(list.size()<3)return;var last=list.get(list.size()-1);var previous=list.get(list.size()-2);var before=list.get(list.size()-3);LocalDate a=day(before,zone),p=day(previous,zone),date=day(last,zone);long g1=ChronoUnit.DAYS.between(a,p),g2=ChronoUnit.DAYS.between(p,date);String cadence="";LocalDate next=null;int factor=0;
            if(g1>=6&&g1<=8&&g2>=6&&g2<=8){cadence="Weekly";next=date.plusWeeks(1);factor=52;}
            else if(g1>=26&&g1<=35&&g2>=26&&g2<=35){cadence="Monthly";next=date.plusMonths(1);factor=12;}
            else if(g1>=85&&g1<=96&&g2>=85&&g2<=96){cadence="Quarterly";next=date.plusMonths(3);factor=4;}
            else if(g1>=350&&g1<=380&&g2>=350&&g2<=380){cadence="Yearly";next=date.plusYears(1);factor=1;}
            if(next==null||next.isBefore(today.minusDays(7)))return;
            // A recurring estimate requires two previous comparable amounts. Large changes need review.
            long prior=previous.effectiveSpendPaise();if(Math.abs(prior-before.effectiveSpendPaise())>Math.max(100,prior/10))return;
            autopays.add(new Autopay(id,normalize(last.merchantDisplay()==null?last.merchant():last.merchantDisplay()),cadence,next,last.effectiveSpendPaise(),last.effectiveSpendPaise()*factor,last.effectiveSpendPaise()-prior,status));
        });autopays.sort(Comparator.comparing(Autopay::next));return new Prepared(List.copyOf(leaks),List.copyOf(autopays),month,threshold);
    }
    static Prepared withMandates(Prepared base,List<Ledger.Message> messages,DailyLedger d,LocalDate today){
        var list=new ArrayList<>(base.autopays());var seen=new HashSet<String>();for(var a:list)seen.add(a.merchant());
        for(var m:messages){if(m.type!=1||BankBalances.bankFor(m)==null||m.transaction()==null||m.transaction().kind!=FinanceSms.Kind.BILL)continue;String body=m.body.toLowerCase(Locale.ROOT);if(!body.matches("(?s).*\\b(?:e[- ]?mandate|autopay|auto debit)\\b.*"))continue;var due=DueReminder.from(m,d);String merchant=normalize(DailyLedger.vendor(m));if(due==null||due.at().toLocalDate().isBefore(today)||merchant.isBlank()||seen.contains(merchant))continue;String cadence="";int factor=0;if(body.contains("monthly")){cadence="Monthly";factor=12;}else if(body.contains("weekly")){cadence="Weekly";factor=52;}else if(body.contains("quarterly")){cadence="Quarterly";factor=4;}else if(body.contains("yearly")||body.contains("annually")){cadence="Yearly";factor=1;}if(factor==0)continue;String key=id(merchant+"|"+BankBalances.accountLabel(m));String status=d.get("autopay:status:"+key);if("not".equals(status))continue;long amount=CategorySplit.paise(m.transaction().amount);list.add(new Autopay(key,merchant,cadence,due.at().toLocalDate(),amount,Math.multiplyExact(amount,factor),0,status));seen.add(merchant);}
        list.sort(Comparator.comparing(Autopay::next));return new Prepared(base.leaks(),List.copyOf(list),base.month(),base.threshold());
    }
    private static LocalDate day(ParsedSmsIndex.Row r,ZoneId zone){return Instant.ofEpochMilli(r.date()).atZone(zone).toLocalDate();}
    static DailyLedger planCancel(DailyLedger d,Autopay a){return d.with("autopay:status:"+a.key(),"cancel").with("manualbill:renewal:"+a.key(),"Review "+a.merchant().replace('|',' ')+" Renewal|"+a.next().minusDays(3)+"|0");}
}
