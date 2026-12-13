package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure-JVM commitment collection, historical recurring detection, and monthly rollover materializer. */
final class RolloverCalculator {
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

    record DraftCommitment(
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

    private RolloverCalculator() {}

    static List<DraftCommitment> collectCommitments(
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
            if (!key.startsWith(CommitmentEngine.KEY_COMMIT)) continue;
            String id = key.substring(CommitmentEngine.KEY_COMMIT.length());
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
            } catch (Exception failure) {
                SafeLog.failure("CommitmentEngine-site-464", failure);
            }
        }

        // 3. Existing `DueReminder` SMS reminders & `manualbill:*`
        for (var rem : DueReminder.all(messages, daily)) {
            if (rem.paise() <= 0L) continue;
            LocalDate dueDay = rem.at().toLocalDate();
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

            if (DoubleDeductionResolver.hasOverlappingObligation(drafts.values(), cat, merchantKey, cleanPaise, period)) {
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
            if (DoubleDeductionResolver.hasOverlappingObligation(drafts.values(), d.category(), d.merchantKey(), d.amountPaise(), period)) {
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

        // Carry one overdue monthly instance forward so month rollover never silently drops unpaid obligations.
        if (anchorMonth.isBefore(period)) {
            YearMonth prev = period.minusMonths(1);
            String ovKeyPrev = CommitmentEngine.KEY_COMMIT_OV + base.id() + ":" + prev;
            if (!daily.get("emipaid:" + base.id().replaceFirst("^cemi_", "") + ":" + prev).isEmpty()
                    || "1".equals(daily.get(CommitmentEngine.KEY_COMMIT_SKIP + base.id() + ":" + prev))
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
            list.sort(Comparator.comparingLong(r -> Trip.effectiveMs(r.message(), zone)));

            var byMonth = new TreeMap<YearMonth, List<SpendingLedger.ResolvedRow>>();
            for (var r : list) {
                YearMonth ym = YearMonth.from(Trip.effectiveInstant(r.message(), zone).atZone(zone));
                byMonth.computeIfAbsent(ym, k -> new ArrayList<>()).add(r);
            }
            if (byMonth.size() < 2) continue;

            var recentMonths = new ArrayList<YearMonth>();
            for (var ym : byMonth.keySet()) {
                if (!ym.isBefore(period.minusMonths(5)) && ym.isBefore(period)) {
                    recentMonths.add(ym);
                }
            }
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
                days.add(Trip.effectiveInstant(row.message(), zone).atZone(zone).getDayOfMonth());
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

    static void applyGlobalAndMonthOverridesAndPut(
            DraftCommitment draft,
            DailyLedger daily,
            YearMonth period,
            Map<String, DraftCommitment> out
    ) {
        DraftCommitment adjusted = applyOverride(draft, daily.get(CommitmentEngine.KEY_COMMIT_OV + draft.id() + ":global"));
        adjusted = applyOverride(adjusted, daily.get(CommitmentEngine.KEY_COMMIT_OV + adjusted.id() + ":" + period));
        out.put(adjusted.id(), adjusted);
    }

    static DraftCommitment applyOverride(DraftCommitment base, String raw) {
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
            boolean est = !statusStr.isEmpty() && "ESTIMATED".equals(statusStr);
            long finalAmt = amt >= 0L ? amt : base.amountPaise();
            return new DraftCommitment(
                base.id(), cat, title, base.merchantKey(), finalAmt, due,
                base.instancePeriod(), base.accountHint(), base.sourceRef(),
                base.recurrence(), est, base.overdue(), base.explicitDefinition() || amt >= 0L || !p[5].isEmpty()
            );
        } catch (Exception failure) {
            SafeLog.failure("CommitmentEngine-site-689", failure);
            return base;
        }
    }

    static DraftCommitment parseCommitEntry(String id, String raw) {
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
        } catch (Exception failure) {
            SafeLog.failure("CommitmentEngine-site-1069", failure);
            return null;
        }
    }

    static CommitmentModels.CommitmentCategory classifyReminderCategory(DueReminder rem) {
        String body = rem.message() == null ? "" : rem.message().body;
        String combined = (rem.label() + " " + body).toLowerCase(Locale.ROOT);
        if (EMI_LOAN_CUE.matcher(combined).find()) return CommitmentModels.CommitmentCategory.EMI_LOAN;
        if (SUBSCRIPTION_CUE.matcher(combined).find()) return CommitmentModels.CommitmentCategory.SUBSCRIPTION;
        return CommitmentModels.CommitmentCategory.UTILITY;
    }

    static CommitmentModels.CommitmentCategory classifyTransactionCategory(SpendingLedger.ResolvedRow row) {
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

    static boolean isLoanOrEmiText(String body) {
        return body != null && EMI_LOAN_CUE.matcher(body).find();
    }

    static long extractInstalmentPaise(DueReminder rem) {
        if (rem.message() != null && rem.message().body != null) {
            String body = rem.message().body;
            if (PRINCIPAL_CUE.matcher(body).find()) {
                Matcher em = EMI_AMOUNT_CUE.matcher(body);
                if (em.find()) {
                    try {
                        long val = CategorySplit.paise(new BigDecimal(em.group(1).replace(",", "")));
                        if (val > 0L) return val;
                    } catch (Exception failure) {
                        SafeLog.failure("CommitmentEngine-site-1108", failure);
                    }
                }
            }
        }
        return rem.paise();
    }

    static BigDecimal parseManualAmount(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return new BigDecimal(raw.trim().replace(",", ""));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    static String baseIdOf(String id) {
        int idx = id.indexOf("::");
        return idx < 0 ? id : id.substring(0, idx);
    }

    static YearMonth extractPeriod(String id, YearMonth fallback) {
        int idx = id.indexOf("::");
        if (idx < 0) return fallback;
        try {
            return YearMonth.parse(id.substring(idx + 2));
        } catch (Exception failure) {
            SafeLog.failure("CommitmentEngine-site-1185", failure);
            return fallback;
        }
    }

    static String sanitizeId(String raw) {
        return raw.replaceAll("[^a-z0-9]+", "_");
    }

    static String escape(String s) {
        return s == null ? "" : s.replace("|", "/").replace("\n", " ").replace("\r", "");
    }

    static String unescape(String s) {
        return s == null ? "" : s;
    }
}
