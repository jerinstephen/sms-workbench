package app.smsworkbench;
import android.content.Context;
import java.math.*;
import java.time.*;
import java.util.*;

/** All Room reads, indexing and preparation for card routes happen on the activity worker. */
final class CardProgrammeRepository {
    record Data(List<CardDetailModel.Prepared> cards, CardPaymentPlan.Prepared payment, WorkbenchData source,
                List<Ledger.Message> financial, List<BankBalances.History> banks, LocalDate day, long revision, Map<String, ?> settings) {}
    private static final PreparedCache<PreparedCache.Key, Data> CACHE = new PreparedCache<>(3);
    static Data load(Context context, String selected) throws Exception {
        var zone = ZoneId.systemDefault();
        var day = LocalDate.now(zone);
        var store = new WorkbenchStore(context);
        long privacyEpoch = PreparedCache.clearEpoch();
        long revision = WorkbenchStore.revision();
        var prefs = context.getSharedPreferences("card_settings", Context.MODE_PRIVATE);
        var settings = Map.copyOf(prefs.getAll());
        var key = new PreparedCache.Key("CardProgramme:" + Objects.toString(selected, ""), YearMonth.from(day), false, revision, zone);
        var hit = CACHE.get(key);
        if (hit != null && hit.day().equals(day) && hit.settings().equals(settings)) return hit;
        var source = store.readFinanceState().data();
        CardJournal.syncPreferences(context, source.daily());
        var rows = source.inbox().messages();
        var banks = BankBalances.history(rows, zone, source.daily());
        var cards = new ArrayList<CardDetailModel.Prepared>();
        for (var card : CardAccounts.index(rows, zone, source.adjustments(), source.daily())) {
            var id = card.id();
            if (!card.credit() || prefs.getBoolean("hidden:" + id, false)) continue;
            int marker = (int) source.daily().number(source.daily().get("card-marker:" + id));
            if (marker < 1 || marker > 100) marker = 30;
            var rate = CardDetailModel.positive(source.daily().get("card-rate:" + id));
            if (rate == null) rate = new BigDecimal("42");
            cards.add(CardDetailModel.prepare(card, prefs.contains("close:" + id), prefs.getInt("close:" + id, 19),
                prefs.getInt("due:" + id, 8), prefs.getString("limit:" + id, ""), prefs.getString("budget:" + id, ""), marker, rate, zone, day));
        }
        var selectedCard = cards.stream().filter(c -> c.account().id().toString().equals(selected)).findFirst().orElse(cards.isEmpty() ? null : cards.get(0));
        var commitments = CommitmentEngine.compute(rows, source.daily(), source.adjustments(), store.allPayeeRules(), banks,
            Collections.emptySet(), Collections.emptyMap(), day, zone, System.currentTimeMillis());
        var result = new Data(List.copyOf(cards), CardPaymentPlan.prepare(banks, commitments, day,
            selectedCard == null ? null : selectedCard.paymentDate()), source, rows, banks, day, revision, Map.copyOf(prefs.getAll()));
        if (WorkbenchStore.revision() == revision) CACHE.putIfCurrentEpoch(key, result, privacyEpoch);
        return result;
    }
    static void clear() { CACHE.clear(); }
}
