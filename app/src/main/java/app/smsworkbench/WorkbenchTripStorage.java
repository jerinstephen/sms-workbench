package app.smsworkbench;

import android.content.Context;
import java.io.*;
import java.util.*;

/** Trip codecs and override persistence; callers retain WorkbenchStore's transaction and lock. */
final class WorkbenchTripStorage {
    private final WorkbenchDatabase db;
    WorkbenchTripStorage(Context context) { db = WorkbenchDatabase.open(context); }

    private static Trip compose(Trip trip, Map<String, Trip.Choice> choices, Map<String, String> categories) {
        var e = trip.extras();
        var extras = new TripExtras(e.mode(), e.weights(), e.equal(), e.receipts(), e.exchanges(), categories, e.findSms());
        return new Trip(trip.id(), trip.name(), trip.from(), trip.through(), trip.zone(), trip.travelers(),
            choices, trip.manual(), trip.reconciliation(), extras);
    }

    static Trip base(Trip trip) { return compose(trip, Collections.emptyMap(), Collections.emptyMap()); }

    Trip readOverrides(Trip trip) throws Exception {
        var choices = new LinkedHashMap<String, Trip.Choice>();
        var categories = new LinkedHashMap<String, String>();
        for (var row : db.parts().overrides(trip.id())) {
            try (var in = new DataInputStream(new ByteArrayInputStream(WorkbenchDatabase.decodePayload(row.payload)))) {
                String category = in.readUTF();
                if (!category.isEmpty()) categories.put(row.expenseId, category);
                if (in.readBoolean()) {
                    boolean excluded = in.readBoolean();
                    String method = in.readUTF(), payer = in.readUTF();
                    var participants = new ArrayList<String>();
                    var custom = new LinkedHashMap<String, Long>();
                    int count = in.readUnsignedByte();
                    for (int i = 0; i < count; i++) {
                        String person = in.readUTF();
                        participants.add(person);
                        if (in.readBoolean()) custom.put(person, in.readLong());
                    }
                    choices.put(row.expenseId, new Trip.Choice(excluded, method.isEmpty() ? null : Trip.Method.valueOf(method),
                        payer, participants, custom, in.available() > 0 && in.readBoolean()));
                }
            }
        }
        return compose(trip, choices, categories);
    }

    void saveTrip(Trip old, Trip next) throws Exception {
        var core = base(next);
        if (old == null || !core.equals(base(old)))
            db.put("trip/" + next.id(), TripBook.encode(Collections.singletonList(core)));
        var ids = new HashSet<>(next.choices().keySet());
        ids.addAll(next.extras().categories().keySet());
        if (old != null) {
            ids.addAll(old.choices().keySet());
            ids.addAll(old.extras().categories().keySet());
        }
        for (String id : ids) {
            var choice = next.choices().get(id);
            String category = next.extras().categories().get(id);
            if (old != null && Objects.equals(choice, old.choices().get(id)) &&
                Objects.equals(category, old.extras().categories().get(id))) continue;
            if (choice == null && category == null) {
                db.parts().clear(next.id(), id);
                continue;
            }
            var bytes = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(bytes)) {
                out.writeUTF(category == null ? "" : category);
                out.writeBoolean(choice != null);
                if (choice != null) {
                    out.writeBoolean(choice.excluded());
                    out.writeUTF(choice.method() == null ? "" : choice.method().name());
                    out.writeUTF(choice.payer());
                    out.writeByte(choice.participants().size());
                    for (String person : choice.participants()) {
                        out.writeUTF(person);
                        boolean custom = choice.custom().containsKey(person);
                        out.writeBoolean(custom);
                        if (custom) out.writeLong(choice.custom().get(person));
                    }
                    out.writeBoolean(choice.percentage());
                }
            }
            var row = new WorkbenchDatabase.OverrideRow();
            row.tripId = next.id();
            row.expenseId = id;
            row.payload = bytes.toByteArray();
            db.parts().save(row);
        }
    }

}
