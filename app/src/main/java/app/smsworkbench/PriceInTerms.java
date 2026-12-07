package app.smsworkbench;
import java.math.*;
import java.util.*;
/** Optional, constant-time perspective. Never changes an allowance or posted transaction. */
final class PriceInTerms {
    record Config(boolean enabled,BigDecimal income,int hours,boolean confirmed,String goal,BigDecimal target,BigDecimal goalPerDay,BigDecimal daily,BigDecimal weekly) {}
    record Terms(BigDecimal hours,BigDecimal goalShare,BigDecimal goalDays,BigDecimal dailyShare,BigDecimal weeklyShare,String goal) {
        String line(){var parts=new ArrayList<String>();if(hours!=null)parts.add(hours.stripTrailingZeros().toPlainString()+" hours of work");if(goalShare!=null)parts.add(goalShare.stripTrailingZeros().toPlainString()+"% of "+goal);if(goalDays!=null)parts.add(goalDays.stripTrailingZeros().toPlainString()+" days toward "+goal);if(dailyShare!=null)parts.add(dailyShare.stripTrailingZeros().toPlainString()+"% of today's allowance");if(weeklyShare!=null)parts.add(weeklyShare.stripTrailingZeros().toPlainString()+"% of this week's allowance");return String.join(" \u00b7 ",parts);}
    }
    static BigDecimal positive(String raw){try{var n=new BigDecimal(raw);return n.signum()>0?n:null;}catch(Exception e){return null;}}
    static Config config(DailyLedger d,BigDecimal daily){int hours=160;try{hours=Integer.parseInt(d.get("terms:hours"));}catch(Exception ignored){}if(hours<1||hours>744)hours=160;String id=d.get("goal:active");return new Config(!"off".equals(d.get("terms:enabled")),positive(d.get("terms:income")),hours,"yes".equals(d.get("terms:confirmed")),d.get("goal:name:"+id),positive(d.get("goal:target:"+id)),positive(d.get("goal:daily:"+id)),daily,positive(d.get(WeeklyAllowance.AMOUNT)));}
    private static BigDecimal ratio(BigDecimal n,BigDecimal denominator,BigDecimal scale){return denominator==null||denominator.signum()<=0?null:n.multiply(scale).divide(denominator,1,RoundingMode.HALF_UP);}
    static Terms of(BigDecimal price,Config c){if(price==null||price.signum()<=0||c==null||!c.enabled())return new Terms(null,null,null,null,null,"");return new Terms(c.confirmed()?ratio(price,c.income(),BigDecimal.valueOf(c.hours())):null,c.goal().isBlank()?null:ratio(price,c.target(),BigDecimal.valueOf(100)),c.goal().isBlank()?null:ratio(price,c.goalPerDay(),BigDecimal.ONE),ratio(price,c.daily(),BigDecimal.valueOf(100)),ratio(price,c.weekly(),BigDecimal.valueOf(100)),c.goal());}
}
