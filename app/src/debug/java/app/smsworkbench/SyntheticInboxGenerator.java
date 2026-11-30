package app.smsworkbench;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Generates deterministic synthetic SMS messages with fictional senders, payees, and amounts
 * for debug startup and memory benchmarking.
 */
final class SyntheticInboxGenerator {
    private static final String[] BANK_SENDERS = {
        "SYNTH-HDFCBK", "SYNTH-ICICIB", "SYNTH-SBIINB", "SYNTH-AXISBK"
    };
    private static final String[] CARD_SENDERS = {
        "SYNTH-HDFCCC", "SYNTH-ICICCC"
    };
    private static final String[] MERCHANTS = {
        "Fictional Mart", "Sample Cafe", "Demo Transit", "Test Grocers",
        "Mock Power", "Synthetic Pharmacy", "Example Bakery", "Trial Fuel"
    };

    private SyntheticInboxGenerator() {}

    static List<Ledger.Message> generate(int count, long nowMs) {
        var out = new ArrayList<Ledger.Message>(count);
        long spanMs = 180L * 86_400_000L;
        long stepMs = Math.max(1_000L, spanMs / Math.max(1, count));
        for (int i = 0; i < count; i++) {
            long ts = nowMs - (long) i * stepMs;
            int mod = i % 20;
            String sender;
            String body;
            if (mod < 11) {
                sender = BANK_SENDERS[i % BANK_SENDERS.length];
                String merchant = MERCHANTS[i % MERCHANTS.length];
                long rupees = 45 + (i * 37L) % 2400;
                long bal = 25000 + (i * 113L) % 90000;
                body = String.format(Locale.ENGLISH,
                    "Amt Sent Rs.%d.00 From %s A/C *1234 To %s via UPI Ref %010d. Avl Bal Rs.%d.00",
                    rupees, sender.substring(6), merchant, 1000000000L + i, bal);
            } else if (mod < 14) {
                sender = CARD_SENDERS[i % CARD_SENDERS.length];
                String merchant = MERCHANTS[(i + 3) % MERCHANTS.length];
                long rupees = 120 + (i * 53L) % 4500;
                body = String.format(Locale.ENGLISH,
                    "Spent Rs.%d.00 on Credit Card xx8899 at %s on 12-11-26. Avl Lmt Rs.85000.00",
                    rupees, merchant);
            } else if (mod == 14) {
                sender = BANK_SENDERS[i % BANK_SENDERS.length];
                long rupees = 15000 + (i * 19L) % 35000;
                long bal = 65000 + (i * 97L) % 90000;
                body = String.format(Locale.ENGLISH,
                    "Rs.%d.00 credited to A/C *1234 via NEFT from Fictional Payroll Ref %08d. Avl Bal Rs.%d.00",
                    rupees, 20000000 + i, bal);
            } else if (mod == 15) {
                sender = CARD_SENDERS[i % CARD_SENDERS.length];
                body = String.format(Locale.ENGLISH,
                    "Your Credit Card xx8899 statement total due Rs.%d.00 Min due Rs.500.00 due on 25-12-26",
                    3500 + (i * 17L) % 9000);
            } else if (mod < 18) {
                sender = "SYNTH-PROMO";
                body = String.format(Locale.ENGLISH,
                    "Special promotional offer #%d: Get 10%% cashback at Fictional Mart today! Unsubscribe anytime.",
                    i);
            } else {
                sender = "SYNTH-OTP";
                body = String.format(Locale.ENGLISH,
                    "%06d is your OTP for Fictional Portal login. Do not share with anyone.",
                    100000 + (i % 900000));
            }
            out.add(new Ledger.Message(sender, body, ts, 1, false));
        }
        return out;
    }
}
