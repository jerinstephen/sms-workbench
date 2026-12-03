package app.smsworkbench;

enum FlowType {
    SPEND,
    TRANSFER,
    INCOME,
    EXCLUDED,
    NOT_ME;

    boolean countsAsSpend() {
        return this == SPEND;
    }

    static FlowType fromStored(String raw, FlowType fallback) {
        if (raw == null || raw.isEmpty()) return fallback;
        try {
            return valueOf(raw);
        } catch (IllegalArgumentException ignored) { /* Expected malformed optional input; preserve the existing fallback. */
            return fallback;
        }
    }

    static FlowType inferDefault(FinanceSms.Transaction tx, String categoryOverride, String body) {
        if (tx == null) return EXCLUDED;
        if (Ledger.EXCLUDED.equals(categoryOverride)) return EXCLUDED;
        return switch (tx.kind) {
            case EXPENSE -> (body != null && FinanceSms.cardPayment(body)) ? TRANSFER : SPEND;
            case CREDIT, REFUND -> INCOME;
            case TRANSFER -> TRANSFER;
            case BILL -> EXCLUDED;
        };
    }
}
