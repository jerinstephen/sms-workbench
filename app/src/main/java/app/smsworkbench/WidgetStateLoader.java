package app.smsworkbench;

import android.content.Context;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** Background-only Room & WorkbenchStore loader feeding pure-Java WidgetStateRepository. */
final class WidgetStateLoader {

    private WidgetStateLoader() {}

    static Map<CardAccounts.Id, Integer> moneyCards(Context context, WorkbenchStore store,
                                                    WorkbenchData loaded) throws Exception {
        var ids = cardIds(store, loaded);
        var prefs = context.getSharedPreferences("card_settings", Context.MODE_PRIVATE);
        var result = new LinkedHashMap<CardAccounts.Id, Integer>();
        for (var id : ids) result.put(id, prefs.getInt("close:" + id, MoneyWidgetState.DEFAULT_CLOSE));
        return result;
    }

    private static long cardRevision = -1;
    private static List<CardAccounts.Id> moneyIds;

    private static synchronized List<CardAccounts.Id> cardIds(WorkbenchStore store, WorkbenchData loaded) throws Exception {
        long revision = WorkbenchStore.revision();
        if (moneyIds != null && revision == cardRevision) return moneyIds;
        var summary = store.readHomeSummary();
        List<CardAccounts.Account> cards;
        if (summary != null && summary.dataRevision() == WorkbenchStore.revision()
                && !store.summaryNeedsRefresh()) {
            cards = summary.cards();
        } else {
            var data = loaded != null ? loaded : store.readFinanceState().data();
            cards = CardAccounts.index(data.inbox().messages(), ZoneId.systemDefault(), data.adjustments(), data.daily());
        }
        var ids = new ArrayList<CardAccounts.Id>();
        for (var card : cards) if (card.credit()) ids.add(card.id());
        moneyIds = List.copyOf(ids);
        cardRevision = revision;
        return moneyIds;
    }

    static synchronized void forgetMoney(int[] ids) {
        for (int id : ids) moneyCache.remove(id);
        if (moneyCache.isEmpty()) moneyIds = null;
    }

    private record MoneyKey(long revision, LocalDate day, ZoneId zone, boolean hidden,
                            MoneyWidgetState.Settings settings, Map<CardAccounts.Id, Integer> cards, Long bankPaise) {}
    private record CachedMoney(MoneyKey key, MoneyWidgetState state, long expires) {}
    private static final Map<Integer, CachedMoney> moneyCache = new LinkedHashMap<>();

    static synchronized Map<Integer, MoneyWidgetState> loadMoney(Context context, int[] ids)
            throws Exception {
        long revision = WorkbenchStore.revision();
        var store = new WorkbenchStore(context);
        var data = store.readFinanceState().data();
        SpendingLedger spending = null;
        var closes = moneyCards(context, store, data);
        var zone = ZoneId.systemDefault();
        var today = LocalDate.now(zone);
        long now = System.currentTimeMillis();
        boolean hidden = WidgetPrivacy.hideAmounts(context);
        var snapshot = hidden ? null : CommitmentsRepository.getOrCompute(context, store, false, zone);
        Long bankPaise = !hidden && snapshot != null && snapshot.hasBankBalance() ? snapshot.bankBalancePaise() : null;
        var results = new LinkedHashMap<Integer, MoneyWidgetState>();
        long expiry = Long.MAX_VALUE;
        boolean scanned = false;
        for (int id : ids) {
            var settings = MoneyWidget.settings(context, id);
            var key = new MoneyKey(revision, today, zone, hidden, settings, closes, bankPaise);
            var cached = moneyCache.get(id);
            if (cached != null && key.equals(cached.key()) && now < cached.expires()) {
                results.put(id, cached.state());
                continue;
            }
            if (spending == null) spending = SpendingLedger.build(data.inbox().messages(), data.daily(),
                data.adjustments(), store.allPayeeRules(), null, null, true, zone, now);
            if (!scanned) {
                for (var row : spending.allRows()) {
                    Long until = row.heldUntilMs();
                    if (until != null && until > now) expiry = Math.min(expiry, until);
                }
                scanned = true;
            }
            var state = WidgetStateRepository.money(spending, closes, settings, bankPaise, today, zone, now, hidden);
            moneyCache.put(id, new CachedMoney(key, state, expiry));
            results.put(id, state);
        }
        moneyCache.keySet().retainAll(results.keySet());
        if (revision != WorkbenchStore.revision() || hidden != WidgetPrivacy.hideAmounts(context)) {
            moneyIds = null;
            moneyCache.clear();
            WidgetUpdater.updateAll(context);
            throw new java.io.IOException("Money widget inputs changed");
        }
        return results;
    }

}
