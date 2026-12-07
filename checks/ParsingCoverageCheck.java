package app.smsworkbench;

import java.util.*;
import java.nio.file.*;
import java.time.*;

public final class ParsingCoverageCheck {
 public static void main(String[] args)throws Exception{
  var banks=new HashSet<String>();
for(String line:Files.readAllLines(Path.of("checks/fixtures/card_programme.tsv"))){var p=line.split("\t",4);
banks.add(p[0]);
}
  for(String bank:banks){TeachingRules.install(List.of());
String body="Your card journal entry INR 499 at PRIVATEPERSON. Ref 789123.";
var sample=new Ledger.Message(bank,body,1000,1,false);
assert sample.transaction()==null;
var known=new Ledger.Message(bank,"INR 100 debited from A/c XX1234 to CAFE via UPI.",1000,1,false);
assert known.transaction()!=null;
var coverage=ParsingCoverage.prepare(List.of(sample,known,new Ledger.Message(bank,"OTP 123456 to log in",1000,1,false)));
assert coverage.total()==2;
assert coverage.understood()==1;
assert coverage.percent()==50;
String export=ParsingCoverage.export(coverage);
assert !export.contains("PRIVATEPERSON");
assert !export.contains("789123");
assert !export.contains("499");
var rule=TeachingRules.create(sample,FinanceSms.Kind.EXPENSE,2000);
assert TeachingRules.decode(TeachingRules.encode(rule)).equals(rule);
TeachingRules.install(List.of(rule));
assert sample.transaction()==null;
var future=new Ledger.Message(bank,body.replace("499","599").replace("789123","121212"),3000,1,false);
assert future.transaction().amount.intValue()==599;
assert future.transaction().kind==FinanceSms.Kind.EXPENSE;
assert known.transaction().amount.intValue()==100;
assert new Ledger.Message("UNKNOWN",body,3000,1,false).transaction()==null;

   var d=DailyLedger.EMPTY.with("teach-rule:"+rule.id(),TeachingRules.encode(rule));
assert TeachingRules.from(DailyLedger.decode(d.encode())).size()==1;
assert !d.withMessageDetailsFor(List.of()).get("teach-rule:"+rule.id()).isEmpty();
assert ParsedSmsIndex.rulesVersion(d,FinanceAdjustments.EMPTY)!=ParsedSmsIndex.rulesVersion(DailyLedger.EMPTY,FinanceAdjustments.EMPTY);
assert TeachingRules.template("INR 12 spent. Balance INR 400")==null;

  }
  TeachingRules.install(List.of());
System.out.println("Coverage and prospective teaching goldens passed");

 }
}
