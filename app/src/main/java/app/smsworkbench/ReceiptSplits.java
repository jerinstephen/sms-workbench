package app.smsworkbench;

import java.util.*;

final class ReceiptSplits {
    static Map<String,Long> shares(List<TripExtras.Line> lines, List<String> travelers, long expense) {
        var shares = new LinkedHashMap<String,Long>();
        travelers.forEach(name -> shares.put(name,0L));
        long total=0, tax=0;
        for (var line:lines) {
            total=Math.addExact(total,line.paise());
            if (line.proRata()) { tax=Math.addExact(tax,line.paise()); continue; }
            if (line.participants().isEmpty() || !travelers.containsAll(line.participants())) throw new IllegalArgumentException("Assign every item to at least one traveler.");
            long[] weights=new long[line.participants().size()]; Arrays.fill(weights,1);
            long[] amounts=PeopleSplit.apportioned(line.paise(),weights);
            for(int i=0;i<amounts.length;i++) shares.merge(line.participants().get(i),amounts[i],Math::addExact);
        }
        if(total!=expense) throw new IllegalArgumentException("Receipt items must total the full expense before saving its split.");
        long[] weights=shares.values().stream().mapToLong(Long::longValue).toArray();
        if(Arrays.stream(weights).allMatch(value -> value==0)) throw new IllegalArgumentException("Assign at least one item before distributing tax and service.");
        if(tax>0) {
            long[] taxes=PeopleSplit.apportioned(tax,weights); int i=0;
            for(String person:travelers) shares.merge(person,taxes[i++],Math::addExact);
        }
        shares.values().removeIf(value -> value==0);
        return shares;
    }
}
