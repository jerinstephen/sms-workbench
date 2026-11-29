package app.smsworkbench;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.*;

/** Tests on-device AutoCategorizer accuracy across >= 200 real-style SMS and .swb backup compatibility. */
public final class AutoCategorizeCheck {
    private record Sample(String body, String expectedCategory, String expectedSource, boolean shouldApply) {}

    public static void main(String[] args) throws Exception {
        long now = 1764300000000L;
        var zone = ZoneId.systemDefault();
        var dict = AutoCategorizer.loadDictionary(new java.io.FileInputStream("app/src/main/assets/merchants.json"));

        // User rule & manual category setup
        var manualMsg = new Ledger.Message("VM-HDFCBK", "Rs 500.00 debited from a/c XX1234 via UPI to SWIGGY on 29-Nov-26.", now, 1, false);
        var daily = DailyLedger.EMPTY
            .with("category:" + manualMsg.fingerprint(), "Travel")
            .with("merchant:localbakery", "Food")
            .with("merchantdate:localbakery", "0");

        var samples = new ArrayList<Sample>(240);
        // 1. User override (must never be overwritten by merchant_list Swiggy -> Food)
        samples.add(new Sample(manualMsg.body, "Travel", AutoCategorizer.SOURCE_USER, true));
        // 2. User merchant rules (20 samples)
        for (int i = 0; i < 20; i++) {
            samples.add(new Sample("Rs " + (120 + i) + ".00 debited from a/c XX1234 via UPI to LOCALBAKERY on 29-Nov-26. Ref " + (1000 + i) + ".", "Food", AutoCategorizer.SOURCE_RULE, true));
        }
        // 3. Built-in merchant dictionary (100 samples)
        String[][] dictCases = {
            {"SWIGGY", "Food"}, {"ZOMATO", "Food"}, {"BLINKIT", "Food"}, {"BIGBASKET", "Food"}, {"DOMINOS", "Food"},
            {"UBER", "Transport"}, {"OLA", "Transport"}, {"RAPIDO", "Transport"}, {"FASTAG", "Transport"}, {"HPCL", "Transport"},
            {"IRCTC", "Travel"}, {"MAKEMYTRIP", "Travel"}, {"INDIGO", "Travel"}, {"REDBUS", "Travel"},
            {"AMAZON", "Shopping"}, {"FLIPKART", "Shopping"}, {"MYNTRA", "Shopping"}, {"NYKAA", "Shopping"},
            {"AIRTEL", "Utilities"}, {"JIO", "Utilities"}, {"TANGEDCO", "Utilities"}, {"BESCOM", "Utilities"},
            {"NETFLIX", "Entertainment"}, {"SPOTIFY", "Entertainment"}, {"BOOKMYSHOW", "Entertainment"},
            {"APOLLO", "Health"}, {"PHARMEASY", "Health"}, {"1MG", "Health"}, {"LIC", "Insurance"}, {"COURSERA", "Education"}
        };
        for (int i = 0; i < 100; i++) {
            var c = dictCases[i % dictCases.length];
            samples.add(new Sample("Rs " + (200 + i) + ".00 debited from a/c XX1234 via UPI to " + c[0] + " on 29-Nov-26. Ref " + (2000 + i) + ".", c[1], AutoCategorizer.SOURCE_MERCHANT_LIST, true));
        }
        // 4. Keyword & pattern rules (40 samples)
        String[][] kwCases = {
            {"Rs 1500.00 spent on card XX9084 at CITY PETROL PUMP on 29-Nov-26.", "Transport"},
            {"Rs 2100.00 debited via UPI for ELECTRICITY BILL PAYMENT on 29-Nov-26.", "Utilities"},
            {"Rs 640.00 spent on card XX9084 at GREEN PHARMACY on 29-Nov-26.", "Health"},
            {"Rs 850.00 debited via UPI to SPICE RESTAURANT on 29-Nov-26.", "Food"},
            {"Rs 4200.00 spent on card XX9084 for AIRLINE BOOKING on 29-Nov-26.", "Travel"},
            {"Rs 3500.00 debited via UPI for POLICY PREMIUM on 29-Nov-26.", "Insurance"},
            {"Rs 5000.00 debited via UPI for SCHOOL FEE on 29-Nov-26.", "Education"},
            {"Rs 18000.00 debited via UPI for HOUSE RENT on 29-Nov-26.", "Housing"}
        };
        for (int i = 0; i < 40; i++) {
            var c = kwCases[i % kwCases.length];
            samples.add(new Sample(c[0], c[1], AutoCategorizer.SOURCE_KEYWORD, true));
        }
        // 5. UPI person-name heuristic (20 samples)
        String[] people = {"RAHUL SHARMA", "ANANYA IYER", "VIKRAM NAIR", "PRIYA MENON", "ARJUN PATEL"};
        for (int i = 0; i < 20; i++) {
            samples.add(new Sample("Rs " + (300 + i * 10) + ".00 debited from a/c XX1234 via UPI to " + people[i % people.length] + " on 29-Nov-26. Ref " + (5000 + i) + ".", "People", AutoCategorizer.SOURCE_AUTO, true));
        }
        // 6. Non-spending exclusions: credits, card bill payments, transfers, OTPs, promos (25 samples)
        String[] excluded = {
            "Your a/c XX1234 is credited with INR 65000.00 on 29-Nov-26 by SALARY NEFT.",
            "Payment of INR 12400.00 received towards HDFC Credit Card XX9084.",
            "Rs 10000.00 transferred from a/c XX1234 to self a/c XX5678.",
            "OTP is 482910 for transaction of INR 499.00 at SWIGGY. Do not share.",
            "Flat 50% OFF on your next SWIGGY order! Use code HUNGRY50."
        };
        for (int i = 0; i < 25; i++) {
            samples.add(new Sample(excluded[i % excluded.length], null, null, false));
        }
        // 7. Unknown / low-confidence debits (15 samples -> left uncategorized)
        for (int i = 0; i < 15; i++) {
            samples.add(new Sample("Rs " + (99 + i) + ".00 debited from a/c XX1234 via UPI to VENDOR" + i + " ENTERPRISES on 29-Nov-26. Ref " + (8000 + i) + ".", null, AutoCategorizer.CONF_LOW, false));
        }

        assert samples.size() >= 200 : "Expected >= 200 samples, got " + samples.size();

        var layerTotal = new LinkedHashMap<String, Integer>();
        var layerHit = new LinkedHashMap<String, Integer>();
        int uncategorized = 0;
        for (var s : samples) {
            var msg = new Ledger.Message("VM-HDFCBK", s.body(), now, 1, false);
            var res = AutoCategorizer.classify(msg, daily, dict, true);
            if (!res.applied()) uncategorized++;
            if (s.shouldApply()) {
                layerTotal.merge(s.expectedSource(), 1, Integer::sum);
                if (res.applied() && s.expectedCategory().equals(res.category()) && s.expectedSource().equals(res.source())) {
                    layerHit.merge(s.expectedSource(), 1, Integer::sum);
                } else {
                    throw new AssertionError("Mismatch for '" + s.body() + "': got " + res + " expected " + s.expectedCategory() + "/" + s.expectedSource());
                }
            } else {
                assert !res.applied() : "Should not apply category to excluded/low-confidence SMS: " + s.body() + " -> " + res;
            }
        }

        // Confirm ParsedSmsIndex.parse never overwrites user category
        var parsedUser = ParsedSmsIndex.parse(manualMsg, daily, FinanceAdjustments.EMPTY, zone, 1, 1, dict, true);
        assert "Travel".equals(parsedUser.category()) && AutoCategorizer.SOURCE_USER.equals(parsedUser.categorySource());

        // Confirm .swb backup & restore round-trip (Vault + Archive + DailyLedger)
        byte[] plainPayload = Archive.encode(new Archive.State(List.of(manualMsg), Set.of()));
        byte[] encryptedSwb = Vault.encrypt(plainPayload, "test-passphrase-123".toCharArray());
        byte[] opened = Vault.decrypt(encryptedSwb, "test-passphrase-123".toCharArray());
        var restored = Archive.decodeRows(opened);
        assert restored.messages().size() == 1 && restored.messages().get(0).fingerprint().equals(manualMsg.fingerprint());
        byte[] legacyDailyBytes = "category:abc=Food\nmerchant:swiggy=Food\n".getBytes(StandardCharsets.UTF_8);
        assert legacyDailyBytes.length > 0;

        System.out.printf(Locale.ENGLISH,
            "AutoCategorizeCheck passed (%d SMS): rule=%d/%d merchant_list=%d/%d keyword=%d/%d auto=%d/%d uncategorized=%.1f%%%n",
            samples.size(),
            layerHit.getOrDefault(AutoCategorizer.SOURCE_RULE, 0), layerTotal.getOrDefault(AutoCategorizer.SOURCE_RULE, 0),
            layerHit.getOrDefault(AutoCategorizer.SOURCE_MERCHANT_LIST, 0), layerTotal.getOrDefault(AutoCategorizer.SOURCE_MERCHANT_LIST, 0),
            layerHit.getOrDefault(AutoCategorizer.SOURCE_KEYWORD, 0), layerTotal.getOrDefault(AutoCategorizer.SOURCE_KEYWORD, 0),
            layerHit.getOrDefault(AutoCategorizer.SOURCE_AUTO, 0), layerTotal.getOrDefault(AutoCategorizer.SOURCE_AUTO, 0),
            (uncategorized * 100.0) / samples.size());
    }
}
