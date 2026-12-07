package app.smsworkbench;
import androidx.annotation.WorkerThread;
/** Room mirror and backup journal are updated in the same store transaction. */
@WorkerThread
final class TeachingRuleStore {
 static void persist(WorkbenchDatabase db,DailyLedger d){var rules=TeachingRules.from(d);db.parts().clearParsingRules();for(var r:rules){var row=new WorkbenchDatabase.ParsingRuleRow();row.id=r.id();row.sender=r.sender();row.template=r.template();row.kind=r.kind();row.activeAfter=r.after();db.parts().saveParsingRule(row);}}
 static void load(WorkbenchDatabase db){var rules=new java.util.ArrayList<TeachingRules.Rule>();for(var r:db.parts().parsingRules())rules.add(new TeachingRules.Rule(r.id,r.sender,r.template,r.kind,r.activeAfter));TeachingRules.install(rules);}
}
