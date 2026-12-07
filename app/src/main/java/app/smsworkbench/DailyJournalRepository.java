package app.smsworkbench;
import app.smsworkbench.domain.journal.JournalDiff;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Coordinates DailyLedger persistence and O(k) incremental Room index updates so per-transaction
 * and merchant-scoped edits never wipe or rewrite all 30,000 indexed rows.
 */
final class DailyJournalRepository {
    private static final String INDEX_META_KEY = "index/meta";
    private static final int INDEX_META_SCHEMA = 1;
    private static final int SQL_BATCH = 400;

    private record IndexMeta(int parserVersion, int rulesVersion, int txCount) {}

    private DailyJournalRepository() {}

    static boolean isIndexFresh(WorkbenchDatabase db, int parserVersion, int rulesVersion, Integer expectedCount) {
        IndexMeta meta = readIndexMeta(db);
        if (meta != null) {
            if (meta.parserVersion() != parserVersion || meta.rulesVersion() != rulesVersion) return false;
            int targetCount = expectedCount != null ? expectedCount : meta.txCount();
            if (targetCount <= 0 && expectedCount == null) return false;
            return db.parts().transactionCount() == targetCount;
        }
        int matched = db.parts().currentTransactionCount(parserVersion, rulesVersion);
        if (expectedCount != null) return matched == expectedCount;
        int total = db.parts().transactionCount();
        return total > 0 && matched == total;
    }

    static void saveIndexMetaLocked(WorkbenchDatabase db, int parserVersion, int rulesVersion, int txCount) {
        var bytes = new ByteArrayOutputStream(16);
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(INDEX_META_SCHEMA);
            out.writeInt(parserVersion);
            out.writeInt(rulesVersion);
            out.writeInt(txCount);
        } catch (IOException unexpected) {
            throw new IllegalStateException("Failed to encode index meta", unexpected);
        }
        db.put(INDEX_META_KEY, bytes.toByteArray());
    }

    private static IndexMeta readIndexMeta(WorkbenchDatabase db) {
        try {
            if (!db.parts().exists(INDEX_META_KEY)) return null;
            byte[] raw = db.get(INDEX_META_KEY);
            try (var in = new DataInputStream(new ByteArrayInputStream(raw))) {
                int schema = in.readInt();
                if (schema != INDEX_META_SCHEMA) return null;
                return new IndexMeta(in.readInt(), in.readInt(), in.readInt());
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    static boolean tryApplyIncrementalIndexLocked(
            WorkbenchDatabase db,
            LedgerQueryRepository queryRepo,
            PayeeRuleRepository payeeRuleRepo,
            List<Ledger.Message> messagesIfLoaded,
            DailyLedger previousDaily,
            DailyLedger nextDaily,
            FinanceAdjustments adjusted,
            List<Ledger.Message> explicitTargets,
            Map<String, String> dictionary,
            boolean autoEnabled,
            ZoneId zone
    ) {
        int oldRulesVer = ParsedSmsIndex.rulesVersion(previousDaily, adjusted, autoEnabled);
        int newRulesVer = ParsedSmsIndex.rulesVersion(nextDaily, adjusted, autoEnabled);
        Integer expectedCount = messagesIfLoaded != null ? messagesIfLoaded.size() : null;
        if (!isIndexFresh(db, ParsedSmsIndex.PARSER_VERSION, oldRulesVer, expectedCount)) {
            return false;
        }
        int totalIndexed = expectedCount != null ? expectedCount : db.parts().transactionCount();
        JournalDiff.Plan plan = JournalDiff.analyze(previousDaily, nextDaily);
        if (plan.requiresGlobalRebuild()) return false;
        if (!plan.payeeRuleKeys().isEmpty() && messagesIfLoaded == null) return false;

        var targetFps = new LinkedHashSet<String>(plan.affectedFps());
        if (explicitTargets != null) {
            for (var m : explicitTargets) targetFps.add(m.fingerprint());
        }
        for (var e : plan.merchantSince().entrySet()) {
            targetFps.addAll(db.parts().financialFingerprintsForMerchantSince(e.getKey(), e.getValue()));
        }
        if (!plan.payeeRuleKeys().isEmpty()) {
            for (String payeeKey : plan.payeeRuleKeys()) {
                String mKey = DailyLedger.key(payeeKey);
                if (!mKey.isEmpty()) {
                    targetFps.addAll(db.parts().financialFingerprintsForMerchantSince(mKey, 0L));
                }
            }
            if (messagesIfLoaded != null) {
                for (var m : messagesIfLoaded) {
                    if (!ParsedSmsIndex.isFinancial(m)) continue;
                    String mk = PayeeRule.normalizeKey(m);
                    if (!mk.isEmpty() && plan.payeeRuleKeys().contains(mk)) {
                        targetFps.add(m.fingerprint());
                    }
                }
            }
        }

        if (targetFps.isEmpty()) {
            db.runInTransaction(() -> {
                saveIndexMetaLocked(db, ParsedSmsIndex.PARSER_VERSION, newRulesVer, totalIndexed);
                return null;
            });
            return true;
        }

        List<String> fpsList = new ArrayList<>(targetFps);
        List<Ledger.Message> resolvedMsgs;
        if (messagesIfLoaded != null) {
            var byFp = new HashMap<String, Ledger.Message>(fpsList.size() * 2 + 1);
            var wanted = new HashSet<String>(fpsList);
            for (var m : messagesIfLoaded) {
                String fp = m.fingerprint();
                if (wanted.contains(fp)) byFp.put(fp, m);
            }
            resolvedMsgs = new ArrayList<>(byFp.values());
        } else {
            try {
                resolvedMsgs = queryRepo.decodeMessagesForFingerprints(fpsList);
            } catch (Exception failed) {
                return false;
            }
        }
        if (resolvedMsgs.size() != fpsList.size()) return false;

        var existingByFp = new HashMap<String, WorkbenchDatabase.TransactionRow>(fpsList.size() * 2 + 1);
        for (int i = 0; i < fpsList.size(); i += SQL_BATCH) {
            var slice = fpsList.subList(i, Math.min(fpsList.size(), i + SQL_BATCH));
            for (var row : db.parts().transactionsFor(slice)) {
                existingByFp.put(row.fingerprint, row);
            }
        }

        var creditCards = new HashSet<CardAccounts.Id>();
        for (var pair : db.parts().knownCreditCardAccounts()) {
            creditCards.add(new CardAccounts.Id(pair.bank, pair.accountSuffix));
        }

        FinanceAdjustments safeAdj = adjusted == null ? FinanceAdjustments.EMPTY : adjusted;
        DailyLedger safeDaily = nextDaily == null ? DailyLedger.EMPTY : nextDaily;
        DailyLedger safePrevDaily = previousDaily == null ? DailyLedger.EMPTY : previousDaily;
        var dailyPayeeRules = PayeeRule.fromDaily(safeDaily);

        final Map<String, TransferDetector.Suggestion> detectedSuggestions;
        if (plan.flowChanged()) {
            boolean needsAutoHoldDetect = false;
            for (var m : resolvedMsgs) {
                String fp = m.fingerprint();
                boolean hasUserFlow = FlowTypeSource.USER.name().equals(safeDaily.get("flowsrc:" + fp))
                    && FlowType.fromStored(safeDaily.get("flow:" + fp), null) != null;
                if (!hasUserFlow) {
                    needsAutoHoldDetect = true;
                    break;
                }
            }
            if (needsAutoHoldDetect && messagesIfLoaded == null) return false;
            if (needsAutoHoldDetect) {
                var mergedForDetect = new LinkedHashMap<String, PayeeRule>(dailyPayeeRules);
                mergedForDetect.putAll(payeeRuleRepo.loadLocked(db));
                detectedSuggestions = TransferDetector.detect(messagesIfLoaded, safeDaily, safeAdj, mergedForDetect, zone);
            } else {
                detectedSuggestions = null;
            }
        } else {
            detectedSuggestions = null;
        }

        final DailyLedger updatedDaily = safeDaily;
        db.runInTransaction(() -> {
            var dbRules = payeeRuleRepo.loadLocked(db);
            payeeRuleRepo.syncToRoomLocked(db, updatedDaily, dbRules);
            var mergedRules = new LinkedHashMap<String, PayeeRule>(dailyPayeeRules);
            mergedRules.putAll(dbRules);
            var userFlows = loadPersistedUserFlowsLocked(db, updatedDaily, safePrevDaily);
            var pairedCreditToDebit = SpendingLedger.buildPairedCreditToDebit(updatedDaily, userFlows);

            var rowBatch = new ArrayList<WorkbenchDatabase.TransactionRow>(resolvedMsgs.size());
            var allocBatch = new ArrayList<WorkbenchDatabase.TransactionAllocationRow>(resolvedMsgs.size());
            var deleteAllocFps = new ArrayList<String>(resolvedMsgs.size());

            for (var m : resolvedMsgs) {
                String fp = m.fingerprint();
                deleteAllocFps.add(fp);
                var existing = existingByFp.get(fp);
                var resolved = SpendingLedger.resolveSingle(
                    m, updatedDaily, safeAdj, dailyPayeeRules, mergedRules,
                    userFlows, pairedCreditToDebit, creditCards, detectedSuggestions, dictionary, autoEnabled
                );
                Long preservedHold = (!plan.flowChanged() && existing != null
                    && resolved.flowType() == FlowType.SPEND && resolved.flowTypeSource() == FlowTypeSource.AUTO)
                    ? existing.heldUntil : resolved.heldUntilMs();
                var effectiveResolved = Objects.equals(preservedHold, resolved.heldUntilMs()) ? resolved
                    : new SpendingLedger.ResolvedRow(
                        resolved.message(), resolved.flowType(), resolved.flowTypeSource(), resolved.pairedTransactionId(),
                        preservedHold, resolved.effectiveSpendPaise(), resolved.categoryPaise(),
                        resolved.category(), resolved.categorySource(), resolved.confidence(),
                        resolved.merchantKey(), resolved.merchantDisplay(), resolved.creditCard(),
                        resolved.methodName(), resolved.bank(), resolved.accountSuffix(),
                        resolved.note(), resolved.tripTag()
                    );
                var entity = WorkbenchStore.toEntity(ParsedSmsIndex.parse(
                    m, updatedDaily, safeAdj, zone, ParsedSmsIndex.PARSER_VERSION, newRulesVer, dictionary, autoEnabled, effectiveResolved
                ));
                if (existing != null && AutoCategorizer.SOURCE_USER.equals(existing.categorySource)
                        && existing.category != null && !existing.category.isEmpty()
                        && updatedDaily.category(m).isEmpty() && safePrevDaily.category(m).isEmpty()) {
                    entity.category = existing.category;
                    entity.categorySource = AutoCategorizer.SOURCE_USER;
                    entity.confidence = AutoCategorizer.CONF_HIGH;
                }
                rowBatch.add(entity);
                if (effectiveResolved.flowType() == FlowType.SPEND && effectiveResolved.effectiveSpendPaise() > 0L) {
                    WorkbenchStore.addAllocationRows(allocBatch, effectiveResolved);
                }
            }

            for (int i = 0; i < deleteAllocFps.size(); i += SQL_BATCH) {
                db.spending().deleteAllocationsForBatch(deleteAllocFps.subList(i, Math.min(deleteAllocFps.size(), i + SQL_BATCH)));
            }
            for (int i = 0; i < rowBatch.size(); i += 250) {
                db.parts().saveTransactions(rowBatch.subList(i, Math.min(rowBatch.size(), i + 250)));
            }
            for (int i = 0; i < allocBatch.size(); i += 250) {
                db.spending().saveAllocations(allocBatch.subList(i, Math.min(allocBatch.size(), i + 250)));
            }
            saveIndexMetaLocked(db, ParsedSmsIndex.PARSER_VERSION, newRulesVer, totalIndexed);
            return null;
        });
        return true;
    }

    private static Map<String, SpendingLedger.WorkbenchStoreFlowOverride> loadPersistedUserFlowsLocked(
            WorkbenchDatabase db,
            DailyLedger nextDaily,
            DailyLedger prevDaily
    ) {
        var map = new HashMap<String, SpendingLedger.WorkbenchStoreFlowOverride>();
        for (var u : db.spending().userFlowRows()) {
            // If undo/edit cleared or changed flow:fp in nextDaily, let DailyLedger determine flow.
            boolean touchedInNext = !Objects.equals(nextDaily.get("flow:" + u.fingerprint), prevDaily.get("flow:" + u.fingerprint))
                || !Objects.equals(nextDaily.get("flowpair:" + u.fingerprint), prevDaily.get("flowpair:" + u.fingerprint))
                || !Objects.equals(nextDaily.get("flowsrc:" + u.fingerprint), prevDaily.get("flowsrc:" + u.fingerprint));
            if (touchedInNext) continue;
            FlowType ft = FlowType.fromStored(u.flowType, null);
            if (ft != null) {
                map.put(u.fingerprint, new SpendingLedger.WorkbenchStoreFlowOverride(ft, FlowTypeSource.USER, u.pairedTransactionId));
            }
        }
        return map;
    }
}
