package app.smsworkbench;

import android.content.Context;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Binds res/layout/screen_today.xml matching Redesign Page 1 and Section 7.1 rules. */
final class TodayScreenBinder {
    interface Callbacks {
        void openAccounts();
        void openPaydaySetup();
        void openPlan();
        void openPauseBeforeBuying();
        void openPausedItems();
        void openConnectSms();
        void openImportXml();
        void openDemo();
        void openMessage(Ledger.Message message);
        void resolveTransferHold(TransferDetector.Suggestion hold, FlowType chosenFlow);
        void resolveUnusualDebit(Ledger.Message message, FlowType chosenFlow);
        void dismissLargeUnlabeled(Ledger.Message message, boolean markNotSpend);
        void openTransactionDetails(Ledger.Message message);
        void markBillPaid(DueReminder bill);
        void dismissBillPrompt(String billId);
    }

    private static final DateTimeFormatter SHORT_DAY_DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter TIME_HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    private TodayScreenBinder() {}

    static boolean hasNeedsYou(
            Context context,
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            SpendingLedger spending,
            PaydayPlan.PaceSnapshot pace,
            LocalDate today,
            ZoneId zone,
            long nowMs
    ) {
        return pickNeedsYou(context, messages, daily, adjustments, spending, pace, today, zone, nowMs, null) != null;
    }

    private record NeedsYouSpec(
        String header,
        String title,
        String subtitle,
        String footer,
        List<NeedsYouCardView.Action> actions
    ) {}

    static View inflateAndBind(
            MainActivity activity,
            LinearLayout container,
            ThemeTokens theme,
            boolean archiveReady,
            boolean summaryReady,
            boolean demo,
            boolean showBalance,
            BankBalances.History selectedHistory,
            List<Ledger.Message> messages,
            List<CardAccounts.Account> cardAccounts,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            HomeActionSummary homeActions,
            HomeSnapshot snapshot,
            ZoneId zone,
            Callbacks cb
    ) {
        View root = LayoutInflater.from(activity).inflate(R.layout.screen_today, container, false);
        var todayDate = LocalDate.now(zone);
        long nowMs = System.currentTimeMillis();

        WorkbenchCardView emptyCard = root.findViewById(R.id.today_empty_card);
        LinearLayout balanceRow = root.findViewById(R.id.today_balance_row);
        MoneyTextView balanceText = root.findViewById(R.id.today_balance_text);
        ImageView balanceChev = root.findViewById(R.id.today_balance_chevron);
        WorkbenchCardView paceCard = root.findViewById(R.id.today_pace_card);
        LinearLayout setupBox = root.findViewById(R.id.today_pace_setup_container);
        LinearLayout liveBox = root.findViewById(R.id.today_pace_live_container);
        PaceRingView paceRing = root.findViewById(R.id.today_pace_ring);
        MoneyTextView paceAmount = root.findViewById(R.id.today_pace_amount);
        MoneyTextView paceSpent = root.findViewById(R.id.today_pace_spent);
        TextView paceStatusNote = root.findViewById(R.id.today_pace_status_note);
        View paceDivider = root.findViewById(R.id.today_pace_divider);
        TextView paceFooter = root.findViewById(R.id.today_pace_footer);
        Button paceEdit = root.findViewById(R.id.today_pace_edit);
        WorkbenchPrimaryButton setupBtn = root.findViewById(R.id.today_pace_setup_btn);
        NeedsYouCardView needsYouCard = root.findViewById(R.id.today_needs_you);
        WorkbenchCardView pauseCard = root.findViewById(R.id.today_pause_card);
        ImageView pauseIcon = root.findViewById(R.id.today_pause_icon);
        TextView pauseTitle = root.findViewById(R.id.today_pause_title);
        TextView pauseSub = root.findViewById(R.id.today_pause_sub);
        ImageView pauseChev = root.findViewById(R.id.today_pause_chevron);
        WorkbenchCardView savedCard = root.findViewById(R.id.today_saved_card);
        MoneyTextView savedAmount = root.findViewById(R.id.today_saved_amount);
        WorkbenchCardView billCard = root.findViewById(R.id.today_next_bill_card);
        FrameLayout billBadge = root.findViewById(R.id.today_bill_badge);
        ImageView billIcon = root.findViewById(R.id.today_bill_icon);
        MoneyTextView billTitle = root.findViewById(R.id.today_bill_title);
        TextView billSubtitle = root.findViewById(R.id.today_bill_subtitle);
        ImageView billChev = root.findViewById(R.id.today_bill_chevron);

        // Apply dynamic ThemeTokens cleanly
        balanceChev.setColorFilter(theme.muted());
        paceCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        paceDivider.setBackgroundColor(theme.divider());
        paceEdit.setTextColor(theme.accent());
        setupBtn.setVariant(WorkbenchPrimaryButton.Variant.ROSE, theme);
        pauseCard.setVariant(WorkbenchCardView.VARIANT_ROSE, theme);
        int onRose = theme.textOnAccent();
        pauseIcon.setColorFilter(onRose);
        pauseTitle.setTextColor(onRose);
        pauseSub.setTextColor((onRose & 0x00FFFFFF) | 0xCC000000);
        pauseChev.setColorFilter(onRose);
        savedCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        savedAmount.setTextColor(theme.income());
        billCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        billBadge.setBackground(ThemeAttrs.rounded(activity, theme.chip(), 14, 0));
        billIcon.setColorFilter(theme.lavender());
        billChev.setColorFilter(theme.muted());

        // Cold start before archiveReady & summaryReady
        if (!archiveReady && !summaryReady) {
            balanceRow.setVisibility(View.GONE);
            paceCard.setVisibility(View.GONE);
            pauseCard.setVisibility(View.GONE);
            emptyCard.setVisibility(View.VISIBLE);
            emptyCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            emptyCard.removeAllViews();
            if (snapshot != null) {
                var snapBal = new MoneyTextView(activity);
                snapBal.setText(showBalance ? snapshot.balanceText() + " in " + snapshot.accountLabel() : "₹ •••••• in " + snapshot.accountLabel());
                snapBal.setTextSize(16);
                snapBal.setTextColor(theme.ink());
                emptyCard.addView(snapBal);
                var syncing = new TextView(activity);
                syncing.setText("Refreshing Today's Pace From Local SMS…");
                syncing.setTextSize(13);
                syncing.setTextColor(theme.muted());
                syncing.setPadding(0, ThemeAttrs.dp(activity, 6), 0, 0);
                emptyCard.addView(syncing);
            } else {
                var title = new TextView(activity);
                title.setText("Loading Your Local Ledger");
                title.setTextSize(17);
                title.setTextColor(theme.ink());
                emptyCard.addView(title);
            }
            return root;
        }

        // Empty Inbox State (zero messages)
        if (archiveReady && messages.isEmpty() && !demo) {
            balanceRow.setVisibility(View.GONE);
            paceCard.setVisibility(View.GONE);
            pauseCard.setVisibility(View.GONE);
            emptyCard.setVisibility(View.VISIBLE);
            emptyCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            emptyCard.removeAllViews();

            var h = new TextView(activity);
            h.setText("Welcome to SMS Workbench");
            h.setTextSize(20);
            h.setTextColor(theme.ink());
            h.setPadding(0, 0, 0, ThemeAttrs.dp(activity, 6));
            emptyCard.addView(h);
            var sub = new TextView(activity);
            sub.setText("Everything stays on this phone. Connect your bank SMS or import an SMS backup to see today's pace.");
            sub.setTextSize(14);
            sub.setTextColor(theme.muted());
            sub.setPadding(0, 0, 0, ThemeAttrs.dp(activity, 14));
            emptyCard.addView(sub);

            var connect = new WorkbenchPrimaryButton(activity);
            connect.setText(BuildConfig.PHONE_SMS ? "Connect Bank SMS" : "Import SMS XML");
            connect.setVariant(WorkbenchPrimaryButton.Variant.ROSE, theme);
            connect.setOnClickListener(v -> {
                if (BuildConfig.PHONE_SMS) cb.openConnectSms();
                else cb.openImportXml();
            });
            emptyCard.addView(connect);

            if (!BuildConfig.FINANCE_ONLY) {
                var demoBtn = new WorkbenchPrimaryButton(activity);
                demoBtn.setText("Try Sample Data");
                demoBtn.setVariant(WorkbenchPrimaryButton.Variant.TEXT_MUTED, theme);
                demoBtn.setOnClickListener(v -> cb.openDemo());
                emptyCard.addView(demoBtn);
            }
            return root;
        }

        // Balance line
        balanceRow.setOnClickListener(v -> cb.openAccounts());
        if (selectedHistory != null && selectedHistory.latest() != null) {
            var est = selectedHistory.estimate();
            String balStr = showBalance ? MoneyFormat.compact(est.amount()) : "₹ ••••••";
            var latest = selectedHistory.latest();
            String acctStr = latest.bank() + (latest.account().isEmpty() ? "" : " ••" + latest.account());
            long ts = est.movements() > 0 && est.updated() > 0 ? est.updated()
                : (latest.effectiveAt() > 0 ? latest.effectiveAt() : latest.received());
            LocalDate balDay = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate();
            String timeNote = balDay.equals(todayDate)
                ? "from SMS, " + TIME_HM.format(Instant.ofEpochMilli(ts).atZone(zone))
                : "from SMS, " + SHORT_DAY_DATE.format(balDay);
            var sb = new SpannableStringBuilder(balStr);
            sb.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), 0, balStr.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(" in ").append(acctStr).append(" · ").append(timeNote);
            balanceText.setText(sb);
        } else {
            balanceText.setText("No Balance SMS Yet · Tap to View Accounts");
            balanceText.setTextColor(theme.muted());
        }

        // Pace Computation
        var rules = daily != null ? PayeeRule.fromDaily(daily) : Collections.<String, PayeeRule>emptyMap();
        var spending = SpendingLedger.build(messages, daily, adjustments, rules, null, null, true, zone, nowMs);
        var snap = PaydayPlan.pace(daily, spending, todayDate, zone,
            selectedHistory == null ? Collections.emptyList() : BankBalances.history(messages, zone, daily), null);

        if (!snap.hasPayday()) {
            setupBox.setVisibility(View.VISIBLE);
            liveBox.setVisibility(View.GONE);
            setupBtn.setOnClickListener(v -> cb.openPaydaySetup());
        } else {
            setupBox.setVisibility(View.GONE);
            liveBox.setVisibility(View.VISIBLE);
            paceRing.bind(snap, theme);
            paceAmount.setWhole(snap.pace());
            paceAmount.setTextColor(theme.ink());
            paceSpent.setText(MoneyFormat.whole(snap.spentToday()) + " spent so far");
            paceSpent.setTextColor(theme.muted());

            boolean hasHistoryBeforeToday = messages.stream().anyMatch(m ->
                Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate().isBefore(todayDate));
            if (snap.leftToday().signum() < 0) {
                paceStatusNote.setVisibility(View.VISIBLE);
                paceStatusNote.setText(MoneyFormat.whole(snap.leftToday().abs()) + " past today's pace · Tomorrow resets.");
                paceStatusNote.setTextColor(theme.attention());
            } else if (snap.spentYesterday().signum() == 0 && hasHistoryBeforeToday) {
                paceStatusNote.setVisibility(View.VISIBLE);
                paceStatusNote.setText("✓ ₹0 spent yesterday");
                paceStatusNote.setTextColor(theme.income());
            } else {
                paceStatusNote.setVisibility(View.GONE);
            }

            String afterBills = snap.reservedBills().signum() > 0 ? " after your reserved bills" : "";
            String dayWord = snap.daysLeft() == 1 ? "day" : "days";
            paceFooter.setText(MoneyFormat.whole(snap.freeMoney()) + " free" + afterBills
                + ", spread over " + snap.daysLeft() + " " + dayWord + " to payday");
            paceEdit.setOnClickListener(v -> cb.openPaydaySetup());
        }

        // At most 1 Needs You prompt (strict priority order)
        NeedsYouSpec ny = pickNeedsYou(activity, messages, daily, adjustments, spending, snap, todayDate, zone, nowMs, cb);
        if (ny != null) {
            needsYouCard.setVisibility(View.VISIBLE);
            needsYouCard.bind(ny.header(), ny.title(), ny.subtitle(), ny.footer(), ny.actions(), theme);
        } else {
            needsYouCard.setVisibility(View.GONE);
        }

        // Primary Pause before buying action
        pauseCard.setOnClickListener(v -> cb.openPauseBeforeBuying());

        // Saved by waiting line (shown only when > 0)
        long skippedPaise = WaitListStore.skippedTotalPaise(activity);
        if (skippedPaise > 0) {
            savedCard.setVisibility(View.VISIBLE);
            savedAmount.setWhole(CategorySplit.rupees(skippedPaise));
            savedCard.setOnClickListener(v -> cb.openPausedItems());
        } else {
            savedCard.setVisibility(View.GONE);
        }

        // Next upcoming bill row (opens Plan)
        bindNextBillRow(billCard, billTitle, billSubtitle, messages, cardAccounts, daily, homeActions, todayDate, zone, cb);
        return root;
    }

    private static NeedsYouSpec pickNeedsYou(
            Context context,
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            SpendingLedger spending,
            PaydayPlan.PaceSnapshot snap,
            LocalDate today,
            ZoneId zone,
            long nowMs,
            Callbacks cb
    ) {
        if (spending == null) return null;
        // 1. Suggested transfer
        var activeHolds = spending.activeSuggestions();
        if (!activeHolds.isEmpty()) {
            var h = activeHolds.get(0);
            BigDecimal amt = h.debit().transaction() == null ? BigDecimal.ZERO : h.debit().transaction().amount;
            var party = TransactionParties.from(h.debit(), false);
            String who = party.to().isEmpty() ? party.toLabel() : party.to();
            List<NeedsYouCardView.Action> actions = cb == null ? Collections.emptyList() : List.of(
                new NeedsYouCardView.Action("Transfer", true, () -> cb.resolveTransferHold(h, FlowType.TRANSFER)),
                new NeedsYouCardView.Action("Spending", false, () -> cb.resolveTransferHold(h, FlowType.SPEND)),
                new NeedsYouCardView.Action("Not Me", false, () -> cb.resolveTransferHold(h, FlowType.NOT_ME))
            );
            return new NeedsYouSpec(
                "Needs You · " + activeHolds.size(),
                MoneyFormat.compact(amt) + " sent to " + who,
                h.reason() + ". Was this a transfer rather than spending?",
                "Held out of today's pace until you answer.",
                actions
            );
        }

        // 2. Unusual debit (last 24-72h >= ₹1,000 and >= 3x median over last 30d, still AUTO)
        var priorAmounts = new ArrayList<BigDecimal>();
        SpendingLedger.ResolvedRow unusualRow = null;
        long cutoffRecent = nowMs - 3L * 86_400_000L;
        for (var r : spending.allRows()) {
            if (!r.countsAsSpend(nowMs)) continue;
            if (r.message().date < cutoffRecent && r.message().date >= nowMs - 35L * 86_400_000L) {
                priorAmounts.add(CategorySplit.rupees(r.effectiveSpendPaise()));
            }
        }
        if (priorAmounts.size() >= 5) {
            Collections.sort(priorAmounts);
            BigDecimal median = priorAmounts.get(priorAmounts.size() / 2);
            BigDecimal threshold = median.multiply(BigDecimal.valueOf(3));
            for (var r : spending.allRows()) {
                var m = r.message();
                if (!r.countsAsSpend(nowMs) || m.date < cutoffRecent || r.flowTypeSource() != FlowTypeSource.AUTO) continue;
                if (daily != null && "1".equals(daily.get("needsdismiss:" + m.fingerprint()))) continue;
                BigDecimal amt = CategorySplit.rupees(r.effectiveSpendPaise());
                if (amt.compareTo(new BigDecimal("1000")) >= 0 && amt.compareTo(threshold) >= 0) {
                    if (unusualRow == null || amt.compareTo(CategorySplit.rupees(unusualRow.effectiveSpendPaise())) > 0) {
                        unusualRow = r;
                    }
                }
            }
        }
        if (unusualRow != null) {
            Ledger.Message um = unusualRow.message();
            BigDecimal amt = CategorySplit.rupees(unusualRow.effectiveSpendPaise());
            var party = TransactionParties.from(um, false);
            String who = party.to().isEmpty() ? party.toLabel() : party.to();
            List<NeedsYouCardView.Action> actions = cb == null ? Collections.emptyList() : List.of(
                new NeedsYouCardView.Action("Transfer", true, () -> cb.resolveUnusualDebit(um, FlowType.TRANSFER)),
                new NeedsYouCardView.Action("Spending", false, () -> cb.resolveUnusualDebit(um, FlowType.SPEND)),
                new NeedsYouCardView.Action("Not Me", false, () -> cb.resolveUnusualDebit(um, FlowType.NOT_ME))
            );
            return new NeedsYouSpec(
                "Needs You · Unusual",
                MoneyFormat.compact(amt) + " paid to " + who,
                "Larger than your usual payments. Should this count as spending?",
                null,
                actions
            );
        }

        // 3. Unlabeled large payment (>= ₹1,000 in Payments/Other without user category)
        long monthStart = YearMonth.from(today).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        SpendingLedger.ResolvedRow largeUnlabeled = null;
        for (var r : spending.allRows()) {
            var m = r.message();
            if (!r.countsAsSpend(nowMs) || m.date < monthStart) continue;
            if (r.effectiveSpendPaise() < 100_000L) continue;
            if (daily != null && (!daily.category(m).isEmpty() || "1".equals(daily.get("needsdismiss:" + m.fingerprint())))) continue;
            if (!SpendingLedger.isGenericCategory(r.category())) continue;
            if (largeUnlabeled == null || r.effectiveSpendPaise() > largeUnlabeled.effectiveSpendPaise()) {
                largeUnlabeled = r;
            }
        }
        if (largeUnlabeled != null) {
            Ledger.Message lm = largeUnlabeled.message();
            String who = largeUnlabeled.merchantDisplay() != null && !largeUnlabeled.merchantDisplay().isEmpty()
                ? largeUnlabeled.merchantDisplay() : TransactionParties.from(lm, false).toLabel();
            List<NeedsYouCardView.Action> actions = cb == null ? Collections.emptyList() : List.of(
                new NeedsYouCardView.Action("Label", true, () -> cb.openTransactionDetails(lm)),
                new NeedsYouCardView.Action("Not a Spend", false, () -> cb.dismissLargeUnlabeled(lm, true)),
                new NeedsYouCardView.Action("Skip", false, () -> cb.dismissLargeUnlabeled(lm, false))
            );
            return new NeedsYouSpec(
                "Needs You · Label",
                MoneyFormat.compactPaise(largeUnlabeled.effectiveSpendPaise()) + " at " + who,
                "Sitting in \"" + (largeUnlabeled.category() == null ? "Payments" : largeUnlabeled.category()) + "\" this month.",
                null,
                actions
            );
        }

        // 4. Upcoming-bill problem (shortfall vs currentBalance within next 7 days)
        if (snap != null && snap.hasBalance()) {
            DueReminder problem = null;
            for (var m : messages) {
                var b = DueReminder.from(m, daily);
                if (b == null || b.closed(daily) || b.paise() <= 0) continue;
                if (daily != null && "1".equals(daily.get("needsdismiss:" + b.id()))) continue;
                long days = ChronoUnit.DAYS.between(today, b.at().toLocalDate());
                if (days < 0 || days > 7) continue;
                if (DueReminder.shortfall(b.paise(), snap.currentBalance()).signum() > 0) {
                    if (problem == null || b.at().isBefore(problem.at())) problem = b;
                }
            }
            if (problem != null) {
                DueReminder p = problem;
                BigDecimal shortAmt = DueReminder.shortfall(p.paise(), snap.currentBalance());
                List<NeedsYouCardView.Action> actions = cb == null ? Collections.emptyList() : List.of(
                    new NeedsYouCardView.Action("Open Plan", true, cb::openPlan),
                    new NeedsYouCardView.Action("Mark Paid", false, () -> cb.markBillPaid(p)),
                    new NeedsYouCardView.Action("Dismiss", false, () -> cb.dismissBillPrompt(p.id()))
                );
                return new NeedsYouSpec(
                    "Needs You · Upcoming Bill",
                    p.label() + " (" + MoneyFormat.compactPaise(p.paise()) + ")",
                    SHORT_DAY_DATE.format(p.at().toLocalDate()) + " · " + MoneyFormat.whole(shortAmt) + " short of balance.",
                    null,
                    actions
                );
            }
        }
        return null;
    }

    private static void bindNextBillRow(
            WorkbenchCardView card,
            MoneyTextView titleView,
            TextView subtitleView,
            List<Ledger.Message> messages,
            List<CardAccounts.Account> cardAccounts,
            DailyLedger daily,
            HomeActionSummary homeActions,
            LocalDate today,
            ZoneId zone,
            Callbacks cb
    ) {
        DueReminder bestBill = null;
        for (var b : DueReminder.all(messages, daily)) {
            if (b.closed(daily) || b.paise() <= 0) continue;
            if (b.at().toLocalDate().isBefore(today)) continue;
            if (bestBill == null || b.at().isBefore(bestBill.at())) bestBill = b;
        }
        if (bestBill != null) {
            card.setVisibility(View.VISIBLE);
            boolean reserved = daily != null && daily.on("reserve", bestBill.id());
            long days = ChronoUnit.DAYS.between(today, bestBill.at().toLocalDate());
            String when = days == 0 ? "today" : days == 1 ? "tomorrow" : "in " + days + " days";
            titleView.setText(bestBill.label() + " · " + MoneyFormat.wholePaise(bestBill.paise()));
            subtitleView.setText(SHORT_DAY_DATE.format(bestBill.at().toLocalDate()) + ", " + when
                + (reserved ? " · already set aside" : ""));
            card.setOnClickListener(v -> cb.openPlan());
            return;
        }
        // Fallback to HomeActionSummary on cold start before full archive loads
        if (homeActions != null && !homeActions.commitments().isEmpty()) {
            var c = homeActions.commitments().get(0);
            card.setVisibility(View.VISIBLE);
            long days = ChronoUnit.DAYS.between(today, c.day());
            String when = days <= 0 ? "today" : days == 1 ? "tomorrow" : "in " + days + " days";
            titleView.setText(c.label() + " · " + MoneyFormat.wholePaise(c.paise()));
            subtitleView.setText(SHORT_DAY_DATE.format(c.day()) + ", " + when);
            card.setOnClickListener(v -> cb.openPlan());
            return;
        }
        // Or upcoming credit card statement bill due
        if (cardAccounts != null) {
            for (var acc : cardAccounts) {
                if (!acc.credit() || acc.statement() == null || acc.statement().amount().signum() <= 0) continue;
                var bill = CardBillingSummary.from(acc, today, zone, false, 19, 8);
                if (bill.remaining() == null || bill.remaining().signum() <= 0 || bill.paymentDue() == null) continue;
                if (bill.paymentDue().isBefore(today)) continue;
                long days = ChronoUnit.DAYS.between(today, bill.paymentDue());
                String when = days == 0 ? "today" : days == 1 ? "tomorrow" : "in " + days + " days";
                card.setVisibility(View.VISIBLE);
                titleView.setText(acc.id().issuer() + " Card · " + MoneyFormat.whole(bill.remaining()));
                subtitleView.setText(SHORT_DAY_DATE.format(bill.paymentDue()) + ", " + when);
                card.setOnClickListener(v -> cb.openPlan());
                return;
            }
        }
        card.setVisibility(View.GONE);
    }
}
