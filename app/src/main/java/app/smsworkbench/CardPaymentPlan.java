package app.smsworkbench;
import java.math.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** New planning projection; does not modify posted payments, spending or bank estimates. */
final class CardPaymentPlan {
    record Account(String key, String title, BigDecimal balance, BigDecimal reserved,List<CommitmentModels.CommitmentRecord> commitments) {
        Account(String key,String title,BigDecimal balance,BigDecimal reserved){this(key,title,balance,reserved,List.of());}
    }
    record Prepared(List<Account> accounts, List<CommitmentModels.CommitmentRecord> commitments,
                    BigDecimal commitmentsTotal, LocalDate due, boolean hasUnassignedCommitments) {}
    record Projection(BigDecimal afterPayment, BigDecimal leftAfterCommitments, boolean shortfall) {}
    static Prepared prepare(List<BankBalances.History> histories, CommitmentModels.CommitmentsSnapshot snapshot,
                            LocalDate today, LocalDate due) {
        var accounts = new ArrayList<Account>();
        for (var h : histories) if (h.estimate() != null) accounts.add(new Account(h.latest().bank() + "|" + h.latest().account(),
            h.latest().bank() + " \u2022\u2022" + h.latest().account(), h.estimate().amount(), BigDecimal.ZERO));
        var rows = new ArrayList<CommitmentModels.CommitmentRecord>();
        BigDecimal reserve = BigDecimal.ZERO;
        boolean unassigned = false;
        if (snapshot != null && due != null) for (var c : snapshot.commitments()) {
            if (!c.includedInTotal() || c.cardFinanced() || c.remainingUnpaidPaise() <= 0 || c.dueDate() == null || c.dueDate().isAfter(due)) continue;
            rows.add(c);
            reserve = reserve.add(CategorySplit.rupees(c.remainingUnpaidPaise()));
            unassigned |= c.accountHint() == null || c.accountHint().isEmpty();
        }
        var resolved = new ArrayList<Account>();
        for (var account : accounts) {
            var matching = Collections.unmodifiableList(rows.stream()
                .filter(c -> c.accountHint() == null || c.accountHint().isEmpty()
                    || account.key().equals(c.accountHint()) || account.title().equals(c.accountHint()))
                .collect(Collectors.toList()));
            var amount=matching.stream().map(c -> CategorySplit.rupees(c.remainingUnpaidPaise())).reduce(BigDecimal.ZERO,BigDecimal::add);
            resolved.add(new Account(account.key(), account.title(), account.balance(), amount,matching));
        }
        return new Prepared(Collections.unmodifiableList(resolved), Collections.unmodifiableList(rows), reserve, due, unassigned);
    }
    static Projection project(Prepared plan, Account account, BigDecimal payment) {
        var after = account.balance().subtract(payment);
        // Include unassigned reserves conservatively; known obligations on another account are not deducted here.
        var left = after.subtract(account.reserved());
        return new Projection(after, left, left.signum() < 0);
    }
}
