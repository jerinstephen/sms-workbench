package app.smsworkbench;
import java.math.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/** Only explicit posted charges and explicit instalment counts qualify. No inferred fee components. */
final class CardChargeInsights {
    record Fee(String kind,BigDecimal amount,LocalDate date,String fingerprint) {}
    record Emi(String title,int instalment,int total,BigDecimal amount,String fingerprint) {}
    record Prepared(List<Fee> fees,BigDecimal yearlyFees,List<Emi> emis,boolean billOffer) {}
    private static final Pattern FEES=Pattern.compile("(?i)\\b(annual\\s+fee|late(?:\\s+payment)?\\s+fee|finance\\s+charges?|interest\\s+charged|forex\\s+markup|GST)\\b");
    private static final Pattern EMI=Pattern.compile("(?i)\\b(?:EMI|instal(?:l)?ment)\\s*(\\d{1,3})\\s*(?:of|/)\\s*(\\d{1,3})\\b");
    static boolean explicitPostedFee(String body){
        if(EMI.matcher(body).find())return false;var fee=FEES.matcher(body);
        String cash="(?:INR|Rs\\.?|\\u20b9)\\s*[0-9][0-9,]*(?:\\.[0-9]{1,2})?";
        while(fee.find()){
            if(Pattern.compile("(?i)^\\s*(?:(?:of|is)\\s+|[:=-]\\s*)?"+cash).matcher(body.substring(fee.end())).find())return true;
            if(Pattern.compile("(?i)"+cash+"\\s*(?:(?:for|as|towards)\\s+)?$").matcher(body.substring(0,fee.start())).find())return true;
        }return false;
    }
    static Prepared prepare(CardAccounts.Account card,FinanceAdjustments adjustments,LocalDate today,ZoneId zone) {
        var fees=new ArrayList<Fee>();var emis=new ArrayList<Emi>();BigDecimal sum=BigDecimal.ZERO;
        for(var event:card.events()) {
            if(event.amount().signum()>=0)continue;
            var m=event.message();var date=Trip.time(m,zone).instant().atZone(zone).toLocalDate();
            if(date.isAfter(today))continue;
            var fee=FEES.matcher(m.body);var amount=adjustments.expense(m);
            if(amount==null||amount.signum()<=0)continue;
            if(date.getYear()==today.getYear()&&explicitPostedFee(m.body)&&fee.find()){fees.add(new Fee(fee.group(1),amount,date,m.fingerprint()));sum=sum.add(amount);}
            var emi=EMI.matcher(m.body);
            if(emi.find()){int current=Integer.parseInt(emi.group(1)),total=Integer.parseInt(emi.group(2));if(current>=1&&current<=total&&total<=600)emis.add(new Emi(DailyLedger.vendor(m),current,total,amount,m.fingerprint()));}
        }
        return new Prepared(List.copyOf(fees),sum,List.copyOf(emis),card.statement()!=null&&CardAccounts.isBillOffer(card.statement().source().body));
    }
    static DailyLedger watchRefund(DailyLedger d,String card,Ledger.Message purchase,LocalDate since,int days) {
        int wait=Math.max(1,Math.min(90,days));String id="refundwatch:"+purchase.fingerprint();
        return d.with("manualbill:"+id,"Refund Follow-Up|"+since.plusDays(wait)+"|0")
            .with("cardplan-card:"+id,card).with("cardplan-kind:"+id,"refund")
            .with("card-refund-watch:"+purchase.fingerprint(),since+"|"+wait)
            .with("paid:"+id,"").with("notified:"+id,"");
    }
    static boolean refundResolved(WorkbenchData data,String fingerprint) {
        for(var m:data.inbox().messages())if(m.fingerprint().equals(fingerprint)) {
            var original=Ledger.expense(m);
            return original!=null&&original.signum()>0&&data.adjustments().refunds().getOrDefault(fingerprint,0L)>=CategorySplit.paise(original);
        }
        return false;
    }
}
