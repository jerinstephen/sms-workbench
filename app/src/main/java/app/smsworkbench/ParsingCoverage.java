package app.smsworkbench;
import java.util.*;import java.util.regex.*;
final class ParsingCoverage {
 record Group(String sender,String masked,int count,Ledger.Message sample,boolean teachable){}
 record Prepared(int understood,int total,int percent,List<Group> groups){}
 private static final Pattern FINANCIAL=Pattern.compile("(?i)\\b(?:upi|a/c|account|card|debited|credited|payment|txn|transaction|mandate|autopay|balance|inr|rs)\\b|\\u20b9");
 private static final Set<String> SAFE=Set.of("inr","rs","bank","upi","account","card","credit","debit","debited","credited","payment","received","sent","paid","purchase","purchased","transaction","txn","amount","balance","available","avl","due","total","minimum","statement","refund","refunded","reversed","fee","interest","charged","for","from","to","at","on","by","via","of","your","a","c","has","been","is","was","will","be","with","and","towards","e","mandate","autopay","monthly","weekly","yearly","quarterly");
 static boolean financialLooking(Ledger.Message m){return m.type==1&&BankSmsScope.mightInclude(m.type,m.sender,m.body)&&FINANCIAL.matcher(m.body).find();}
 /** Allowlisted vocabulary only: names, IDs, dates, amounts, URLs and references never survive export. */
 static String masked(String body){var parts=new ArrayList<String>();for(String token:body.toLowerCase(Locale.ROOT).split("[^a-z]+")){String value=SAFE.contains(token)?token:"<masked>";if(!value.equals("<masked>")||parts.isEmpty()||!parts.get(parts.size()-1).equals(value))parts.add(value);}return String.join(" ",parts);}
 static Prepared prepare(List<Ledger.Message> messages){int total=0,understood=0;var groups=new TreeMap<String,Group>();for(var m:messages){if(!financialLooking(m))continue;total++;if(m.transaction()!=null){understood++;continue;}String masked=masked(m.body),sender=Objects.toString(BankBalances.bankForSender(m.sender),"Bank");String key=sender+"|"+masked;var prior=groups.get(key);groups.put(key,new Group(sender,masked,prior==null?1:prior.count()+1,prior==null?m:prior.sample(),TeachingRules.template(m.body)!=null));}return new Prepared(understood,total,total==0?0:(int)Math.round(100.0*understood/total),List.copyOf(groups.values()));}
 static String export(Prepared p){var lines=new ArrayList<String>();lines.add("Masked Financial SMS Templates — On-Device Review");for(var g:p.groups())lines.add(g.sender()+" | "+g.count()+" messages | "+g.masked());return String.join("\n",lines);}
}
