package app.smsworkbench;

import java.io.*;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;

final class StatementCsv {
    static final int TYPE = -31;
    static final String SOURCE = "Imported statement";
    record Row(Ledger.Message entry, String status) {}

    static FinanceSms.Transaction transaction(String source, String body) {
        String[] parts=body.split("\n",-1);
        if (!SOURCE.equals(source) || parts.length!=4 || !parts[0].matches("[0-9]{1,12}(\\.[0-9]{1,2})?")
            || parts[1].length()>160 || parts[1].trim().isEmpty() || !parts[2].matches("Debit|Credit")
            || !parts[3].matches("[A-Za-z0-9._/-]{1,80}")) return null;
        BigDecimal amount=new BigDecimal(parts[0]);
        if (amount.signum()<=0) return null;
        return new FinanceSms.Transaction(parts[2].equals("Debit") ? FinanceSms.Kind.EXPENSE : FinanceSms.Kind.CREDIT,amount);
    }

    private static List<String> fields(String line) throws IOException {
        var result=new ArrayList<String>();
        var value=new StringBuilder();
        boolean quoted=false, closed=false;
        for(int i=0;i<line.length();i++) {
            char ch=line.charAt(i);
            if(ch=='"') {
                if(quoted && i+1<line.length() && line.charAt(i+1)=='"') {value.append(ch);i++;}
                else if(quoted) {quoted=false;closed=true;}
                else if(value.length()==0 && !closed) quoted=true;
                else throw new IOException("Invalid CSV quoting.");
            } else if(ch==',' && !quoted) {result.add(value.toString().trim());value.setLength(0);closed=false;}
            else if(closed) throw new IOException("Invalid text after quoted field.");
            else value.append(ch);
        }
        if(quoted) throw new IOException("Multiline CSV fields are unsupported.");
        result.add(value.toString().trim());
        return result;
    }
    static List<Row> preview(Reader reader,List<Ledger.Message> messages,ZoneId zone) throws IOException {
        var in=new BufferedReader(reader);
        String header=in.readLine();
        if(header==null || !header.replace("\uFEFF","").trim().equalsIgnoreCase("date,merchant,debit,credit,reference"))
            throw new IOException("Expected date,merchant,debit,credit,reference. Use YYYY-MM-DD dates and INR amounts.");
        var matches=new HashMap<String,List<Ledger.Message>>();
        var refs=new HashSet<String>();
        for(var m:messages) if(m.transaction()!=null) {
            String key=Trip.time(m,zone).instant().atZone(zone).toLocalDate()+"|"+DailyLedger.key(DailyLedger.vendor(m))+"|"+m.transaction().kind;
            matches.computeIfAbsent(key,k->new ArrayList<>()).add(m);
            if(m.type==TYPE) refs.add(m.body.split("\n",-1)[3]);
        }
        var result=new ArrayList<Row>();
        String line;
        while((line=in.readLine())!=null) {
            if(line.trim().isEmpty()) continue;
            if(result.size()>=5000 || line.length()>2048) throw new IOException("CSV limit is 5,000 rows and 2,048 characters per row.");
            var f=fields(line);
            if(f.size()!=5 || f.get(2).isEmpty()==f.get(3).isEmpty()) throw new IOException("Enter exactly one debit or credit on each row.");
            boolean debit=!f.get(2).isEmpty();
            LocalDate date;
            try {date=LocalDate.parse(f.get(0));} catch(RuntimeException invalid){throw new IOException("Invalid statement date.");}
            String body=f.get(debit?2:3).replace(",","")+"\n"+f.get(1)+"\n"+(debit?"Debit":"Credit")+"\n"+f.get(4);
            var m=new Ledger.Message(SOURCE,body,date.atStartOfDay(zone).toInstant().toEpochMilli(),TYPE,false);
            if(m.transaction()==null) throw new IOException("Invalid INR amount, merchant or reference.");
            var candidates=matches.getOrDefault(date+"|"+DailyLedger.key(f.get(1))+"|"+m.transaction().kind,Collections.emptyList());
            String status="Missing";
            if(!refs.add(f.get(4))) status="Existing reference";
            else if(!candidates.isEmpty()) status=candidates.stream().anyMatch(x->x.transaction().amount.compareTo(m.transaction().amount)==0) ? "Possible match" : "Amount mismatch";
            result.add(new Row(m,status));
        }
        return result;
    }
}
