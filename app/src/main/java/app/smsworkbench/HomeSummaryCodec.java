package app.smsworkbench;

import java.io.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.zip.CRC32;

/**
 * Binary codec for the persisted Home summary stored in the {@code home_summary} Room table.
 * Preserves exact {@link BigDecimal} values (to the paise) and validates integrity via CRC32.
 */
final class HomeSummaryCodec {
    static final int SCHEMA_VERSION = 1;
    private static final int MAGIC = 0x534D5348; // "SMSH"

    record Summary(
        int schemaVersion,
        long dataRevision,
        long inboxRevision,
        int parserVersion,
        int rulesVersion,
        long computedAt,
        LocalDate planDate,
        int messageCount,
        int autoCategorizedCount,
        DailyLedger daily,
        FinanceAdjustments adjusted,
        Map<YearMonth, Map<String, BigDecimal>> totals,
        Map<YearMonth, MonthAnalytics> analytics,
        List<BankBalances.History> balances,
        List<CardAccounts.Account> cards,
        PaydayPlan.Today plan
    ) {}

    private HomeSummaryCodec() {}

    static long crc32(byte[] data) {
        var crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }

    static byte[] encode(Summary s) throws IOException {
        var bytes = new ByteArrayOutputStream(4096);
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(s.schemaVersion());
            out.writeLong(s.dataRevision());
            out.writeLong(s.inboxRevision());
            out.writeInt(s.parserVersion());
            out.writeInt(s.rulesVersion());
            out.writeLong(s.computedAt());
            out.writeLong(s.planDate().toEpochDay());
            out.writeInt(s.messageCount());
            out.writeInt(s.autoCategorizedCount());

            byte[] dailyBytes = s.daily().encode();
            out.writeInt(dailyBytes.length);
            out.write(dailyBytes);

            writeAdjustments(out, s.adjusted());

            // Monthly category totals
            out.writeInt(s.totals().size());
            for (var entry : s.totals().entrySet()) {
                out.writeUTF(entry.getKey().toString());
                out.writeInt(entry.getValue().size());
                for (var cat : entry.getValue().entrySet()) {
                    out.writeUTF(cat.getKey());
                    writeDecimal(out, cat.getValue());
                }
            }

            // MonthAnalytics per month
            out.writeInt(s.analytics().size());
            for (var entry : s.analytics().entrySet()) {
                out.writeUTF(entry.getKey().toString());
                var ma = entry.getValue();
                writeFlow(out, ma.total);
                for (int w = 0; w < 5; w++) writeFlow(out, ma.weeks[w]);
                out.writeInt(ma.messages);
                out.writeInt(ma.incomeCount);
                out.writeInt(ma.expenseCount);
                out.writeInt(ma.inboxCounts.size());
                for (var ic : ma.inboxCounts.entrySet()) {
                    out.writeUTF(ic.getKey());
                    out.writeInt(ic.getValue());
                }
                out.writeInt(ma.incomingSources.size());
                for (var is : ma.incomingSources.entrySet()) {
                    out.writeUTF(is.getKey());
                    writeDecimal(out, is.getValue());
                }
                out.writeInt(ma.expenseByDay.size());
                for (var ed : ma.expenseByDay.entrySet()) {
                    out.writeInt(ed.getKey());
                    writeDecimal(out, ed.getValue());
                }
                out.writeInt(ma.activeDays.size());
                for (int d : ma.activeDays) out.writeInt(d);
            }

            // BankBalances.History
            out.writeInt(s.balances().size());
            for (var h : s.balances()) {
                writeSnapshot(out, h.latest());
                out.writeInt(h.points().size());
                for (var p : h.points()) {
                    out.writeLong(p.day().toEpochDay());
                    writeSnapshot(out, p.snapshot());
                }
                writeDecimal(out, h.estimate().amount());
                out.writeInt(h.estimate().movements());
                out.writeLong(h.estimate().updated());
            }

            // CardAccounts.Account
            out.writeInt(s.cards().size());
            for (var c : s.cards()) {
                out.writeUTF(c.id().issuer());
                out.writeUTF(c.id().lastFour());
                out.writeBoolean(c.credit());
                writeCardBalance(out, c.available());
                writeCardBalance(out, c.outstanding());
                writeCardBalance(out, c.statement());
                out.writeInt(c.spending().size());
                for (var sp : c.spending().entrySet()) {
                    out.writeUTF(sp.getKey().toString());
                    writeDecimal(out, sp.getValue());
                }
                out.writeInt(c.daily().size());
                for (var dl : c.daily().entrySet()) {
                    out.writeLong(dl.getKey().toEpochDay());
                    writeDecimal(out, dl.getValue());
                }
                writeChargeList(out, c.recent());
                writeChargeList(out, c.payments());
                writeChargeList(out, c.events());
                writeOptMessage(out, c.issuedNotice());
            }

            // PaydayPlan.Today
            out.writeBoolean(s.plan() != null);
            if (s.plan() != null) {
                writeDecimal(out, s.plan().dayBudget());
                writeDecimal(out, s.plan().left());
                writeDecimal(out, s.plan().spent());
                out.writeLong(s.plan().days());
                out.writeUTF(s.plan().invitation());
            }
        }
        return bytes.toByteArray();
    }

    static Summary decode(byte[] raw) throws IOException {
        if (raw == null || raw.length < 16) throw new IOException("Empty summary payload.");
        try (var in = new DataInputStream(new ByteArrayInputStream(raw))) {
            if (in.readInt() != MAGIC) throw new IOException("Invalid summary magic.");
            int schema = in.readInt();
            if (schema != SCHEMA_VERSION) throw new IOException("Unsupported summary schema: " + schema);
            long dataRev = in.readLong();
            long inboxRev = in.readLong();
            int parserVer = in.readInt();
            int rulesVer = in.readInt();
            long computedAt = in.readLong();
            LocalDate planDate = LocalDate.ofEpochDay(in.readLong());
            int msgCount = in.readInt();
            int autoCount = in.readInt();

            int dailyLen = in.readInt();
            if (dailyLen < 0 || dailyLen > 16 * 1024 * 1024) throw new IOException("Invalid daily length.");
            byte[] dailyBytes = new byte[dailyLen];
            in.readFully(dailyBytes);
            DailyLedger daily = DailyLedger.decode(dailyBytes);

            FinanceAdjustments adjusted = readAdjustments(in);

            int totalsCount = in.readInt();
            Map<YearMonth, Map<String, BigDecimal>> totals = new TreeMap<>();
            for (int i = 0; i < totalsCount; i++) {
                YearMonth ym = YearMonth.parse(in.readUTF());
                int catCount = in.readInt();
                var map = new HashMap<String, BigDecimal>(catCount * 2 + 1);
                for (int j = 0; j < catCount; j++) {
                    map.put(in.readUTF(), readDecimal(in));
                }
                totals.put(ym, map);
            }

            int analyticsCount = in.readInt();
            Map<YearMonth, MonthAnalytics> analytics = new TreeMap<>();
            for (int i = 0; i < analyticsCount; i++) {
                YearMonth ym = YearMonth.parse(in.readUTF());
                var ma = new MonthAnalytics();
                readFlow(in, ma.total);
                for (int w = 0; w < 5; w++) readFlow(in, ma.weeks[w]);
                ma.messages = in.readInt();
                ma.incomeCount = in.readInt();
                ma.expenseCount = in.readInt();
                int icCount = in.readInt();
                for (int j = 0; j < icCount; j++) ma.inboxCounts.put(in.readUTF(), in.readInt());
                int isCount = in.readInt();
                for (int j = 0; j < isCount; j++) ma.incomingSources.put(in.readUTF(), readDecimal(in));
                int edCount = in.readInt();
                for (int j = 0; j < edCount; j++) ma.expenseByDay.put(in.readInt(), readDecimal(in));
                int adCount = in.readInt();
                for (int j = 0; j < adCount; j++) ma.activeDays.add(in.readInt());
                analytics.put(ym, ma);
            }

            int balCount = in.readInt();
            var balances = new ArrayList<BankBalances.History>(balCount);
            for (int i = 0; i < balCount; i++) {
                var latest = readSnapshot(in);
                int ptCount = in.readInt();
                var pts = new ArrayList<BankBalances.Point>(ptCount);
                for (int j = 0; j < ptCount; j++) {
                    LocalDate day = LocalDate.ofEpochDay(in.readLong());
                    pts.add(new BankBalances.Point(day, readSnapshot(in)));
                }
                var est = new BankBalances.Estimate(readDecimal(in), in.readInt(), in.readLong());
                balances.add(new BankBalances.History(latest, pts, est));
            }

            int cardCount = in.readInt();
            var cards = new ArrayList<CardAccounts.Account>(cardCount);
            for (int i = 0; i < cardCount; i++) {
                var id = new CardAccounts.Id(in.readUTF(), in.readUTF());
                boolean credit = in.readBoolean();
                var avail = readCardBalance(in);
                var outst = readCardBalance(in);
                var stmt = readCardBalance(in);
                int spCount = in.readInt();
                var spending = new TreeMap<YearMonth, BigDecimal>();
                for (int j = 0; j < spCount; j++) spending.put(YearMonth.parse(in.readUTF()), readDecimal(in));
                int dlCount = in.readInt();
                var dailyMap = new TreeMap<LocalDate, BigDecimal>();
                for (int j = 0; j < dlCount; j++) dailyMap.put(LocalDate.ofEpochDay(in.readLong()), readDecimal(in));
                var recent = readChargeList(in);
                var payments = readChargeList(in);
                var events = readChargeList(in);
                var notice = readOptMessage(in);
                cards.add(new CardAccounts.Account(id, credit, avail, outst, stmt, spending, dailyMap, recent, payments, events, notice));
            }

            PaydayPlan.Today plan = null;
            if (in.readBoolean()) {
                plan = new PaydayPlan.Today(readDecimal(in), readDecimal(in), readDecimal(in), in.readLong(), in.readUTF());
            }

            return new Summary(schema, dataRev, inboxRev, parserVer, rulesVer, computedAt, planDate,
                msgCount, autoCount, daily, adjusted, totals, analytics, balances, cards, plan);
        }
    }

    private static void writeAdjustments(DataOutputStream out, FinanceAdjustments adj) throws IOException {
        out.writeInt(adj.duplicates().size());
        for (String s : adj.duplicates()) out.writeUTF(s);
        out.writeInt(adj.refunds().size());
        for (var e : adj.refunds().entrySet()) {
            out.writeUTF(e.getKey());
            out.writeLong(e.getValue());
        }
        out.writeInt(adj.repayments().size());
        for (String s : adj.repayments()) out.writeUTF(s);
        out.writeInt(adj.paymentMethods().size());
        for (var e : adj.paymentMethods().entrySet()) {
            out.writeUTF(e.getKey());
            out.writeUTF(e.getValue().name());
        }
    }

    private static FinanceAdjustments readAdjustments(DataInputStream in) throws IOException {
        int dupCount = in.readInt();
        var dups = new HashSet<String>(dupCount * 2 + 1);
        for (int i = 0; i < dupCount; i++) dups.add(in.readUTF());
        int refCount = in.readInt();
        var refs = new HashMap<String, Long>(refCount * 2 + 1);
        for (int i = 0; i < refCount; i++) refs.put(in.readUTF(), in.readLong());
        int repCount = in.readInt();
        var reps = new HashSet<String>(repCount * 2 + 1);
        for (int i = 0; i < repCount; i++) reps.add(in.readUTF());
        int pmCount = in.readInt();
        var pms = new HashMap<String, Trip.Method>(pmCount * 2 + 1);
        for (int i = 0; i < pmCount; i++) pms.put(in.readUTF(), Trip.Method.valueOf(in.readUTF()));
        return new FinanceAdjustments(dups, refs, reps, pms);
    }

    private static void writeDecimal(DataOutputStream out, BigDecimal d) throws IOException {
        out.writeBoolean(d != null);
        if (d != null) out.writeUTF(d.toPlainString());
    }

    private static BigDecimal readDecimal(DataInputStream in) throws IOException {
        return in.readBoolean() ? new BigDecimal(in.readUTF()) : null;
    }

    private static void writeFlow(DataOutputStream out, MonthAnalytics.Flow f) throws IOException {
        writeDecimal(out, f.bankIn);
        writeDecimal(out, f.bankOut);
        writeDecimal(out, f.incoming);
        writeDecimal(out, f.income);
        writeDecimal(out, f.repayments);
        writeDecimal(out, f.expenses);
    }

    private static void readFlow(DataInputStream in, MonthAnalytics.Flow f) throws IOException {
        f.bankIn = readDecimal(in);
        f.bankOut = readDecimal(in);
        f.incoming = readDecimal(in);
        f.income = readDecimal(in);
        f.repayments = readDecimal(in);
        f.expenses = readDecimal(in);
    }

    private static void writeSnapshot(DataOutputStream out, BankBalances.Snapshot s) throws IOException {
        out.writeBoolean(s != null);
        if (s == null) return;
        out.writeUTF(s.bank());
        out.writeUTF(s.account());
        writeDecimal(out, s.amount());
        out.writeLong(s.received());
        // Keep the existing eight-byte field. Long.MIN_VALUE is outside the LocalDate range.
        out.writeLong(s.asOf() == null ? Long.MIN_VALUE : s.asOf().toEpochDay());
        out.writeBoolean(s.dailyReport());
        out.writeLong(s.effectiveAt());
    }

    private static BankBalances.Snapshot readSnapshot(DataInputStream in) throws IOException {
        if (!in.readBoolean()) return null;
        String bank = in.readUTF();
        String account = in.readUTF();
        BigDecimal amount = readDecimal(in);
        long received = in.readLong();
        long day = in.readLong();
        LocalDate asOf = day == Long.MIN_VALUE ? null : LocalDate.ofEpochDay(day);
        return new BankBalances.Snapshot(bank, account, amount, received, asOf, in.readBoolean(), in.readLong());
    }

    private static void writeCardBalance(DataOutputStream out, CardAccounts.Balance b) throws IOException {
        out.writeBoolean(b != null);
        if (b == null) return;
        writeDecimal(out, b.amount());
        writeOptMessage(out, b.source());
    }

    private static CardAccounts.Balance readCardBalance(DataInputStream in) throws IOException {
        if (!in.readBoolean()) return null;
        return new CardAccounts.Balance(readDecimal(in), readOptMessage(in));
    }

    private static void writeChargeList(DataOutputStream out, List<CardAccounts.Charge> list) throws IOException {
        out.writeInt(list.size());
        for (var c : list) {
            writeOptMessage(out, c.message());
            writeDecimal(out, c.amount());
        }
    }

    private static List<CardAccounts.Charge> readChargeList(DataInputStream in) throws IOException {
        int n = in.readInt();
        var out = new ArrayList<CardAccounts.Charge>(n);
        for (int i = 0; i < n; i++) out.add(new CardAccounts.Charge(readOptMessage(in), readDecimal(in)));
        return out;
    }

    private static void writeOptMessage(DataOutputStream out, Ledger.Message m) throws IOException {
        out.writeBoolean(m != null);
        if (m == null) return;
        out.writeUTF(m.sender);
        out.writeUTF(m.body);
        out.writeLong(m.date);
        out.writeInt(m.type);
        out.writeBoolean(m.starred);
        out.writeBoolean(m.categoryOverride != null);
        if (m.categoryOverride != null) out.writeUTF(m.categoryOverride);
    }

    private static Ledger.Message readOptMessage(DataInputStream in) throws IOException {
        if (!in.readBoolean()) return null;
        String sender = in.readUTF();
        String body = in.readUTF();
        long date = in.readLong();
        int type = in.readInt();
        boolean starred = in.readBoolean();
        String override = in.readBoolean() ? in.readUTF() : null;
        return new Ledger.Message(sender, body, date, type, starred, override);
    }
}
