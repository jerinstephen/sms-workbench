package app.smsworkbench;

import java.io.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

record TripExtras(Mode mode, Map<String, Long> weights, Set<String> equal, Map<String, Receipt> receipts,
                  Map<String, Exchange> exchanges, Map<String, String> categories, boolean findSms) {
    TripExtras(Mode mode, Map<String,Long> weights, Set<String> equal, Map<String,Receipt> receipts,
            Map<String,Exchange> exchanges, Map<String,String> categories) {
        this(mode,weights,equal,receipts,exchanges,categories,true);
    }
    enum Mode { EQUAL, WEIGHT, PERCENT }
    static final int ATTACHMENT_LIMIT = 2 * 1024 * 1024;
    static final TripExtras EMPTY = new TripExtras(Mode.EQUAL, Collections.emptyMap(), Collections.emptySet(),
        Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());

    record Line(String description, long paise, List<String> participants, boolean proRata) {
        Line(String description, long paise) { this(description, paise, Collections.emptyList(), false); }
        Line {
            participants = Collections.unmodifiableList(new ArrayList<>(participants));
            if (new HashSet<>(participants).size() != participants.size()) throw new IllegalArgumentException("Choose each traveler once.");
            description = Trip.cleanName(description);
            if (description.isEmpty() || description.length() > 120 || paise <= 0) {
                throw new IllegalArgumentException("Enter an item name and positive amount.");
            }
        }
    }
    record Receipt(byte[] image, List<Line> lines) {
        Receipt {
            if (image.length > ATTACHMENT_LIMIT || lines.size() > 200) throw new IllegalArgumentException("Receipt is too large.");
            image = image.clone();
            lines = Collections.unmodifiableList(new ArrayList<>(lines));
        }
    }
    record Exchange(String currency, long minor, BigDecimal inrPerUnit, LocalDate date) {
        Exchange {
            currency = currency.toUpperCase(Locale.ROOT);
            if (!currency.matches("[A-Z]{3}") || "INR".equals(currency) || minor <= 0
                    || inrPerUnit.signum() <= 0 || inrPerUnit.scale() > 8 || inrPerUnit.precision() > 18 || date == null) {
                throw new IllegalArgumentException("Enter a currency, positive exchange rate and rate date.");
            }
            fraction(currency);
        }
        static int fraction(String currency) {
            int fraction = Currency.getInstance(currency).getDefaultFractionDigits();
            if (fraction < 0 || fraction > 6) throw new IllegalArgumentException("Unsupported currency.");
            return fraction;
        }
        static Exchange create(String code, BigDecimal amount, BigDecimal rate, LocalDate date) {
            return new Exchange(code, amount.movePointRight(fraction(code)).longValueExact(), rate, date);
        }
        BigDecimal original() { return BigDecimal.valueOf(minor, fraction(currency)); }
        long paise() { return CategorySplit.paise(original().multiply(inrPerUnit).setScale(2, RoundingMode.HALF_UP)); }
        String label() { return currency + " " + original().toPlainString() + " · INR rate " + inrPerUnit.toPlainString() + " · " + date; }
    }

    TripExtras {
        weights = Collections.unmodifiableMap(new LinkedHashMap<>(weights));
        equal = Collections.unmodifiableSet(new LinkedHashSet<>(equal));
        receipts = Collections.unmodifiableMap(new LinkedHashMap<>(receipts));
        exchanges = Collections.unmodifiableMap(new LinkedHashMap<>(exchanges));
        categories = Collections.unmodifiableMap(new LinkedHashMap<>(categories));
        long total = 0;
        for (long weight : weights.values()) {
            if (weight < 0) throw new IllegalArgumentException("Shares cannot be negative.");
            total = Math.addExact(total, weight);
        }
        if (mode != Mode.EQUAL && total <= 0 || mode == Mode.PERCENT && total != 10_000L) {
            throw new IllegalArgumentException("Percent defaults must add to 100%. Weights need a positive total.");
        }
    }

    long[] weights(String expense, List<String> participants) {
        var result = new long[participants.size()];
        if (mode == Mode.EQUAL || equal.contains(expense)) Arrays.fill(result, 1);
        else {
            boolean included = false;
            for (int i = 0; i < result.length; i++) {
                result[i] = weights.getOrDefault(participants.get(i), 0L);
                included |= result[i] > 0;
            }
            if (!included) Arrays.fill(result, 1);
        }
        return result;
    }

    TripExtras matching(boolean enabled) { return new TripExtras(mode,weights,equal,receipts,exchanges,categories,enabled); }
    TripExtras defaults(Mode mode, Map<String, Long> weights) { return new TripExtras(mode, weights, equal, receipts, exchanges, categories, findSms); }
    TripExtras equal(String id, boolean value) {
        var next = new LinkedHashSet<>(equal);
        if (value) next.add(id); else next.remove(id);
        return new TripExtras(mode, weights, next, receipts, exchanges, categories, findSms);
    }
    TripExtras receipt(String id, Receipt value) {
        var next = new LinkedHashMap<>(receipts);
        if (value == null || value.image().length == 0 && value.lines().isEmpty()) next.remove(id);
        else next.put(id, value);
        return new TripExtras(mode, weights, equal, next, exchanges, categories, findSms);
    }
    TripExtras exchange(String id, Exchange value) {
        var next = new LinkedHashMap<>(exchanges);
        if (value == null) next.remove(id); else next.put(id, value);
        return new TripExtras(mode, weights, equal, receipts, next, categories, findSms);
    }

    private static boolean validCategory(String value) {
        return value != null && !value.isEmpty() && value.length() <= 40 && value.equals(Trip.cleanName(value));
    }

    TripExtras category(String id, String value) {
        var next = new LinkedHashMap<>(categories);
        if (value == null) next.remove(id);
        else if (validCategory(value)) next.put(id, value);
        else throw new IllegalArgumentException("Choose an expense category.");
        return new TripExtras(mode, weights, equal, receipts, exchanges, next, findSms);
    }

    void write(DataOutputStream out) throws IOException {
        out.writeByte(mode.ordinal());
        out.writeInt(weights.size());
        for (var e : weights.entrySet()) { out.writeUTF(e.getKey()); out.writeLong(e.getValue()); }
        out.writeInt(equal.size());
        for (String id : equal) out.writeUTF(id);
        out.writeInt(receipts.size());
        for (var e : receipts.entrySet()) {
            out.writeUTF(e.getKey());
            out.writeInt(e.getValue().image().length);
            out.write(e.getValue().image());
            out.writeInt(e.getValue().lines().size());
            for (var line : e.getValue().lines()) {
                out.writeUTF(line.description()); out.writeLong(line.paise());
                out.writeBoolean(line.proRata()); out.writeInt(line.participants().size());
                for (String person : line.participants()) out.writeUTF(person);
            }
            if (out.size() > Vault.LIMIT - 48) throw new IOException("Receipts exceed the backup size limit.");
        }
        out.writeInt(exchanges.size());
        for (var e : exchanges.entrySet()) {
            var r = e.getValue();
            out.writeUTF(e.getKey());
            out.writeUTF(r.currency());
            out.writeLong(r.minor());
            out.writeUTF(r.inrPerUnit().toPlainString());
            out.writeLong(r.date().toEpochDay());
        }
        if (categories.size() > Archive.MAX_MESSAGES) throw new IOException("Too many trip categories.");
        out.writeInt(categories.size());
        for (var item : categories.entrySet()) {
            out.writeUTF(item.getKey());
            out.writeUTF(item.getValue());
        }
        out.writeBoolean(findSms);
    }

    static TripExtras read(DataInputStream in, boolean hasCategories) throws IOException { return read(in,hasCategories,false); }
    static TripExtras read(DataInputStream in, boolean hasCategories, boolean hasAssignments) throws IOException {
        int mode = in.readUnsignedByte();
        if (mode >= Mode.values().length) throw new IOException("Invalid share defaults.");
        var weights = new LinkedHashMap<String, Long>();
        for (int n = count(in, Trip.MAX_TRAVELERS); n > 0; n--) weights.put(in.readUTF(), in.readLong());
        var equal = new LinkedHashSet<String>();
        for (int n = count(in, Archive.MAX_MESSAGES); n > 0; n--) equal.add(in.readUTF());
        var receipts = new LinkedHashMap<String, Receipt>();
        for (int n = count(in, Archive.MAX_MESSAGES); n > 0; n--) {
            String id = in.readUTF();
            byte[] image = new byte[count(in, ATTACHMENT_LIMIT)];
            in.readFully(image);
            var lines = new ArrayList<Line>();
            for (int rows = count(in, 200); rows > 0; rows--) {
                String description=in.readUTF(); long paise=in.readLong();
                boolean proRata=hasAssignments && in.readBoolean();
                var participants=new ArrayList<String>();
                if(hasAssignments) for(int people=count(in,Trip.MAX_TRAVELERS);people>0;people--) participants.add(in.readUTF());
                lines.add(new Line(description,paise,participants,proRata));
            }
            receipts.put(id, new Receipt(image, lines));
        }
        var exchange = new LinkedHashMap<String, Exchange>();
        for (int n = count(in, Archive.MAX_MESSAGES); n > 0; n--) {
            exchange.put(in.readUTF(), new Exchange(in.readUTF(), in.readLong(), new BigDecimal(in.readUTF()), LocalDate.ofEpochDay(in.readLong())));
        }
        var categories = new LinkedHashMap<String, String>();
        if (hasCategories) {
            for (int n = count(in, Archive.MAX_MESSAGES); n > 0; n--) {
                String key = in.readUTF();
                String category = in.readUTF();
                if (!validCategory(category) || categories.put(key, category) != null) {
                    throw new IOException("Invalid expense category.");
                }
            }
        }
        boolean findSms=!hasAssignments || in.readBoolean();
        return new TripExtras(Mode.values()[mode], weights, equal, receipts, exchange, categories, findSms);
    }

    private static int count(DataInputStream in, int max) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) throw new IOException("Invalid trip attachment data.");
        return count;
    }
}
