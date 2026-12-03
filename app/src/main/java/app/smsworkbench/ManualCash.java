package app.smsworkbench;

import java.math.BigDecimal;
import java.util.UUID;

/** Manual cash entry format persisted cleanly alongside SMS rows with source='MANUAL'. */
final class ManualCash {
    static final int TYPE = -32;
    static final String SENDER = "Cash";
    static final String SOURCE_MANUAL = "MANUAL";
    static final String DEFAULT_CATEGORY = "Cash";

    private ManualCash() {}

    static boolean isManual(Ledger.Message message) {
        return message != null && message.type == TYPE && SENDER.equals(message.sender);
    }

    static Ledger.Message createMessage(long amountPaise, String category, String note, long dateMs) {
        if (amountPaise <= 0L) throw new IllegalArgumentException("Amount must be positive");
        String cleanCat = category == null || category.trim().isEmpty() ? DEFAULT_CATEGORY : category.trim().replace('\n', ' ');
        String cleanNote = note == null ? "" : note.trim().replace('\n', ' ');
        String amountStr = BigDecimal.valueOf(amountPaise, 2).stripTrailingZeros().toPlainString();
        String uid = UUID.randomUUID().toString();
        String body = amountStr + "\n" + cleanCat + "\n" + cleanNote + "\n" + uid;
        return new Ledger.Message(SENDER, body, dateMs, TYPE, false, cleanCat);
    }

    static FinanceSms.Transaction transaction(String sender, String body) {
        if (!SENDER.equals(sender) || body == null) return null;
        String[] parts = body.split("\n", -1);
        if (parts.length < 4) return null;
        try {
            BigDecimal amount = new BigDecimal(parts[0].trim());
            if (amount.signum() <= 0) return null;
            return new FinanceSms.Transaction(FinanceSms.Kind.EXPENSE, amount);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    static String category(Ledger.Message message) {
        if (!isManual(message) || message.body == null) return DEFAULT_CATEGORY;
        String[] parts = message.body.split("\n", -1);
        String cat = parts.length >= 2 ? parts[1].trim() : "";
        return cat.isEmpty() ? DEFAULT_CATEGORY : cat;
    }

    static String note(Ledger.Message message) {
        if (!isManual(message) || message.body == null) return "";
        String[] parts = message.body.split("\n", -1);
        return parts.length >= 3 ? parts[2].trim() : "";
    }

    static String merchantLabel(Ledger.Message message) {
        String note = note(message);
        return note.isEmpty() ? "Cash" : note;
    }
}
