package app.smsworkbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

final class Archive {
    static final int MAX_MESSAGES = 100_000;
    private static final int VERSION = 5;

    record State(List<Ledger.Message> messages, Set<String> deleted) {}

    static State merge(State previous, State incoming) throws IOException {
        Set<String> deleted = previous.deleted();
        if (!incoming.deleted().isEmpty()) {
            var combined = new HashSet<>(deleted);
            combined.addAll(incoming.deleted());
            deleted = combined;
        }
        var retained = incoming.deleted().isEmpty() ? previous.messages() : excludeDeleted(previous.messages(), deleted);
        var messages = merge(retained, incoming.messages(), deleted);
        PeopleSplit.validateLinks(messages);
        return new State(messages, deleted);
    }

    static List<Ledger.Message> merge(List<Ledger.Message> previous, List<Ledger.Message> incoming,
            Set<String> deleted) throws IOException {
        if (deleted.isEmpty()) return merge(previous, incoming);
        return merge(previous, excludeDeleted(incoming, deleted));
    }

    static List<Ledger.Message> excludeDeleted(List<Ledger.Message> messages, Set<String> deleted) {
        var retained = new ArrayList<Ledger.Message>();
        for (var message : messages) {
            if (!deleted.contains(CategoryReview.fingerprint(message))) retained.add(message);
        }
        return retained;
    }

    static List<Ledger.Message> merge(List<Ledger.Message> previous, List<Ledger.Message> incoming)
            throws IOException {
        var unique = new LinkedHashMap<List<Object>, Ledger.Message>();
        for (var message : previous) add(unique, message);
        for (var message : incoming) add(unique, message);
        var result = new ArrayList<>(unique.values());
        result.sort(Comparator.comparingLong((Ledger.Message message) -> message.date).reversed());
        return result;
    }

    private static void add(LinkedHashMap<List<Object>, Ledger.Message> unique, Ledger.Message message)
            throws IOException {
        List<Object> key = java.util.Arrays.asList(message.sender, message.body, message.date, message.type);
        var existing = unique.get(key);
        if (existing == null) {
            unique.put(key, message);
        } else {
            boolean starred = existing.starred || message.starred;
            String category = existing.categoryOverride != null ? existing.categoryOverride : message.categoryOverride;
            var split = existing.split != null ? existing.split : message.split;
            var people = existing.people != null ? existing.people : message.people;
            if ((existing.hasSplit() || existing.hasPeople()) && Ledger.EXCLUDED.equals(category)) {
                category = existing.categoryOverride;
            }
            if (Ledger.EXCLUDED.equals(category)) {
                split = existing.split;
                people = existing.people;
            }
            if (starred != existing.starred || !java.util.Objects.equals(category, existing.categoryOverride)
                    || split != existing.split || people != existing.people) {
                unique.put(key, new Ledger.Message(existing.sender, existing.body, existing.date, existing.type,
                    starred, category, split, people));
            }
        }
        if (unique.size() > MAX_MESSAGES) throw new IOException("Too many messages.");
    }

    static byte[] encode(List<Ledger.Message> messages) throws IOException {
        return encode(new State(messages, java.util.Collections.emptySet()));
    }

    static byte[] encode(State state) throws IOException {
        PeopleSplit.validateLinks(state.messages());
        return encodeRows(state);
    }

    static byte[] encodeRows(State state) throws IOException {
        var messages = state.messages();
        if (messages.size() > MAX_MESSAGES || state.deleted().size() > MAX_MESSAGES) {
            throw new IOException("Too many archive entries.");
        }
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeInt(VERSION);
            output.writeInt(messages.size());
            for (var item : messages) {
                writeText(output, item.sender);
                writeText(output, item.body);
                output.writeLong(item.date);
                output.writeInt(item.type);
                output.writeBoolean(item.starred);
                output.writeUTF(item.categoryOverride == null ? "" : item.categoryOverride);
                output.writeByte(item.split == null ? -1 : item.split.size());
                if (item.split != null) {
                    for (var part : item.split) {
                        output.writeUTF(part.category());
                        output.writeLong(part.paise());
                    }
                }
                writePeople(output, item.people);
                if (bytes.size() > Vault.LIMIT - 48) throw new IOException("Archive exceeds the size limit.");
            }
            output.writeInt(state.deleted().size());
            for (String key : state.deleted()) {
                output.writeUTF(key);
                if (bytes.size() > Vault.LIMIT - 48) throw new IOException("Archive exceeds the size limit.");
            }
            if (bytes.size() > Vault.LIMIT - 48) throw new IOException("Archive exceeds the size limit.");
        }
        return bytes.toByteArray();
    }

    static List<Ledger.Message> decode(byte[] bytes) throws IOException {
        return decodeState(bytes).messages();
    }

    static State decodeState(byte[] bytes) throws IOException {
        var state = decodeRows(bytes);
        PeopleSplit.validateLinks(state.messages());
        return state;
    }

    static State decodeRows(byte[] bytes) throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = input.readInt();
            if (version < 1 || version > VERSION) throw new IOException("Unsupported archive version.");
            int size = input.readInt();
            if (size < 0 || size > MAX_MESSAGES) throw new IOException("Invalid message count.");
            var messages = new ArrayList<Ledger.Message>(size);
            for (int index = 0; index < size; index++) {
                String sender = readText(input);
                String body = readText(input);
                long date = input.readLong();
                int type = input.readInt();
                boolean starred = input.readBoolean();
                String category = version == 1 ? "" : input.readUTF();
                if (category.isEmpty()) category = null;
                if (!Ledger.validOverride(category)) throw new IOException("Unknown spending category in backup.");
                List<CategorySplit.Part> split = null;
                if (version >= 4) {
                    int parts = input.readByte();
                    if (parts < -1 || parts > 127) throw new IOException("Invalid split size.");
                    if (parts >= 0) {
                        split = new ArrayList<>(parts);
                        for (int part = 0; part < parts; part++) {
                            split.add(new CategorySplit.Part(input.readUTF(), input.readLong()));
                        }
                    }
                }
                try {
                    var people = version >= 5 ? readPeople(input) : null;
                    messages.add(new Ledger.Message(sender, body, date, type, starred, category, split, people));
                } catch (IllegalArgumentException | ArithmeticException error) {
                    throw new IOException("Invalid expense split.", error);
                }
            }
            var deleted = new HashSet<String>();
            if (version >= 3) {
                int count = input.readInt();
                if (count < 0 || count > MAX_MESSAGES) throw new IOException("Invalid deleted message count.");
                var pattern = java.util.regex.Pattern.compile("[a-f0-9]{64}");
                for (int index = 0; index < count; index++) {
                    String key = input.readUTF();
                    if (!pattern.matcher(key).matches()) throw new IOException("Invalid deleted message entry.");
                    deleted.add(key);
                }
            }
            if (input.read() != -1) throw new IOException("Unexpected data in the archive.");
            return new State(messages, deleted);
        }
    }

    private static void writePeople(DataOutputStream output, PeopleSplit.Plan plan) throws IOException {
        output.writeByte(plan == null ? -1 : plan.shares().size());
        if (plan == null) return;
        for (var share : plan.shares()) {
            output.writeUTF(share.name());
            output.writeLong(share.paise());
        }
        output.writeShort(plan.repayments().size());
        for (var repayment : plan.repayments()) {
            output.writeUTF(repayment.person());
            output.writeLong(repayment.paise());
            output.writeLong(repayment.date());
            output.writeUTF(repayment.smsKey() == null ? "" : repayment.smsKey());
        }
    }

    private static PeopleSplit.Plan readPeople(DataInputStream input) throws IOException {
        int size = input.readByte();
        if (size == -1) return null;
        if (size < 0 || size > PeopleSplit.MAX_PEOPLE) throw new IOException("Invalid people split size.");
        var shares = new ArrayList<PeopleSplit.Share>(size);
        for (int i = 0; i < size; i++) shares.add(new PeopleSplit.Share(input.readUTF(), input.readLong()));
        int count = input.readUnsignedShort();
        if (count > PeopleSplit.MAX_PAYMENTS) throw new IOException("Too many repayments on one expense.");
        var repayments = new ArrayList<PeopleSplit.Repayment>(count);
        for (int i = 0; i < count; i++) {
            String person = input.readUTF();
            long amount = input.readLong();
            long date = input.readLong();
            String smsKey = input.readUTF();
            repayments.add(new PeopleSplit.Repayment(person, amount, date, smsKey.isEmpty() ? null : smsKey));
        }
        return new PeopleSplit.Plan(shares, repayments);
    }

    static byte[] readBounded(InputStream input) throws IOException {
        if (input == null) throw new IOException("Could not open the file.");
        var bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int size;
        while ((size = input.read(buffer)) != -1) {
            if (size > Vault.LIMIT - bytes.size()) throw new IOException("File exceeds the 32 MiB limit.");
            bytes.write(buffer, 0, size);
        }
        return bytes.toByteArray();
    }

    private static void writeText(DataOutputStream output, String value) throws IOException {
        byte[] text = value.getBytes(StandardCharsets.UTF_8);
        if (text.length > 256 * 1024) throw new IOException("A message exceeds the size limit.");
        output.writeInt(text.length);
        output.write(text);
    }

    private static String readText(DataInputStream input) throws IOException {
        int size = input.readInt();
        if (size < 0 || size > 256 * 1024) throw new IOException("Invalid text length.");
        byte[] text = new byte[size];
        input.readFully(text);
        return new String(text, StandardCharsets.UTF_8);
    }
}
