package app.smsworkbench;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Canonical pure-Java calculator for Balance After Commitments, card liabilities, commitment matching,
 * double-deduction prevention, and monthly rollover.
 */
final class CommitmentEngine {
    static final String KEY_COMMIT = "commit:";
    static final String KEY_COMMIT_OV = "commitov:";
    static final String KEY_COMMIT_PAY = "commitpay:";
    static final String KEY_COMMIT_SKIP = "commitskip:";
    static final String KEY_COMMIT_REJ = "commitrej:";
    static final String KEY_MANUAL_BAL = "commit:balance_override";

    private static final DateTimeFormatter PERIOD_LABEL = DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH);
    private static final long STALE_THRESHOLD_MS = 14L * 86_400_000L;

    private static final Pattern REFERENCE = Pattern.compile(
        "(?i)\\b(?:ref(?:erence)?(?:[ \\t]+(?:no\\.?|id))?|utr|rrn)[.:# \\t-]*([0-9A-Za-z]{6,22})\\b");
    private static final Pattern EMI_AMOUNT_CUE = Pattern.compile(
        "(?i)\\b(?:emi(?:\\s+of|\\s+amount)?|monthly\\s+instal(?:l)?ment|instal(?:l)?ment(?:\\s+due)?|amount\\s+due)\\b\\s*(?:is\\s*)?(?:[:=-]\\s*)?(?:INR|Rs\\.?|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)");
    private static final Pattern PRINCIPAL_CUE = Pattern.compile(
        "(?i)\\b(?:principal\\s+(?:outstanding|balance)|total\\s+loan\\s+balance|outstanding\\s+principal)\\b");

    private static final Pattern UTILITY_CUE = Pattern.compile(
        "(?i)\\b(?:electricity|power\\s+bill|bescom|tangedco|tata\\s*power|adani\\s*electricity|msedcl|water(?:\\s+bill)?|bwssb|broadband|fibernet|act\\s*fibernet|jiofiber|airtel|jio|vodafone|\\bvi\\b|bsnl|mobile\\s*bill|postpaid|prepaid|recharge|gas(?:\\s+bill)?|indane|bharat\\s*gas|bharatgas|hp\\s*gas|piped\\s*gas|igl|mahanagar\\s*gas|dth|tata\\s*play|dish\\s*tv|wifi)\\b");
    private static final Pattern SUBSCRIPTION_CUE = Pattern.compile(
        "(?i)\\b(?:netflix|spotify|hotstar|jiohotstar|disney|amazon\\s+prime|prime\\s+video|youtube|sonyliv|zee5|apple|icloud|google\\s+one|play\\s+pass|microsoft|office\\s*365|adobe|chatgpt|openai|dropbox|canva|notion|linkedin|audible|kindle|swiggy\\s+one|zomato\\s+gold|cult\\.?fit|gym|membership|subscription|auto[- ]?renewal|renewal|saas)\\b");
    private static final Pattern EMI_LOAN_CUE = Pattern.compile(
        "(?i)\\b(?:emi|loan|instal(?:l)?ment|nach|ecs|mortgage|home\\s+loan|car\\s+loan|personal\\s+loan|bajaj\\s+fin|bajaj\\s+finserv|hdfc\\s+ltd|lic\\s+hfl|kreditbee|navi)\\b");

    private CommitmentEngine() {}

    static CommitmentModels.CommitmentsSnapshot compute(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> payeeRules,
            List<BankBalances.History> rawHistories,
            Set<String> hiddenCardKeys,
            Map<String, CardSettings> cardSettingsByKey,
            LocalDate today,
            ZoneId zone,
            long nowMs
    ) {
        List<Ledger.Message> safeMessages = messages == null ? Collections.emptyList() : messages;
        DailyLedger safeDaily = daily == null ? DailyLedger.EMPTY : daily;
        FinanceAdjustments safeAdj = adjustments == null ? FinanceAdjustments.EMPTY : adjustments;
        YearMonth period = YearMonth.from(today);
        String periodLabel = PERIOD_LABEL.format(period);

        var dedupedMessages = deduplicateMessages(safeMessages, safeAdj);
        var spending = SpendingLedger.build(
            dedupedMessages, safeDaily, safeAdj, payeeRules, null, null, true, zone, nowMs);

        // 1. Bank balance (never silent zero when missing)
        List<BankBalances.History> histories = rawHistories != null
            ? rawHistories
            : BankBalances.history(dedupedMessages, zone, safeDaily);

        var bankAccounts = new ArrayList<CommitmentModels.BankAccountBalance>();
        long totalBankPaise = 0L;
        CommitmentModels.BalanceSourceKind overallBalanceKind = CommitmentModels.BalanceSourceKind.MISSING;
        long newestBalanceObsMs = 0L;

        boolean hasEstimatedAccount = false;
        boolean hasReportedAccount = false;
        for (var h : histories) {
            var latest = h.latest();
            var est = h.estimate();
            long amtPaise = est != null && est.amount() != null
                ? CategorySplit.paise(est.amount())
                : latest != null && latest.amount() != null ? CategorySplit.paise(latest.amount()) : 0L;
            int moves = est == null ? 0 : est.movements();
            CommitmentModels.BalanceSourceKind kind = moves > 0
                ? CommitmentModels.BalanceSourceKind.ESTIMATED
                : CommitmentModels.BalanceSourceKind.REPORTED;
            if (kind == CommitmentModels.BalanceSourceKind.ESTIMATED) hasEstimatedAccount = true;
            else hasReportedAccount = true;
            long obsMs = Math.max(
                latest == null ? 0L : Math.max(latest.effectiveAt(), latest.received()),
                est == null ? 0L : est.updated()
            );
            newestBalanceObsMs = Math.max(newestBalanceObsMs, obsMs);
            String label = latest == null ? "Bank Account"
                : latest.bank() + (latest.account().isEmpty() ? "" : " · •••• " + latest.account());
            String key = latest == null ? label : latest.bank() + "|" + latest.account();
            String detail = moves > 0
                ? "Reported + " + moves + (moves == 1 ? " Subsequent SMS Movement" : " Subsequent SMS Movements")
                : "Latest Reported Balance SMS";
            bankAccounts.add(new CommitmentModels.BankAccountBalance(key, label, amtPaise, kind, moves, obsMs, detail));
            totalBankPaise += amtPaise;
        }

        String manualBalanceRaw = safeDaily.get(KEY_MANUAL_BAL);
        boolean hasBankBalance = !bankAccounts.isEmpty();
        if (!hasBankBalance && !manualBalanceRaw.isEmpty()) {
            BigDecimal parsedManual = parseManualAmount(manualBalanceRaw);
            if (parsedManual != null) {
                hasBankBalance = true;
                totalBankPaise = CategorySplit.paise(parsedManual);
                overallBalanceKind = CommitmentModels.BalanceSourceKind.MANUAL;
                long ts = safeDaily.number(safeDaily.get(KEY_MANUAL_BAL + ":at"));
                newestBalanceObsMs = ts > 0L ? ts : nowMs;
                bankAccounts.add(new CommitmentModels.BankAccountBalance(
                    "manual", "Manual Bank Balance", totalBankPaise,
                    CommitmentModels.BalanceSourceKind.MANUAL, 0, newestBalanceObsMs, "Entered Manually"));
            }
        } else if (hasBankBalance && !manualBalanceRaw.isEmpty()) {
            // Explicit user override takes precedence if set after newest SMS observation.
            long overrideAt = safeDaily.number(safeDaily.get(KEY_MANUAL_BAL + ":at"));
            BigDecimal parsedManual = parseManualAmount(manualBalanceRaw);
            if (parsedManual != null && overrideAt > newestBalanceObsMs) {
                long overridePaise = CategorySplit.paise(parsedManual);
                bankAccounts.clear();
                bankAccounts.add(new CommitmentModels.BankAccountBalance(
                    "manual", "Manual Bank Balance Override", overridePaise,
                    CommitmentModels.BalanceSourceKind.MANUAL, 0, overrideAt, "Manual Override After SMS"));
                totalBankPaise = overridePaise;
                overallBalanceKind = CommitmentModels.BalanceSourceKind.MANUAL;
                newestBalanceObsMs = overrideAt;
            }
        }
        if (hasBankBalance && overallBalanceKind == CommitmentModels.BalanceSourceKind.MISSING) {
            overallBalanceKind = hasEstimatedAccount
                ? CommitmentModels.BalanceSourceKind.ESTIMATED
                : (hasReportedAccount ? CommitmentModels.BalanceSourceKind.REPORTED : CommitmentModels.BalanceSourceKind.MISSING);
        }

        // 2. Credit card liabilities (never double counting charges baked into reported outstanding/statement)
        var cardAccounts = CardAccounts.index(dedupedMessages, zone, safeAdj, safeDaily);
        var cards = new ArrayList<CommitmentModels.CardLiability>();
        long totalCardPaise = 0L;
        for (var card : cardAccounts) {
            if (!card.credit()) continue;
            if (isCardHidden(card.id(), hiddenCardKeys)) continue;
            CardSettings cfg = findCardSettings(card.id(), cardSettingsByKey);
            var liability = computeCardLiability(card, cfg, today, zone);
            cards.add(liability);
            totalCardPaise += liability.totalLiabilityPaise();
            newestBalanceObsMs = Math.max(newestBalanceObsMs, liability.asOfMs());
        }

        // 3. Background salary estimate (internal only, NEVER shown on widget or added to available balance)
        CommitmentModels.SalaryEstimate salaryEstimate = SalaryDetector.detect(dedupedMessages, spending, safeDaily, safeAdj, zone);

        // 4. Collect and unify commitment definitions (manual commits + expectedemi + DueReminder + recurring)
        var candidates = collectCommitments(dedupedMessages, spending, safeDaily, period, today, zone);

        // 5. Match candidate payments & prevent double deductions (cards, duplicate SMS, transfers, partial pay)
        var resolvedCommitments = new ArrayList<CommitmentModels.CommitmentRecord>();
        var excludedItems = new ArrayList<CommitmentModels.ExcludedOrPaidItem>();
        var uncertainMap = new LinkedHashMap<String, List<CommitmentModels.CandidatePayment>>();
        var usedPaymentFingerprints = new HashSet<String>();

        long totalEmiPaise = 0L;
        long totalUtilityPaise = 0L;
        long totalSubPaise = 0L;

        // First collect user-explicitly claimed payment fingerprints so automatic matching won't steal them.
        var preClaimed = collectPreClaimedFingerprints(candidates, safeDaily, period);

        for (var draft : candidates) {
            var res = reconcileCommitment(
                draft, dedupedMessages, spending, safeDaily, safeAdj, period, today, zone,
                preClaimed, usedPaymentFingerprints
            );
            CommitmentModels.CommitmentRecord finalRec = res.record();
            resolvedCommitments.add(finalRec);
            if (!res.uncertain().isEmpty()) {
                uncertainMap.put(finalRec.id(), Collections.unmodifiableList(res.uncertain()));
            }
            if (finalRec.includedInTotal() && finalRec.remainingUnpaidPaise() > 0L) {
                switch (finalRec.category()) {
                    case EMI_LOAN -> totalEmiPaise += finalRec.remainingUnpaidPaise();
                    case UTILITY -> totalUtilityPaise += finalRec.remainingUnpaidPaise();
                    case SUBSCRIPTION -> totalSubPaise += finalRec.remainingUnpaidPaise();
                }
            } else if (!finalRec.includedInTotal() || finalRec.status() == CommitmentModels.CommitmentStatus.PAID
                    || finalRec.status() == CommitmentModels.CommitmentStatus.SKIPPED || finalRec.cardFinanced()) {
                String ref = finalRec.linkedPaymentIds().isEmpty() ? finalRec.sourceRef() : String.join(", ", finalRec.linkedPaymentIds());
                excludedItems.add(new CommitmentModels.ExcludedOrPaidItem(
                    finalRec.id(), finalRec.title(), finalRec.amountPaise(),
                    finalRec.category().label, finalRec.reason(), ref
                ));
            }
        }

        // Surface own-account transfers excluded from commitments/spending for transparency on Deductions screen.
        for (var row : spending.allRows()) {
            var m = row.message();
            if (row.flowType() == FlowType.TRANSFER && !FinanceSms.cardPayment(m.body)
                    && YearMonth.from(Instant.ofEpochMilli(m.date).atZone(zone)).equals(period)) {
                long amt = m.transaction() == null ? 0L : CategorySplit.paise(m.transaction().amount);
                if (amt > 0L) {
                    String title = DailyLedger.vendor(m);
                    excludedItems.add(new CommitmentModels.ExcludedOrPaidItem(
                        "xfer:" + m.fingerprint(),
                        title.isEmpty() ? "Own-Account Transfer" : title,
                        amt,
                        "Transfer",
                        "Excluded Transfer Between Own Accounts",
                        m.fingerprint()
                    ));
                }
            }
        }

        long totalCommitmentsPaise = totalEmiPaise + totalCardPaise + totalUtilityPaise + totalSubPaise;
        long availablePaise = hasBankBalance ? (totalBankPaise - totalCommitmentsPaise) : 0L;
        boolean shortfall = hasBankBalance && availablePaise < 0L;

        boolean staleData = hasBankBalance && newestBalanceObsMs > 0L && (nowMs - newestBalanceObsMs) > STALE_THRESHOLD_MS;
        String warning = "";
        if (!hasBankBalance) {
            warning = "No Bank Balance SMS Found Yet. Connect SMS or Enter Your Balance Manually.";
        } else if (staleData) {
            warning = "Latest Balance Observation Is Over 14 Days Old; Available Figure May Be Stale.";
        }

        resolvedCommitments.sort(Comparator
            .comparing((CommitmentModels.CommitmentRecord r) -> !r.includedInTotal())
            .thenComparing(r -> r.dueDate() == null ? LocalDate.MAX : r.dueDate())
            .thenComparing(CommitmentModels.CommitmentRecord::title));

        return new CommitmentModels.CommitmentsSnapshot(
            period,
            periodLabel,
            hasBankBalance,
            overallBalanceKind,
            totalBankPaise,
            totalEmiPaise,
            totalCardPaise,
            totalUtilityPaise,
            totalSubPaise,
            totalCommitmentsPaise,
            availablePaise,
            shortfall,
            staleData,
            warning,
            nowMs,
            Collections.unmodifiableList(bankAccounts),
            Collections.unmodifiableList(cards),
            Collections.unmodifiableList(resolvedCommitments),
            Collections.unmodifiableList(excludedItems),
            Collections.unmodifiableMap(uncertainMap),
            salaryEstimate
        );
    }

    // ---- Card Configuration & Liability Calculation ----

    record CardSettings(boolean configured, int closeDay, int dueDay) {}

    private static boolean isCardHidden(CardAccounts.Id id, Set<String> hiddenKeys) {
        if (id == null || hiddenKeys == null || hiddenKeys.isEmpty()) return false;
        return hiddenKeys.contains(id.toString()) || hiddenKeys.contains(id.issuer() + "|" + id.lastFour());
    }

    private static CardSettings findCardSettings(CardAccounts.Id id, Map<String, CardSettings> map) {
        if (id == null || map == null) return null;
        CardSettings direct = map.get(id.toString());
        if (direct != null) return direct;
        return map.get(id.issuer() + "|" + id.lastFour());
    }

    private static CommitmentModels.CardLiability computeCardLiability(
            CardAccounts.Account card,
            CardSettings cfg,
            LocalDate today,
            ZoneId zone
    ) {
        String cardId = card.id().issuer() + "|" + card.id().lastFour();
        String label = card.id().issuer() + " · •••• " + card.id().lastFour();

        var out = card.outstanding();
        var stmt = card.statement();
        long stmtPaise = stmt == null ? 0L : CategorySplit.paise(stmt.amount());
        long repOutPaise = out == null ? 0L : CategorySplit.paise(out.amount());

        long basePaise;
        long baseTimeMs;
        String baseDesc;
        CommitmentModels.BalanceSourceKind baseKind;

        if (out != null && (stmt == null || out.source().date >= stmt.source().date)) {
            basePaise = repOutPaise;
            baseTimeMs = out.source().date;
            baseDesc = "Reported Outstanding";
            baseKind = CommitmentModels.BalanceSourceKind.REPORTED;
        } else if (stmt != null) {
            basePaise = stmtPaise;
            baseTimeMs = stmt.source().date;
            baseDesc = CardAccounts.isBillOffer(stmt.source().body) ? "Quoted Statement" : "Statement Balance";
            baseKind = CommitmentModels.BalanceSourceKind.REPORTED;
        } else {
            basePaise = 0L;
            baseTimeMs = 0L;
            baseDesc = "Unbilled Card Charges";
            baseKind = CommitmentModels.BalanceSourceKind.ESTIMATED;
        }

        String baseFp = out != null && (stmt == null || out.source().date >= stmt.source().date)
            ? out.source().fingerprint()
            : (stmt != null ? stmt.source().fingerprint() : "");

        long postCharges = 0L;
        long postRepayments = 0L;
        long postRefunds = 0L;
        long latestEventMs = baseTimeMs;

        for (var event : card.events()) {
            var msg = event.message();
            if (msg == null || msg.transaction() == null) continue;
            if (!baseFp.isEmpty() && baseFp.equals(msg.fingerprint())) continue;
            // Timing rule: transactions occurring/received at or before baseline SMS are already baked into baseline.
            if (baseTimeMs > 0L && msg.date <= baseTimeMs) continue;

            latestEventMs = Math.max(latestEventMs, msg.date);
            long absPaise = CategorySplit.paise(event.amount().abs());
            if (msg.transaction().kind == FinanceSms.Kind.TRANSFER && FinanceSms.cardPayment(msg.body)) {
                postRepayments += absPaise;
            } else if (msg.transaction().kind == FinanceSms.Kind.REFUND) {
                postRefunds += absPaise;
            } else if (msg.transaction().kind == FinanceSms.Kind.EXPENSE) {
                postCharges += absPaise;
            }
        }

        // Also respect CardBillingSummary closing-day configured repayments when statement baseline predates closing payments.
        if (stmt != null && out == null && cfg != null && cfg.configured() && postRepayments == 0L) {
            var summary = CardBillingSummary.from(card, today, zone, true, cfg.closeDay(), cfg.dueDay());
            if (summary.paid() != null && summary.paid().signum() > 0) {
                postRepayments = Math.max(postRepayments, CategorySplit.paise(summary.paid()));
            }
        }

        long totalPaise = Math.max(0L, basePaise + postCharges - postRepayments - postRefunds);
        CommitmentModels.BalanceSourceKind finalKind = (baseTimeMs == 0L || postCharges > 0L || postRepayments > 0L || postRefunds > 0L)
            ? CommitmentModels.BalanceSourceKind.ESTIMATED
            : baseKind;

        String reason = baseDesc + ((postCharges > 0L || postRepayments > 0L || postRefunds > 0L)
            ? " Adjusted For Subsequent Card Activity"
            : "");

        return new CommitmentModels.CardLiability(
            cardId, label, totalPaise, stmtPaise, repOutPaise,
            postCharges, postRepayments, postRefunds, finalKind, latestEventMs, reason
        );
    }

    // ---- Deduplicating Messages ----

    private static List<Ledger.Message> deduplicateMessages(List<Ledger.Message> messages, FinanceAdjustments adjustments) {
        var out = new ArrayList<Ledger.Message>(messages.size());
        var seenFps = new HashSet<String>();
        var seenRefs = new HashSet<String>();
        var recentKeys = new HashMap<String, List<Long>>();
        for (var m : messages) {
            if (m == null) continue;
            String fp = m.fingerprint();
            if (!seenFps.add(fp)) continue;
            if (adjustments != null && adjustments.duplicates().contains(fp)) continue;
            var tx = m.transaction();
            if (tx != null && tx.amount != null && tx.kind != FinanceSms.Kind.BILL) {
                var refMatcher = REFERENCE.matcher(m.body);
                if (refMatcher.find()) {
                    String bank = BankBalances.bankFor(m);
                    String refKey = tx.kind + "|" + (bank == null ? "" : bank) + "|"
                        + refMatcher.group(1).toUpperCase(Locale.ROOT) + "|" + tx.amount.stripTrailingZeros().toPlainString();
                    if (!seenRefs.add(refKey)) continue;
                } else {
                    String merchant = DailyLedger.key(DailyLedger.vendor(m));
                    String nearKey = tx.kind + "|" + (BankBalances.bankFor(m) == null ? "" : BankBalances.bankFor(m))
                        + "|" + merchant + "|" + tx.amount.stripTrailingZeros().toPlainString();
                    var times = recentKeys.computeIfAbsent(nearKey, k -> new ArrayList<>());
                    boolean nearDup = false;
                    for (long prevMs : times) {
                        if (Math.abs(prevMs - m.date) <= 2L * 3_600_000L) {
                            nearDup = true;
                            break;
                        }
                    }
                    if (nearDup) continue;
                    times.add(m.date);
                }
            }
            out.add(m);
        }
        return out;
    }

    // ---- Commitment Collection & Merging ----

    private record DraftCommitment(
        String id,
        CommitmentModels.CommitmentCategory category,
        String title,
        String merchantKey,
        long amountPaise,
        LocalDate dueDate,
        YearMonth instancePeriod,
        String accountHint,
        String sourceRef,
        CommitmentModels.CommitmentRecurrence recurrence,
        boolean estimated,
        boolean overdue,
        boolean explicitDefinition
    ) {}

    private static List<DraftCommitment> collectCommitments(
            List<Ledger.Message> messages,
            SpendingLedger spending,
            DailyLedger daily,
            YearMonth period,
            LocalDate today,
            ZoneId zone
    ) {
        var drafts = new LinkedHashMap<String, DraftCommitment>();
        LocalDate monthStart = period.atDay(1);

        // 1. User-created commitments (`commit:*`)
        for (String key : new TreeSet<>(daily.keys())) {
            if (!key.startsWith(KEY_COMMIT)) continue;
            String id = key.substring(KEY_COMMIT.length());
            if ("balance_override".equals(id) || id.startsWith("balance_override:")) continue;
            DraftCommitment parsed = parseCommitEntry(id, daily.get(key));
            if (parsed == null) continue;
            materializeForPeriod(parsed, daily, period, today, drafts);
        }

        // 2. Existing `expectedemi:<uuid>` rules
        for (String key : new TreeSet<>(daily.keys())) {
            if (!key.startsWith("expectedemi:")) continue;
            String uuid = key.substring("expectedemi:".length());
            String[] fields = daily.get(key).split("\\|", -1);
            if (fields.length < 3) continue;
            try {
                String lender = fields[0].trim();
                long amtPaise = CategorySplit.paise(new BigDecimal(fields[1].trim()));
                int dueDay = Integer.parseInt(fields[2].trim());
                if (lender.isEmpty() || amtPaise <= 0L || dueDay < 1 || dueDay > 31) continue;
                String baseId = "cemi_" + uuid;
                LocalDate due = period.atDay(Math.min(period.lengthOfMonth(), dueDay));
                var d = new DraftCommitment(
                    baseId, CommitmentModels.CommitmentCategory.EMI_LOAN,
                    unescape(lender), PayeeRule.normalizeKey(lender),
                    amtPaise, due, period, "", "expectedemi:" + uuid,
                    CommitmentModels.CommitmentRecurrence.MONTHLY, false,
                    due.isBefore(today), true
                );
                applyGlobalAndMonthOverridesAndPut(d, daily, period, drafts);
            } catch (Exception failure) { SafeLog.failure("CommitmentEngine-site-464", failure);}
        }

        // 3. Existing `DueReminder` SMS reminders & `manualbill:*`
        for (var rem : DueReminder.all(messages, daily)) {
            if (rem.paise() <= 0L) continue;
            LocalDate dueDay = rem.at().toLocalDate();
            // Skip future months beyond the active reservation period; retain current month & unpaid overdue.
            if (YearMonth.from(dueDay).isAfter(period)) continue;
            boolean closedLegacy = rem.closed(daily);
            if (dueDay.isBefore(monthStart) && closedLegacy) continue;

            CommitmentModels.CommitmentCategory cat = classifyReminderCategory(rem);
            long cleanPaise = extractInstalmentPaise(rem);
            String title = rem.label();
            String merchantKey = rem.message() != null
                ? PayeeRule.normalizeKey(rem.message())
                : PayeeRule.normalizeKey(title);
            if (merchantKey.isEmpty()) merchantKey = DailyLedger.key(title);

            // Prevent double-deducting an EMI reminder + matching confirmed manual/expectedemi obligation
            if (hasOverlappingObligation(drafts.values(), cat, merchantKey, cleanPaise, period)) {
                continue;
            }

            String id = rem.message() != null ? "cdue_" + rem.id() : "cmanbill_" + rem.id();
            boolean isOverdue = dueDay.isBefore(today);
            var d = new DraftCommitment(
                id, cat, title, merchantKey, cleanPaise, dueDay,
                YearMonth.from(dueDay).isBefore(period) ? period : YearMonth.from(dueDay),
                rem.message() != null ? BankBalances.accountLabel(rem.message(), daily) : "",
                rem.message() != null ? "sms:" + rem.id() : "manualbill:" + rem.id(),
                CommitmentModels.CommitmentRecurrence.ONE_TIME,
                false, isOverdue, true
            );
            applyGlobalAndMonthOverridesAndPut(d, daily, period, drafts);
        }

        // 4. Recurring Utilities / Subscriptions / EMIs detected from historical debits (>= 2 months)
        var detectedRecurring = detectRecurringFromHistory(spending, daily, period, today, zone);
        for (var d : detectedRecurring) {
            if (hasOverlappingObligation(drafts.values(), d.category(), d.merchantKey(), d.amountPaise(), period)) {
                continue;
            }
            applyGlobalAndMonthOverridesAndPut(d, daily, period, drafts);
        }

        return new ArrayList<>(drafts.values());
    }

    private static void materializeForPeriod(
            DraftCommitment base,
            DailyLedger daily,
            YearMonth period,
            LocalDate today,
            Map<String, DraftCommitment> out
    ) {
        if (base.recurrence() == CommitmentModels.CommitmentRecurrence.ONE_TIME) {
            if (base.dueDate() != null && YearMonth.from(base.dueDate()).isAfter(period)) return;
            var d = new DraftCommitment(
                base.id(), base.category(), base.title(), base.merchantKey(), base.amountPaise(),
                base.dueDate(), period, base.accountHint(), base.sourceRef(),
                base.recurrence(), base.estimated(),
                base.dueDate() != null && base.dueDate().isBefore(today), true
            );
            applyGlobalAndMonthOverridesAndPut(d, daily, period, out);
            return;
        }

        YearMonth anchorMonth = base.dueDate() != null ? YearMonth.from(base.dueDate()) : period;
        if (anchorMonth.isAfter(period)) return;
        int day = base.dueDate() == null ? 1 : base.dueDate().getDayOfMonth();
        LocalDate curDue = period.atDay(Math.min(period.lengthOfMonth(), day));
        var cur = new DraftCommitment(
            base.id(), base.category(), base.title(), base.merchantKey(), base.amountPaise(),
            curDue, period, base.accountHint(), base.sourceRef(),
            CommitmentModels.CommitmentRecurrence.MONTHLY, base.estimated(), false, true
        );
        applyGlobalAndMonthOverridesAndPut(cur, daily, period, out);

        // If user created an explicit monthly commitment prior to this period and previous month wasn't closed/skipped,
        // carry one overdue monthly instance forward so month rollover never silently drops unpaid obligations.
        if (anchorMonth.isBefore(period)) {
            YearMonth prev = period.minusMonths(1);
            String ovKeyPrev = KEY_COMMIT_OV + base.id() + ":" + prev;
            if (!daily.get("emipaid:" + base.id().replaceFirst("^cemi_", "") + ":" + prev).isEmpty()
                    || "1".equals(daily.get(KEY_COMMIT_SKIP + base.id() + ":" + prev))
                    || daily.get(ovKeyPrev).startsWith("v1|PAID|")
                    || daily.get(ovKeyPrev).startsWith("v1|SKIPPED|")) {
                return;
            }
            String prevInstId = base.id() + "::" + prev;
            LocalDate prevDue = prev.atDay(Math.min(prev.lengthOfMonth(), day));
            var prevDraft = new DraftCommitment(
                prevInstId, base.category(), base.title() + " (" + prev.format(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)) + ")",
                base.merchantKey(), base.amountPaise(), prevDue, prev, base.accountHint(), base.sourceRef(),
                CommitmentModels.CommitmentRecurrence.ONE_TIME, base.estimated(), true, true
            );
            applyGlobalAndMonthOverridesAndPut(prevDraft, daily, prev, out);
        }
    }

    private static List<DraftCommitment> detectRecurringFromHistory(
            SpendingLedger spending,
            DailyLedger daily,
            YearMonth period,
            LocalDate today,
            ZoneId zone
    ) {
        var result = new ArrayList<DraftCommitment>();
        if (spending == null) return result;
        var byMerchant = new HashMap<String, List<SpendingLedger.ResolvedRow>>();
        for (var r : spending.allRows()) {
            var m = r.message();
            if (m == null || m.transaction() == null) continue;
            if (m.transaction().kind != FinanceSms.Kind.EXPENSE && m.transaction().kind != FinanceSms.Kind.TRANSFER) continue;
            if (r.flowType() == FlowType.EXCLUDED || r.flowType() == FlowType.NOT_ME) continue;
            if (FinanceSms.cardPayment(m.body)) continue;
            if (r.flowType() == FlowType.TRANSFER && !isLoanOrEmiText(m.body)) continue;

            CommitmentModels.CommitmentCategory cat = classifyTransactionCategory(r);
            if (cat == null) continue;
            String mKey = PayeeRule.normalizeKey(m);
            if (mKey.isEmpty() || "self".equals(mKey)) continue;
            byMerchant.computeIfAbsent(cat.name() + "|" + mKey, k -> new ArrayList<>()).add(r);
        }

        for (var entry : byMerchant.entrySet()) {
            var list = entry.getValue();
            if (list.size() < 2) continue;
            list.sort(Comparator.comparingLong(r -> r.message().date));

            var byMonth = new TreeMap<YearMonth, List<SpendingLedger.ResolvedRow>>();
            for (var r : list) {
                YearMonth ym = YearMonth.from(Instant.ofEpochMilli(r.message().date).atZone(zone));
                byMonth.computeIfAbsent(ym, k -> new ArrayList<>()).add(r);
            }
            if (byMonth.size() < 2) continue;

            // Check historical months before current period (or at least 2 distinct months in last 6 months).
            var recentMonths = new ArrayList<YearMonth>();
            for (var ym : byMonth.keySet()) {
                if (!ym.isBefore(period.minusMonths(5)) && ym.isBefore(period)) {
                    recentMonths.add(ym);
                }
            }
            // Also detect when history has 2+ months total even outside 5 months if latest was last month.
            if (recentMonths.size() < 2) continue;

            var amounts = new ArrayList<Long>();
            var days = new ArrayList<Integer>();
            String sampleDisplay = "";
            String sampleHint = "";
            CommitmentModels.CommitmentCategory cat = null;
            String merchantKey = "";
            for (var ym : recentMonths) {
                var row = byMonth.get(ym).get(0);
                long paise = CategorySplit.paise(row.message().transaction().amount);
                if (paise <= 0L) continue;
                amounts.add(paise);
                days.add(Instant.ofEpochMilli(row.message().date).atZone(zone).getDayOfMonth());
                sampleDisplay = !row.merchantDisplay().isEmpty() ? row.merchantDisplay() : DailyLedger.vendor(row.message());
                if (sampleHint.isEmpty()) sampleHint = BankBalances.accountLabel(row.message(), daily);
                if (cat == null) cat = classifyTransactionCategory(row);
                merchantKey = PayeeRule.normalizeKey(row.message());
            }
            if (amounts.size() < 2 || cat == null || merchantKey.isEmpty()) continue;

            Collections.sort(amounts);
            Collections.sort(days);
            long medianPaise = amounts.get(amounts.size() / 2);
            int medianDay = days.get(days.size() / 2);

            boolean consistent = true;
            for (long amt : amounts) {
                if (Math.abs(amt - medianPaise) * 100L > medianPaise * 30L) {
                    consistent = false;
                    break;
                }
            }
            if (!consistent) continue;

            LocalDate dueDate = period.atDay(Math.min(period.lengthOfMonth(), medianDay));
            String id = "crec_" + cat.name().toLowerCase(Locale.ROOT) + "_" + sanitizeId(merchantKey);
            String title = sampleDisplay.isEmpty() ? merchantKey : sampleDisplay;
            result.add(new DraftCommitment(
                id, cat, title, merchantKey, medianPaise, dueDate, period,
                sampleHint, "recurring:" + merchantKey,
                CommitmentModels.CommitmentRecurrence.MONTHLY, true,
                dueDate.isBefore(today), false
            ));
        }
        return result;
    }

    private static void applyGlobalAndMonthOverridesAndPut(
            DraftCommitment draft,
            DailyLedger daily,
            YearMonth period,
            Map<String, DraftCommitment> out
    ) {
        DraftCommitment adjusted = applyOverride(draft, daily.get(KEY_COMMIT_OV + draft.id() + ":global"));
        adjusted = applyOverride(adjusted, daily.get(KEY_COMMIT_OV + adjusted.id() + ":" + period));
        out.put(adjusted.id(), adjusted);
    }

    private static DraftCommitment applyOverride(DraftCommitment base, String raw) {
        if (raw == null || raw.isEmpty() || !raw.startsWith("v1|")) return base;
        String[] p = raw.split("\\|", -1);
        if (p.length < 6) return base;
        try {
            String statusStr = p[1];
            long amt = Long.parseLong(p[2]);
            LocalDate due = p[3].isEmpty() ? base.dueDate() : LocalDate.parse(p[3]);
            CommitmentModels.CommitmentCategory cat = p[4].isEmpty()
                ? base.category()
                : CommitmentModels.CommitmentCategory.valueOf(p[4]);
            String title = p[5].isEmpty() ? base.title() : unescape(p[5]);
            boolean est = statusStr.isEmpty() ? false : "ESTIMATED".equals(statusStr);
            long finalAmt = amt >= 0L ? amt : base.amountPaise();
            return new DraftCommitment(
                base.id(), cat, title, base.merchantKey(), finalAmt, due,
                base.instancePeriod(), base.accountHint(), base.sourceRef(),
                base.recurrence(), est, base.overdue(), base.explicitDefinition() || amt >= 0L || !p[5].isEmpty()
            );
        } catch (Exception failure) { SafeLog.failure("CommitmentEngine-site-689", failure);
            return base;
        }
    }

    // ---- Matching Payments & Resolving Status ----

    private record ReconcileResult(CommitmentModels.CommitmentRecord record, List<CommitmentModels.CandidatePayment> uncertain) {}

    private static Set<String> collectPreClaimedFingerprints(
            List<DraftCommitment> drafts,
            DailyLedger daily,
            YearMonth period
    ) {
        var claimed = new HashSet<String>();
        for (var d : drafts) {
            String baseId = baseIdOf(d.id());
            String payRaw = daily.get(KEY_COMMIT_PAY + baseId + ":" + d.instancePeriod());
            if (!payRaw.isEmpty() && payRaw.startsWith("v1|")) {
                String[] parts = payRaw.split("\\|", -1);
                if (parts.length >= 3 && !parts[2].isEmpty()) {
                    for (String fp : parts[2].split(",")) {
                        if (!fp.isEmpty()) claimed.add(fp);
                    }
                }
            }
            if (d.id().startsWith("cdue_") || d.id().startsWith("cmanbill_")) {
                String remId = d.id().startsWith("cdue_") ? d.id().substring(5) : d.id().substring(9);
                String matchFp = daily.get("billmatch:" + remId);
                if (!matchFp.isEmpty()) claimed.add(matchFp);
            }
        }
        return claimed;
    }

    private static ReconcileResult reconcileCommitment(
            DraftCommitment draft,
            List<Ledger.Message> messages,
            SpendingLedger spending,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            YearMonth period,
            LocalDate today,
            ZoneId zone,
            Set<String> preClaimed,
            Set<String> usedAutoMatches
    ) {
        String id = draft.id();
        String baseId = baseIdOf(id);
        YearMonth targetPeriod = draft.instancePeriod();
        boolean skipped = "1".equals(daily.get(KEY_COMMIT_SKIP + baseId + ":" + targetPeriod));

        String ovRaw = daily.get(KEY_COMMIT_OV + baseId + ":" + targetPeriod);
        CommitmentModels.CommitmentStatus explicitStatus = null;
        if (ovRaw.startsWith("v1|")) {
            String[] p = ovRaw.split("\\|", -1);
            if (p.length >= 2 && !p[1].isEmpty()) {
                try { explicitStatus = CommitmentModels.CommitmentStatus.valueOf(p[1]); }
                catch (IllegalArgumentException ignored) { /* Expected malformed optional input; preserve the existing fallback. */}
            }
        }
        if (explicitStatus == CommitmentModels.CommitmentStatus.SKIPPED) skipped = true;

        if (skipped) {
            var rec = new CommitmentModels.CommitmentRecord(
                id, draft.category(), draft.title(), draft.merchantKey(),
                draft.amountPaise(), draft.dueDate(), draft.accountHint(), draft.sourceRef(),
                draft.recurrence(), CommitmentModels.CommitmentStatus.SKIPPED,
                Collections.emptyList(), 0L, 0L, draft.estimated(), false, draft.overdue(),
                false, "Skipped For " + PERIOD_LABEL.format(targetPeriod), Collections.emptyList()
            );
            return new ReconcileResult(rec, Collections.emptyList());
        }

        // Gather explicit linked payments from commitpay, billmatch, emipaid, paid:<id>.
        var linkedFps = new LinkedHashSet<String>();
        long manualPaidOverridePaise = 0L;
        String commitPayRaw = daily.get(KEY_COMMIT_PAY + baseId + ":" + targetPeriod);
        if (commitPayRaw.startsWith("v1|")) {
            String[] p = commitPayRaw.split("\\|", -1);
            if (p.length >= 3) {
                try { manualPaidOverridePaise = Math.max(0L, Long.parseLong(p[1])); } catch (NumberFormatException ignored) { /* Expected malformed optional input; preserve the existing fallback. */}
                if (!p[2].isEmpty()) {
                    for (String fp : p[2].split(",")) if (!fp.isEmpty()) linkedFps.add(fp);
                }
            }
        }
        if (id.startsWith("cdue_") || id.startsWith("cmanbill_")) {
            String remId = id.startsWith("cdue_") ? id.substring(5) : id.substring(9);
            String billMatch = daily.get("billmatch:" + remId);
            if (!billMatch.isEmpty()) linkedFps.add(billMatch);
            if (daily.on("paid", remId) && explicitStatus == null) {
                explicitStatus = CommitmentModels.CommitmentStatus.PAID;
            }
        }
        if (baseId.startsWith("cemi_")) {
            String uuid = baseId.substring(5);
            if (!daily.get("emipaid:" + uuid + ":" + targetPeriod).isEmpty() && explicitStatus == null) {
                explicitStatus = CommitmentModels.CommitmentStatus.PAID;
            }
        }

        long linkedBankPaidPaise = 0L;
        boolean cardFinanced = false;
        var rowByFp = new HashMap<String, SpendingLedger.ResolvedRow>();
        for (var r : spending.allRows()) rowByFp.put(r.message().fingerprint(), r);

        for (String fp : linkedFps) {
            var r = rowByFp.get(fp);
            if (r == null || r.message().transaction() == null) continue;
            long amt = CategorySplit.paise(r.message().transaction().amount);
            if (r.creditCard()) {
                cardFinanced = true;
            }
            linkedBankPaidPaise += amt;
        }

        var uncertain = new ArrayList<CommitmentModels.CandidatePayment>();
        if (linkedFps.isEmpty() && explicitStatus != CommitmentModels.CommitmentStatus.PAID && spending != null) {
            LocalDate windowStart = draft.dueDate() != null
                ? minDate(targetPeriod.atDay(1), draft.dueDate().minusDays(10))
                : targetPeriod.atDay(1);
            LocalDate windowEnd = targetPeriod.atEndOfMonth().plusDays(3);

            SpendingLedger.ResolvedRow bestExact = null;
            SpendingLedger.ResolvedRow bestPartial = null;

            for (var r : spending.allRows()) {
                var m = r.message();
                var tx = m.transaction();
                if (tx == null || tx.amount == null) continue;
                if (tx.kind != FinanceSms.Kind.EXPENSE && tx.kind != FinanceSms.Kind.TRANSFER) continue;
                if (FinanceSms.cardPayment(m.body)) continue;
                if (r.flowType() == FlowType.NOT_ME || r.flowType() == FlowType.EXCLUDED) continue;
                if (r.flowType() == FlowType.TRANSFER && draft.category() != CommitmentModels.CommitmentCategory.EMI_LOAN) {
                    // Own-account transfers cannot auto-settle utilities/subscriptions.
                    if (!isLoanOrEmiText(m.body)) continue;
                }

                String fp = m.fingerprint();
                if (preClaimed.contains(fp) || usedAutoMatches.contains(fp)) continue;
                if ("1".equals(daily.get(KEY_COMMIT_REJ + baseId + ":" + fp))) continue;

                LocalDate txDay = Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
                if (txDay.isBefore(windowStart) || txDay.isAfter(windowEnd)) continue;

                long txPaise = CategorySplit.paise(tx.amount);
                boolean merchantMatch = merchantsOverlap(draft.merchantKey(), draft.title(), m);
                boolean amountMatch = Math.abs(txPaise - draft.amountPaise()) <= 100L; // Within ₹1 rounding.

                if (merchantMatch && amountMatch) {
                    if (bestExact == null || m.date > bestExact.message().date) bestExact = r;
                } else if (merchantMatch && txPaise > 0L && txPaise < draft.amountPaise()
                        && (r.flowType() == FlowType.SPEND || isLoanOrEmiText(m.body))) {
                    // Clear merchant partial payment in window
                    if (bestPartial == null || m.date > bestPartial.message().date) bestPartial = r;
                } else if (amountMatch || (merchantMatch && Math.abs(txPaise - draft.amountPaise()) * 100L <= draft.amountPaise() * 50L)) {
                    double conf = merchantMatch ? 0.65 : 0.45;
                    String mName = DailyLedger.vendor(m);
                    uncertain.add(new CommitmentModels.CandidatePayment(
                        fp, mName.isEmpty() ? m.sender : mName, txPaise, txDay,
                        r.creditCard() ? "Credit Card" : (r.methodName().isEmpty() ? "Bank/UPI" : r.methodName()),
                        r.creditCard(), r.flowType() == FlowType.TRANSFER, conf,
                        merchantMatch ? "Similar Merchant, Different Amount" : "Same Amount, Unconfirmed Payee"
                    ));
                }
            }

            if (bestExact != null) {
                linkedFps.add(bestExact.message().fingerprint());
                usedAutoMatches.add(bestExact.message().fingerprint());
                long amt = CategorySplit.paise(bestExact.message().transaction().amount);
                linkedBankPaidPaise += amt;
                if (bestExact.creditCard()) cardFinanced = true;
            } else if (bestPartial != null && draft.explicitDefinition()) {
                // Only auto-apply partial payment when merchant identity is confident on a confirmed commitment.
                linkedFps.add(bestPartial.message().fingerprint());
                usedAutoMatches.add(bestPartial.message().fingerprint());
                long amt = CategorySplit.paise(bestPartial.message().transaction().amount);
                linkedBankPaidPaise += amt;
                if (bestPartial.creditCard()) cardFinanced = true;
            }
        }

        long paidPaise = Math.max(linkedBankPaidPaise, manualPaidOverridePaise);
        CommitmentModels.CommitmentStatus finalStatus;
        long remainingUnpaid;
        boolean included;
        String reason;

        if (explicitStatus == CommitmentModels.CommitmentStatus.PAID) {
            paidPaise = Math.max(paidPaise, draft.amountPaise());
            remainingUnpaid = 0L;
            finalStatus = CommitmentModels.CommitmentStatus.PAID;
            included = false;
            reason = linkedFps.isEmpty()
                ? "Marked Paid Manually"
                : (cardFinanced ? "Paid By Credit Card (Included In Card Outstanding)" : "Paid · Reflected In Bank Balance");
        } else if (cardFinanced && paidPaise >= draft.amountPaise()) {
            remainingUnpaid = 0L;
            finalStatus = CommitmentModels.CommitmentStatus.PAID;
            included = false;
            reason = "Charged To Credit Card (Included In Card Outstanding)";
        } else if (paidPaise >= draft.amountPaise() && draft.amountPaise() > 0L) {
            remainingUnpaid = 0L;
            finalStatus = CommitmentModels.CommitmentStatus.PAID;
            included = false;
            reason = "Paid · Matched SMS Payment (Reflected In Balance)";
        } else if (paidPaise > 0L && paidPaise < draft.amountPaise()) {
            remainingUnpaid = Math.max(0L, draft.amountPaise() - paidPaise);
            finalStatus = draft.estimated() ? CommitmentModels.CommitmentStatus.ESTIMATED : CommitmentModels.CommitmentStatus.CONFIRMED;
            included = true;
            reason = "Partially Paid (" + MoneyFormat.wholePaise(paidPaise) + " Paid; " + MoneyFormat.wholePaise(remainingUnpaid) + " Remaining)";
        } else {
            remainingUnpaid = draft.amountPaise();
            finalStatus = explicitStatus != null ? explicitStatus
                : (draft.estimated() ? CommitmentModels.CommitmentStatus.ESTIMATED : CommitmentModels.CommitmentStatus.CONFIRMED);
            included = remainingUnpaid > 0L;
            reason = draft.overdue()
                ? "Overdue Unpaid Reserve"
                : (finalStatus == CommitmentModels.CommitmentStatus.ESTIMATED
                    ? "Estimated Recurring Charge"
                    : "Unpaid Reserve For " + PERIOD_LABEL.format(period));
        }

        var uncertainIds = new ArrayList<String>(uncertain.size());
        for (var u : uncertain) uncertainIds.add(u.fingerprint());

        var record = new CommitmentModels.CommitmentRecord(
            id, draft.category(), draft.title(), draft.merchantKey(),
            draft.amountPaise(), draft.dueDate(), draft.accountHint(), draft.sourceRef(),
            draft.recurrence(), finalStatus, new ArrayList<>(linkedFps),
            paidPaise, remainingUnpaid, draft.estimated(), cardFinanced,
            draft.overdue(), included, reason, Collections.unmodifiableList(uncertainIds)
        );
        return new ReconcileResult(record, uncertain);
    }

    // ---- DailyLedger Persistence Mutations ----

    static DailyLedger addManualCommitment(
            DailyLedger daily,
            CommitmentModels.CommitmentCategory category,
            String title,
            long amountPaise,
            LocalDate dueDate,
            CommitmentModels.CommitmentRecurrence recurrence,
            String accountHint
    ) {
        String id = "cman_" + UUID.randomUUID().toString().substring(0, 8);
        return saveManualOrUpdated(daily, id, category, title, amountPaise, dueDate, recurrence, accountHint, "manual:" + dueDate);
    }

    static DailyLedger saveManualOrUpdated(
            DailyLedger daily,
            String id,
            CommitmentModels.CommitmentCategory category,
            String title,
            long amountPaise,
            LocalDate dueDate,
            CommitmentModels.CommitmentRecurrence recurrence,
            String accountHint,
            String sourceRef
    ) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        String baseId = baseIdOf(id);
        String cleanTitle = title == null || title.trim().isEmpty() ? "Commitment" : title.trim();
        String mKey = PayeeRule.normalizeKey(cleanTitle);
        long safePaise = Math.max(0L, amountPaise);
        LocalDate safeDue = dueDate == null ? LocalDate.now() : dueDate;
        YearMonth ym = YearMonth.from(safeDue);

        if (baseId.startsWith("cman_")) {
            String encoded = "v1|" + category.name() + "|" + escape(cleanTitle) + "|" + escape(mKey)
                + "|" + safePaise + "|" + safeDue + "|" + recurrence.name()
                + "|" + escape(accountHint == null ? "" : accountHint) + "|" + escape(sourceRef == null ? "manual" : sourceRef);
            return base.with(KEY_COMMIT + baseId, encoded);
        }
        // Store global/month override for auto-detected, SMS reminder, or expectedemi entries so future imports preserve it!
        String ovValue = "v1|" + CommitmentModels.CommitmentStatus.CONFIRMED.name()
            + "|" + safePaise + "|" + safeDue + "|" + category.name() + "|" + escape(cleanTitle);
        DailyLedger next = base.with(KEY_COMMIT_OV + baseId + ":" + ym, ovValue)
            .with(KEY_COMMIT_OV + baseId + ":global", "v1|" + CommitmentModels.CommitmentStatus.CONFIRMED.name()
                + "|" + safePaise + "||" + category.name() + "|" + escape(cleanTitle));
        return next;
    }

    static DailyLedger markPaid(
            DailyLedger daily,
            CommitmentModels.CommitmentRecord record,
            YearMonth period,
            long paidPaise,
            String linkedFingerprint
    ) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        if (record == null) return base;
        String baseId = baseIdOf(record.id());
        YearMonth targetYm = extractPeriod(record.id(), period);

        var fps = new LinkedHashSet<>(record.linkedPaymentIds());
        if (linkedFingerprint != null && !linkedFingerprint.isEmpty()) fps.add(linkedFingerprint);

        boolean full = paidPaise <= 0L || paidPaise >= record.amountPaise();
        long finalPaid = full ? record.amountPaise() : Math.max(0L, paidPaise);
        String payVal = "v1|" + finalPaid + "|" + String.join(",", fps);

        DailyLedger next = base.with(KEY_COMMIT_PAY + baseId + ":" + targetYm, payVal)
            .with(KEY_COMMIT_SKIP + baseId + ":" + targetYm, "");
        if (full) {
            next = next.with(KEY_COMMIT_OV + baseId + ":" + targetYm,
                "v1|PAID|" + record.amountPaise() + "||" + record.category().name() + "|" + escape(record.title()));
        } else {
            next = next.with(KEY_COMMIT_OV + baseId + ":" + targetYm,
                "v1|CONFIRMED|" + record.amountPaise() + "||" + record.category().name() + "|" + escape(record.title()));
        }
        if (linkedFingerprint != null && !linkedFingerprint.isEmpty() && (baseId.startsWith("cdue_") || baseId.startsWith("cmanbill_"))) {
            String remId = baseId.startsWith("cdue_") ? baseId.substring(5) : baseId.substring(9);
            if (full) next = next.with("paid:" + remId, "1");
            next = next.with("billmatch:" + remId, linkedFingerprint);
        } else if (full && baseId.startsWith("cemi_")) {
            next = next.with("emipaid:" + baseId.substring(5) + ":" + targetYm, "1");
        }
        return next;
    }

    static DailyLedger setSkipped(DailyLedger daily, CommitmentModels.CommitmentRecord record, YearMonth period, boolean skipped) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        if (record == null) return base;
        String baseId = baseIdOf(record.id());
        YearMonth targetYm = extractPeriod(record.id(), period);
        DailyLedger next = base.with(KEY_COMMIT_SKIP + baseId + ":" + targetYm, skipped ? "1" : "");
        if (!skipped) {
            next = next.with(KEY_COMMIT_OV + baseId + ":" + targetYm, "")
                .with(KEY_COMMIT_PAY + baseId + ":" + targetYm, "");
            if (baseId.startsWith("cdue_") || baseId.startsWith("cmanbill_")) {
                String remId = baseId.startsWith("cdue_") ? baseId.substring(5) : baseId.substring(9);
                next = next.with("paid:" + remId, "").with("billmatch:" + remId, "");
            } else if (baseId.startsWith("cemi_")) {
                next = next.with("emipaid:" + baseId.substring(5) + ":" + targetYm, "");
            }
        }
        return next;
    }

    static DailyLedger rejectCandidate(DailyLedger daily, CommitmentModels.CommitmentRecord record, String candidateFp) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        if (record == null || candidateFp == null || candidateFp.isEmpty()) return base;
        return base.with(KEY_COMMIT_REJ + baseIdOf(record.id()) + ":" + candidateFp, "1");
    }

    static DailyLedger setManualBankBalance(DailyLedger daily, long paise, long nowMs) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        return base.with(KEY_MANUAL_BAL, CategorySplit.rupees(paise).toPlainString())
            .with(KEY_MANUAL_BAL + ":at", Long.toString(nowMs));
    }

    static DailyLedger clearManualBankBalance(DailyLedger daily) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        return base.with(KEY_MANUAL_BAL, "").with(KEY_MANUAL_BAL + ":at", "");
    }

    // ---- Helpers ----

    private static DraftCommitment parseCommitEntry(String id, String raw) {
        if (raw == null || !raw.startsWith("v1|")) return null;
        String[] p = raw.split("\\|", -1);
        if (p.length < 9) return null;
        try {
            var cat = CommitmentModels.CommitmentCategory.valueOf(p[1]);
            String title = unescape(p[2]);
            String mKey = unescape(p[3]);
            long paise = Long.parseLong(p[4]);
            LocalDate due = p[5].isEmpty() ? null : LocalDate.parse(p[5]);
            var rec = CommitmentModels.CommitmentRecurrence.valueOf(p[6]);
            String acct = unescape(p[7]);
            String src = unescape(p[8]);
            return new DraftCommitment(
                id, cat, title, mKey.isEmpty() ? PayeeRule.normalizeKey(title) : mKey,
                paise, due, YearMonth.now(), acct, src, rec, false, false, true
            );
        } catch (Exception failure) { SafeLog.failure("CommitmentEngine-site-1069", failure);
            return null;
        }
    }

    private static CommitmentModels.CommitmentCategory classifyReminderCategory(DueReminder rem) {
        String body = rem.message() == null ? "" : rem.message().body;
        String combined = (rem.label() + " " + body).toLowerCase(Locale.ROOT);
        if (EMI_LOAN_CUE.matcher(combined).find()) return CommitmentModels.CommitmentCategory.EMI_LOAN;
        if (SUBSCRIPTION_CUE.matcher(combined).find()) return CommitmentModels.CommitmentCategory.SUBSCRIPTION;
        return CommitmentModels.CommitmentCategory.UTILITY;
    }

    private static CommitmentModels.CommitmentCategory classifyTransactionCategory(SpendingLedger.ResolvedRow row) {
        var m = row.message();
        String body = m.body == null ? "" : m.body;
        String merchant = row.merchantDisplay() + " " + row.merchantKey();
        if (isLoanOrEmiText(merchant + " " + body)) return CommitmentModels.CommitmentCategory.EMI_LOAN;
        if (SUBSCRIPTION_CUE.matcher(merchant + " " + body).find()) return CommitmentModels.CommitmentCategory.SUBSCRIPTION;
        if (UTILITY_CUE.matcher(merchant + " " + body).find()) return CommitmentModels.CommitmentCategory.UTILITY;
        if (row.categoryPaise().containsKey("Loans & EMIs")) return CommitmentModels.CommitmentCategory.EMI_LOAN;
        if (row.categoryPaise().containsKey("Subscriptions")) return CommitmentModels.CommitmentCategory.SUBSCRIPTION;
        if (row.categoryPaise().containsKey("Utilities")) return CommitmentModels.CommitmentCategory.UTILITY;
        return null;
    }

    private static boolean isLoanOrEmiText(String body) {
        return body != null && EMI_LOAN_CUE.matcher(body).find();
    }

    private static long extractInstalmentPaise(DueReminder rem) {
        if (rem.message() != null && rem.message().body != null) {
            String body = rem.message().body;
            if (PRINCIPAL_CUE.matcher(body).find()) {
                Matcher em = EMI_AMOUNT_CUE.matcher(body);
                if (em.find()) {
                    try {
                        long val = CategorySplit.paise(new BigDecimal(em.group(1).replace(",", "")));
                        if (val > 0L) return val;
                    } catch (Exception failure) { SafeLog.failure("CommitmentEngine-site-1108", failure);}
                }
            }
        }
        return rem.paise();
    }

    private static boolean hasOverlappingObligation(
            Collection<DraftCommitment> existing,
            CommitmentModels.CommitmentCategory category,
            String merchantKey,
            long paise,
            YearMonth period
    ) {
        if (merchantKey == null || merchantKey.isEmpty()) return false;
        for (var e : existing) {
            if (!e.instancePeriod().equals(period)) continue;
            if (e.category() != category) continue;
            if (e.merchantKey().equals(merchantKey) || tokensOverlap(e.merchantKey(), merchantKey)) {
                long diff = Math.abs(e.amountPaise() - paise);
                if (paise <= 0L || e.amountPaise() <= 0L || diff * 100L <= Math.max(e.amountPaise(), paise) * 25L) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean merchantsOverlap(String merchantKey, String title, Ledger.Message m) {
        String msgKey = PayeeRule.normalizeKey(m);
        String vendorKey = DailyLedger.key(DailyLedger.vendor(m));
        String bodyLower = m.body == null ? "" : m.body.toLowerCase(Locale.ROOT);
        if (!merchantKey.isEmpty()) {
            if (merchantKey.equals(msgKey) || merchantKey.equals(vendorKey)) return true;
            if (tokensOverlap(merchantKey, msgKey) || tokensOverlap(merchantKey, vendorKey)) return true;
            if (merchantKey.length() >= 4 && bodyLower.contains(merchantKey)) return true;
        }
        String titleKey = DailyLedger.key(title == null ? "" : title);
        return !titleKey.isEmpty() && (tokensOverlap(titleKey, msgKey) || tokensOverlap(titleKey, vendorKey));
    }

    private static boolean tokensOverlap(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        String[] ta = a.split("[^a-z0-9]+");
        String[] tb = b.split("[^a-z0-9]+");
        for (String wa : ta) {
            if (wa.length() < 3 || "emi".equals(wa) || "bill".equals(wa) || "loan".equals(wa) || "ltd".equals(wa)) continue;
            for (String wb : tb) {
                if (wa.equals(wb)) return true;
            }
        }
        return false;
    }

    private static BigDecimal parseManualAmount(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return new BigDecimal(raw.trim().replace(",", ""));
        } catch (NumberFormatException ignored) { /* Expected malformed optional input; preserve the existing fallback. */
            return null;
        }
    }

    private static LocalDate minDate(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static String baseIdOf(String id) {
        int idx = id.indexOf("::");
        return idx < 0 ? id : id.substring(0, idx);
    }

    private static YearMonth extractPeriod(String id, YearMonth fallback) {
        int idx = id.indexOf("::");
        if (idx < 0) return fallback;
        try { return YearMonth.parse(id.substring(idx + 2)); }
        catch (Exception failure) { SafeLog.failure("CommitmentEngine-site-1185", failure); return fallback; }
    }

    private static String sanitizeId(String raw) {
        return raw.replaceAll("[^a-z0-9]+", "_");
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("|", "/").replace("\n", " ").replace("\r", "");
    }

    private static String unescape(String s) {
        return s == null ? "" : s;
    }
}
