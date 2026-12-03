package app.smsworkbench;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.zip.CRC32;

/** Compact CRC-verified binary codec for persistent CommitmentsSnapshot widget & Deductions cache. */
final class CommitmentsSnapshotCodec {
    private static final int MAGIC = 0x53434D31; // "SCM1"
    private static final int SCHEMA_VERSION = 1;

    private CommitmentsSnapshotCodec() {}

    record PersistedEnvelope(
        long dataRevision,
        long inboxRevision,
        String cardPrefsSig,
        CommitmentModels.CommitmentsSnapshot snapshot
    ) {}

    static byte[] encode(PersistedEnvelope env) throws IOException {
        Objects.requireNonNull(env, "env");
        Objects.requireNonNull(env.snapshot(), "snapshot");

        var payloadOut = new ByteArrayOutputStream(2048);
        try (var p = new DataOutputStream(payloadOut)) {
            p.writeLong(env.dataRevision());
            p.writeLong(env.inboxRevision());
            writeStr(p, env.cardPrefsSig());

            var s = env.snapshot();
            writeStr(p, s.period().toString());
            writeStr(p, s.reservationPeriodLabel());
            p.writeBoolean(s.hasBankBalance());
            writeStr(p, s.overallBalanceKind().name());
            p.writeLong(s.bankBalancePaise());
            p.writeLong(s.emiLoanPaise());
            p.writeLong(s.cardOutstandingPaise());
            p.writeLong(s.utilitiesPaise());
            p.writeLong(s.subscriptionsPaise());
            p.writeLong(s.totalCommitmentsPaise());
            p.writeLong(s.availablePaise());
            p.writeBoolean(s.shortfall());
            p.writeBoolean(s.staleData());
            writeStr(p, s.warningMessage());
            p.writeLong(s.updatedAtMs());

            p.writeInt(s.bankAccounts().size());
            for (var a : s.bankAccounts()) {
                writeStr(p, a.accountKey());
                writeStr(p, a.label());
                p.writeLong(a.amountPaise());
                writeStr(p, a.sourceKind().name());
                p.writeInt(a.postSnapshotMovements());
                p.writeLong(a.asOfMs());
                writeStr(p, a.sourceDetail());
            }

            p.writeInt(s.cards().size());
            for (var c : s.cards()) {
                writeStr(p, c.cardId());
                writeStr(p, c.label());
                p.writeLong(c.totalLiabilityPaise());
                p.writeLong(c.statementPaise());
                p.writeLong(c.reportedOutstandingPaise());
                p.writeLong(c.postSnapshotChargesPaise());
                p.writeLong(c.postSnapshotRepaymentsPaise());
                p.writeLong(c.postSnapshotRefundsPaise());
                writeStr(p, c.sourceKind().name());
                p.writeLong(c.asOfMs());
                writeStr(p, c.reason());
            }

            p.writeInt(s.commitments().size());
            for (var r : s.commitments()) {
                writeStr(p, r.id());
                writeStr(p, r.category().name());
                writeStr(p, r.title());
                writeStr(p, r.merchantKey());
                p.writeLong(r.amountPaise());
                writeStr(p, r.dueDate() == null ? "" : r.dueDate().toString());
                writeStr(p, r.accountHint());
                writeStr(p, r.sourceRef());
                writeStr(p, r.recurrence().name());
                writeStr(p, r.status().name());
                p.writeInt(r.linkedPaymentIds().size());
                for (String fp : r.linkedPaymentIds()) writeStr(p, fp);
                p.writeLong(r.paidPaise());
                p.writeLong(r.remainingUnpaidPaise());
                p.writeBoolean(r.estimated());
                p.writeBoolean(r.cardFinanced());
                p.writeBoolean(r.overdue());
                p.writeBoolean(r.includedInTotal());
                writeStr(p, r.reason());
                p.writeInt(r.uncertainMatchIds().size());
                for (String uid : r.uncertainMatchIds()) writeStr(p, uid);
            }

            p.writeInt(s.excludedItems().size());
            for (var e : s.excludedItems()) {
                writeStr(p, e.id());
                writeStr(p, e.title());
                p.writeLong(e.amountPaise());
                writeStr(p, e.categoryLabel());
                writeStr(p, e.reason());
                writeStr(p, e.paymentRef());
            }

            p.writeInt(s.uncertainMatches().size());
            for (var entry : s.uncertainMatches().entrySet()) {
                writeStr(p, entry.getKey());
                p.writeInt(entry.getValue().size());
                for (var cp : entry.getValue()) {
                    writeStr(p, cp.fingerprint());
                    writeStr(p, cp.label());
                    p.writeLong(cp.amountPaise());
                    writeStr(p, cp.date() == null ? "" : cp.date().toString());
                    writeStr(p, cp.methodLabel());
                    p.writeBoolean(cp.cardFinanced());
                    p.writeBoolean(cp.transferLike());
                    p.writeDouble(cp.confidence());
                    writeStr(p, cp.note());
                }
            }

            var sal = s.salaryEstimate();
            p.writeBoolean(sal != null && sal.detected());
            p.writeInt(sal == null ? 0 : sal.typicalDay());
            p.writeLong(sal == null ? 0L : sal.medianMonthlyPaise());
            p.writeInt(sal == null ? 0 : sal.matchedCredits());
        }

        byte[] payload = payloadOut.toByteArray();
        var frameOut = new ByteArrayOutputStream(payload.length + 20);
        try (var out = new DataOutputStream(frameOut)) {
            out.writeInt(MAGIC);
            out.writeInt(SCHEMA_VERSION);
            out.writeLong(crc32(payload));
            out.writeInt(payload.length);
            out.write(payload);
        }
        return frameOut.toByteArray();
    }

    static PersistedEnvelope decode(byte[] raw) throws IOException {
        if (raw == null || raw.length < 20) throw new IOException("Empty snapshot");
        try (var in = new DataInputStream(new ByteArrayInputStream(raw))) {
            int magic = in.readInt();
            int ver = in.readInt();
            if (magic != MAGIC || ver != SCHEMA_VERSION) throw new IOException("Incompatible snapshot");
            long expectedCrc = in.readLong();
            int len = in.readInt();
            if (len <= 0 || len > 16 * 1024 * 1024) throw new IOException("Invalid snapshot length");
            byte[] payload = new byte[len];
            in.readFully(payload);
            if (crc32(payload) != expectedCrc) throw new IOException("Corrupt snapshot checksum");

            var p = new DataInputStream(new ByteArrayInputStream(payload));
            long dataRev = p.readLong();
            long inboxRev = p.readLong();
            String cardPrefsSig = p.readUTF();

            YearMonth period = YearMonth.parse(p.readUTF());
            String resLabel = p.readUTF();
            boolean hasBank = p.readBoolean();
            var balKind = CommitmentModels.BalanceSourceKind.valueOf(p.readUTF());
            long bankPaise = p.readLong();
            long emiPaise = p.readLong();
            long cardPaise = p.readLong();
            long utilPaise = p.readLong();
            long subPaise = p.readLong();
            long totalCommPaise = p.readLong();
            long availPaise = p.readLong();
            boolean shortfall = p.readBoolean();
            boolean stale = p.readBoolean();
            String warn = p.readUTF();
            long updatedAt = p.readLong();

            int acCount = p.readInt();
            var accounts = new ArrayList<CommitmentModels.BankAccountBalance>(acCount);
            for (int i = 0; i < acCount; i++) {
                accounts.add(new CommitmentModels.BankAccountBalance(
                    p.readUTF(), p.readUTF(), p.readLong(),
                    CommitmentModels.BalanceSourceKind.valueOf(p.readUTF()),
                    p.readInt(), p.readLong(), p.readUTF()
                ));
            }

            int cardCount = p.readInt();
            var cards = new ArrayList<CommitmentModels.CardLiability>(cardCount);
            for (int i = 0; i < cardCount; i++) {
                cards.add(new CommitmentModels.CardLiability(
                    p.readUTF(), p.readUTF(), p.readLong(), p.readLong(), p.readLong(),
                    p.readLong(), p.readLong(), p.readLong(),
                    CommitmentModels.BalanceSourceKind.valueOf(p.readUTF()),
                    p.readLong(), p.readUTF()
                ));
            }

            int recCount = p.readInt();
            var records = new ArrayList<CommitmentModels.CommitmentRecord>(recCount);
            for (int i = 0; i < recCount; i++) {
                String id = p.readUTF();
                var cat = CommitmentModels.CommitmentCategory.valueOf(p.readUTF());
                String title = p.readUTF();
                String mKey = p.readUTF();
                long amt = p.readLong();
                String dueRaw = p.readUTF();
                LocalDate due = dueRaw.isEmpty() ? null : LocalDate.parse(dueRaw);
                String acct = p.readUTF();
                String src = p.readUTF();
                var rec = CommitmentModels.CommitmentRecurrence.valueOf(p.readUTF());
                var status = CommitmentModels.CommitmentStatus.valueOf(p.readUTF());
                int lCount = p.readInt();
                var linked = new ArrayList<String>(lCount);
                for (int j = 0; j < lCount; j++) linked.add(p.readUTF());
                long paid = p.readLong();
                long rem = p.readLong();
                boolean est = p.readBoolean();
                boolean cardFin = p.readBoolean();
                boolean overdue = p.readBoolean();
                boolean incl = p.readBoolean();
                String reason = p.readUTF();
                int uCount = p.readInt();
                var uIds = new ArrayList<String>(uCount);
                for (int j = 0; j < uCount; j++) uIds.add(p.readUTF());
                records.add(new CommitmentModels.CommitmentRecord(
                    id, cat, title, mKey, amt, due, acct, src, rec, status,
                    Collections.unmodifiableList(linked), paid, rem, est, cardFin,
                    overdue, incl, reason, Collections.unmodifiableList(uIds)
                ));
            }

            int exCount = p.readInt();
            var excluded = new ArrayList<CommitmentModels.ExcludedOrPaidItem>(exCount);
            for (int i = 0; i < exCount; i++) {
                excluded.add(new CommitmentModels.ExcludedOrPaidItem(
                    p.readUTF(), p.readUTF(), p.readLong(), p.readUTF(), p.readUTF(), p.readUTF()
                ));
            }

            int uMapSize = p.readInt();
            var uMap = new LinkedHashMap<String, List<CommitmentModels.CandidatePayment>>(uMapSize);
            for (int i = 0; i < uMapSize; i++) {
                String k = p.readUTF();
                int cCount = p.readInt();
                var candidates = new ArrayList<CommitmentModels.CandidatePayment>(cCount);
                for (int j = 0; j < cCount; j++) {
                    String fp = p.readUTF();
                    String lbl = p.readUTF();
                    long cAmt = p.readLong();
                    String cDateRaw = p.readUTF();
                    LocalDate cDate = cDateRaw.isEmpty() ? null : LocalDate.parse(cDateRaw);
                    candidates.add(new CommitmentModels.CandidatePayment(
                        fp, lbl, cAmt, cDate, p.readUTF(), p.readBoolean(),
                        p.readBoolean(), p.readDouble(), p.readUTF()
                    ));
                }
                uMap.put(k, Collections.unmodifiableList(candidates));
            }

            var sal = new CommitmentModels.SalaryEstimate(p.readBoolean(), p.readInt(), p.readLong(), p.readInt());
            var snapshot = new CommitmentModels.CommitmentsSnapshot(
                period, resLabel, hasBank, balKind, bankPaise, emiPaise, cardPaise, utilPaise, subPaise,
                totalCommPaise, availPaise, shortfall, stale, warn, updatedAt,
                Collections.unmodifiableList(accounts),
                Collections.unmodifiableList(cards),
                Collections.unmodifiableList(records),
                Collections.unmodifiableList(excluded),
                Collections.unmodifiableMap(uMap),
                sal
            );
            return new PersistedEnvelope(dataRev, inboxRev, cardPrefsSig, snapshot);
        }
    }

    private static void writeStr(DataOutputStream out, String value) throws IOException {
        out.writeUTF(value == null ? "" : value);
    }

    private static long crc32(byte[] data) {
        var crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }
}
