package app.smsworkbench;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class MandateNoticeCheck {
    public static void main(String[] args) {
        String notice = "E-Mandate!\nRs.1850.00 will be deducted on 05/12/26, 00:00:00\nFor Google Play mandate\nUMN 5f3da2358b2bc920e063a4d7bf0a4699@oksbi\nMaintain Balance\n-HDFC Bank";
        var zone = ZoneId.of("Asia/Kolkata");
        var sms = new Ledger.Message("HDFCBK", notice, Instant.parse("2026-12-03T00:00:00Z").toEpochMilli(), 1, false);
        assert sms.transaction() != null && sms.transaction().kind == FinanceSms.Kind.BILL;
        assert sms.transaction().amount.compareTo(new BigDecimal("1850.00")) == 0;
        assert Ledger.expense(sms) == null;
        assert DailyLedger.EMPTY.allocations(FinanceAdjustments.EMPTY, sms).isEmpty();
        var due = DueReminder.from(sms, DailyLedger.EMPTY);
        assert due != null && due.paise() == 185000;
        assert due.at().equals(LocalDateTime.of(2026, 12, 5, 0, 0)) : due;
        for (String text : new String[]{
            "Your HDFC account will be debited Rs.1850.00 on 05/12/2026 for Google Play.",
            "HDFC mandate is scheduled to be deducted for Rs.1850.00 on 05/12/26.",
            "Rs.1850.00 will be charged to your card for Google Play."}) {
            var parsed = FinanceSms.parse(1, text);
            assert parsed != null && parsed.kind == FinanceSms.Kind.BILL : text;
        }
        var posted = FinanceSms.parse(1, "Your HDFC account has been debited Rs.1850.00 for Google Play via UPI.");
        assert posted != null && posted.kind == FinanceSms.Kind.EXPENSE;
        assert FinanceSms.parse(1, "Failed mandate: Rs.1850.00 will be deducted on 05/12/26") == null;
        assert FinanceSms.parse(2, notice) == null;
        System.out.println("MandateNoticeCheck passed: future mandate excluded from spending, dated reminder retained, completed debit counted.");
    }
}
