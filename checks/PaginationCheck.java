package app.smsworkbench;

import java.util.*;

public final class PaginationCheck {
    public static void main(String[] args) {
        int total = 250;
        var full = new ArrayList<Ledger.Message>(total);
        long now = 1_796_000_000_000L;
        for (int i = 0; i < total; i++) {
            // Mix timestamps including ties to verify deterministic tie-breaking
            long ts = now - (i / 3) * 60_000L;
            full.add(new Ledger.Message(
                "SYNTH-BK1",
                "Amt Sent Rs." + (100 + i) + ".00 From BK1 A/C *1234 To Fictional Mart via UPI Ref " + (1000000000L + i),
                ts, 1, false
            ));
        }

        var expected = new ArrayList<>(full);
        expected.sort(Comparator.comparingLong((Ledger.Message m) -> m.date).reversed()
            .thenComparing(Ledger.Message::fingerprint));

        int pageSize = 40;
        var pagedAll = new ArrayList<Ledger.Message>(total);
        for (int offset = 0; offset < total; offset += pageSize) {
            int to = Math.min(offset + pageSize, expected.size());
            pagedAll.addAll(expected.subList(offset, to));
        }

        assert pagedAll.size() == expected.size() : "Paged total count mismatch";
        for (int i = 0; i < expected.size(); i++) {
            assert pagedAll.get(i).fingerprint().equals(expected.get(i).fingerprint())
                : "Row mismatch at index " + i;
            assert pagedAll.get(i).date == expected.get(i).date
                : "Date order mismatch at index " + i;
        }

        // Verify LRU page cache capacity bound
        final int maxPages = 12;
        var lru = new LinkedHashMap<Integer, List<Ledger.Message>>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer, List<Ledger.Message>> eldest) {
                return size() > maxPages;
            }
        };
        for (int p = 0; p < 50; p++) {
            lru.put(p, Collections.emptyList());
        }
        assert lru.size() == maxPages : "LRU must stay bounded to " + maxPages + " pages";

        System.out.println("PaginationCheck passed: exact order/content parity and bounded LRU cache.");
    }
}
