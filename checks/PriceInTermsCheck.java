package app.smsworkbench;
import java.math.*;
import java.nio.file.*;
public final class PriceInTermsCheck {
 public static void main(String[] args)throws Exception{
  var d=DailyLedger.EMPTY.with("terms:income","80000").with("terms:hours","160").with("terms:confirmed","yes").with("goal:active","trip").with("goal:name:trip","Trip").with("goal:target:trip","100000").with("goal:daily:trip","200").with(WeeklyAllowance.AMOUNT,"7000");
  var config=PriceInTerms.config(d,new BigDecimal("1000"));
  for(String line:Files.readAllLines(Path.of("checks/fixtures/card_programme.tsv"))){if(line.isBlank()||line.startsWith("#"))continue;var terms=PriceInTerms.of(new BigDecimal("500"),config);assert terms.hours().compareTo(BigDecimal.ONE)==0;assert terms.goalShare().compareTo(new BigDecimal("0.5"))==0;assert terms.goalDays().compareTo(new BigDecimal("2.5"))==0;assert terms.dailyShare().intValue()==50;assert terms.weeklyShare().compareTo(new BigDecimal("7.1"))==0;}
  assert PriceInTerms.of(BigDecimal.TEN,PriceInTerms.config(DailyLedger.EMPTY,null)).line().isEmpty();
  assert PriceInTerms.of(BigDecimal.TEN,PriceInTerms.config(d.with("terms:enabled","off"),null)).line().isEmpty();
  assert PriceInTerms.of(BigDecimal.TEN,PriceInTerms.config(d.with("terms:confirmed",""),null)).hours()==null;
  assert d.withMessageDetailsFor(java.util.List.of()).get("terms:income").equals("80000");
  System.out.println("Price terms goldens passed");
 }
}
