package app.smsworkbench;

import java.io.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

final class TripBook {
    static byte[] encode(List<Trip> trips) throws IOException {
        if (trips.size() > Trip.MAX_TRIPS) throw new IOException("Too many trips.");
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeInt(7);
            output.writeInt(trips.size());
            for (var trip : trips) {
                output.writeUTF(trip.id());
                output.writeUTF(trip.name());
                output.writeLong(trip.from().toEpochDay());
                output.writeLong(trip.through().toEpochDay());
                output.writeUTF(trip.zone().getId());
                output.writeByte(trip.travelers().size());
                for (String name : trip.travelers()) output.writeUTF(name);
                if (trip.choices().size() > Archive.MAX_MESSAGES) throw new IOException("Too many trip selections.");
                output.writeInt(trip.choices().size());
                for (var entry : trip.choices().entrySet()) {
                    var choice = entry.getValue();
                    output.writeUTF(entry.getKey());
                    output.writeBoolean(choice.excluded());
                    output.writeByte(choice.method() == null ? -1 : choice.method().ordinal());
                    output.writeUTF(choice.payer());
                    output.writeByte(choice.participants().size());
                    boolean custom = !choice.custom().isEmpty();
                    output.writeByte(choice.percentage() ? 2 : custom ? 1 : 0);
                    for (String name : choice.participants()) {
                        output.writeUTF(name);
                        if (custom) output.writeLong(choice.custom().get(name));
                    }
                    if (bytes.size() > Vault.LIMIT - 48) throw new IOException("Trips exceed the storage limit.");
                }
                if (trip.manual().size() > Archive.MAX_MESSAGES) throw new IOException("Too many manual expenses.");
                output.writeInt(trip.manual().size());
                for (var expense : trip.manual().values()) {
                    output.writeUTF(expense.id());
                    output.writeUTF(expense.vendor());
                    output.writeLong(expense.amount());
                    output.writeLong(expense.time().toEpochMilli());
                    output.writeByte(expense.method().ordinal());
                    if (bytes.size() > Vault.LIMIT - 48) throw new IOException("Trips exceed the storage limit.");
                }
                trip.reconciliation().write(output);
                trip.extras().write(output);
                if (bytes.size() > Vault.LIMIT - 48) throw new IOException("Trips exceed the storage limit.");
            }
        }
        return bytes.toByteArray();
    }

    static List<Trip> decode(byte[] bytes) throws IOException {
        var trips = new ArrayList<Trip>();
        var ids = new HashSet<String>();
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = input.readInt();
            if (version < 1 || version > 7) throw new IOException("Unsupported trips file.");
            int count = input.readInt();
            if (count < 0 || count > Trip.MAX_TRIPS) throw new IOException("Invalid trip count.");
            for (int i = 0; i < count; i++) {
                String id = input.readUTF();
                if (!ids.add(id)) throw new IOException("Duplicate trip ID.");
                String name = input.readUTF();
                var from = LocalDate.ofEpochDay(input.readLong());
                var through = LocalDate.ofEpochDay(input.readLong());
                var zone = ZoneId.of(input.readUTF());
                var travelers = new ArrayList<String>();
                int people = input.readUnsignedByte();
                if (people > Trip.MAX_TRAVELERS) throw new IOException("Too many travelers.");
                for (int person = 0; person < people; person++) travelers.add(input.readUTF());
                int selections = input.readInt();
                if (selections < 0 || selections > Archive.MAX_MESSAGES) throw new IOException("Too many trip selections.");
                var choices = new LinkedHashMap<String, Trip.Choice>();
                for (int n = 0; n < selections; n++) {
                    String key = input.readUTF();
                    boolean excluded = input.readBoolean();
                    int method = input.readByte();
                    if (method < -1 || method >= Trip.Method.values().length) throw new IOException("Invalid payment method.");
                    String payer = input.readUTF();
                    int participants = input.readUnsignedByte();
                    if (participants > people) throw new IOException("Invalid participant count.");
                    int shareMode = input.readUnsignedByte();
                    if (shareMode > (version >= 6 ? 2 : 1)) throw new IOException("Invalid expense share method.");
                    boolean custom = shareMode != 0;
                    var shared = new ArrayList<String>();
                    var amounts = new LinkedHashMap<String, Long>();
                    for (int person = 0; person < participants; person++) {
                        String traveler = input.readUTF();
                        shared.add(traveler);
                        if (custom) amounts.put(traveler, input.readLong());
                    }
                    if (choices.put(key, new Trip.Choice(excluded, method < 0 ? null : Trip.Method.values()[method],
                        payer, shared, amounts, shareMode == 2)) != null) throw new IOException("Duplicate expense choice.");
                }
                var manual = new LinkedHashMap<String, Trip.ManualExpense>();
                if (version >= 2) {
                    int expenses = input.readInt();
                    if (expenses < 0 || expenses > Archive.MAX_MESSAGES) throw new IOException("Too many manual expenses.");
                    for (int n = 0; n < expenses; n++) {
                        String key = input.readUTF();
                        String vendor = input.readUTF();
                        long amount = input.readLong();
                        var time = Instant.ofEpochMilli(input.readLong());
                        int method = input.readUnsignedByte();
                        if (method >= Trip.Method.values().length) throw new IOException("Invalid payment method.");
                        var expense = new Trip.ManualExpense(key, vendor, amount, time, Trip.Method.values()[method]);
                        if (manual.put(key, expense) != null) throw new IOException("Duplicate manual expense ID.");
                    }
                }
                var reconciliation = version >= 3 ? TripReconciliation.read(input) : TripReconciliation.EMPTY;
                var extras = version >= 4 ? TripExtras.read(input, version >= 5, version >= 7) : TripExtras.EMPTY;
                trips.add(new Trip(id, name, from, through, zone, travelers, choices, manual, reconciliation, extras));
            }
            if (input.read() != -1) throw new IOException("Unexpected trip data.");
        } catch (RuntimeException error) {
            throw new IOException("Invalid trip data.", error);
        }
        return trips;
    }
}
