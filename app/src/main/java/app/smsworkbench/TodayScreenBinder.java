package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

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

    record Prepared(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjustments,
                    SpendingLedger spending, PaydayPlan.PaceSnapshot pace, NeedsYouResolver.PendingItem needs,
                    DueReminder nextBill, CardBillingSummary.UpcomingCardDue nextCardBill, boolean nextBillReady,
                    boolean hasHistoryBeforeToday, long skippedPaise, long computedAt) {
        Prepared(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjustments,
                 SpendingLedger spending, PaydayPlan.PaceSnapshot pace, NeedsYouResolver.PendingItem needs,
                 long computedAt) {
            this(messages, daily, adjustments, spending, pace, needs, null, null, false, false, 0L, computedAt);
        }

        Prepared(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjustments,
                 SpendingLedger spending, PaydayPlan.PaceSnapshot pace, NeedsYouResolver.PendingItem needs,
                 DueReminder nextBill, boolean nextBillReady, long computedAt) {
            this(messages, daily, adjustments, spending, pace, needs, nextBill, null, nextBillReady, false, 0L, computedAt);
        }

        Prepared(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjustments,
                 SpendingLedger spending, PaydayPlan.PaceSnapshot pace, NeedsYouResolver.PendingItem needs,
                 DueReminder nextBill, boolean nextBillReady, boolean hasHistoryBeforeToday,
                 long skippedPaise, long computedAt) {
            this(messages, daily, adjustments, spending, pace, needs, nextBill, null, nextBillReady,
                hasHistoryBeforeToday, skippedPaise, computedAt);
        }

        long contentSignature() {
            int needsSig = needs == null ? 0 : Objects.hash(
                needs.kind(), needs.fingerprint(), needs.amount(), needs.payeeName(),
                needs.categoryName(), needs.reason(), needs.pairedCreditFingerprint(),
                needs.shortfall(), needs.matchCount());
            int billSig = nextBill == null ? 0 : Objects.hash(
                nextBill.id(), nextBill.label(), nextBill.paise(), nextBill.at());
            int cardBillSig = nextCardBill == null ? 0 : Objects.hash(
                nextCardBill.issuer(), nextCardBill.remaining(), nextCardBill.dueDate());
            return Objects.hash(
                messages == null ? 0 : messages.size(),
                daily == null ? 0 : daily.contentHash(),
                adjustments,
                spending == null ? 0 : spending.allRows().size(),
                pace,
                needsSig,
                billSig,
                cardBillSig,
                nextBillReady,
                hasHistoryBeforeToday,
                skippedPaise
            );
        }
    }

    /** Compute once on the worker; binding or refreshing progress must never rescan the inbox. */
    static Prepared prepare(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjustments,
                            ZoneId zone, long nowMs) {
        return prepare(messages, daily, adjustments, PayeeRule.fromDaily(daily), zone, nowMs);
    }

    static Prepared prepare(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjustments,
                            Map<String, PayeeRule> payeeRules, ZoneId zone, long nowMs) {
        return prepare(messages, daily, adjustments, payeeRules, null, null, zone, nowMs);
    }

    static Prepared prepare(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjustments,
                            Map<String, PayeeRule> payeeRules, SpendingLedger prebuiltSpending,
                            List<BankBalances.History> prebuiltBalances, ZoneId zone, long nowMs) {
        return prepare(messages, daily, adjustments, payeeRules, prebuiltSpending, prebuiltBalances, null, 0L, zone, nowMs);
    }

    static Prepared prepare(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjustments,
                            Map<String, PayeeRule> payeeRules, SpendingLedger prebuiltSpending,
                            List<BankBalances.History> prebuiltBalances, Boolean knownHistoryBeforeToday,
                            long skippedPaise, ZoneId zone, long nowMs) {
        return prepare(messages, daily, adjustments, payeeRules, prebuiltSpending, prebuiltBalances, null,
            knownHistoryBeforeToday, skippedPaise, zone, nowMs);
    }

    static Prepared prepare(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjustments,
                            Map<String, PayeeRule> payeeRules, SpendingLedger prebuiltSpending,
                            List<BankBalances.History> prebuiltBalances, List<CardAccounts.Account> prebuiltCards,
                            Boolean knownHistoryBeforeToday, long skippedPaise, ZoneId zone, long nowMs) {
        var rows = ParsedSmsIndex.filterFinancial(messages);
        var today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        var rules = payeeRules != null ? payeeRules : PayeeRule.fromDaily(daily);
        var spending = prebuiltSpending != null
            ? prebuiltSpending
            : SpendingLedger.build(rows, daily, adjustments, rules, null, null, true, zone, nowMs);
        var balances = prebuiltBalances != null ? prebuiltBalances : BankBalances.history(rows, zone, daily);
        var cards = prebuiltCards != null ? prebuiltCards : CardAccounts.index(rows, zone, adjustments, daily);
        var pace = PaydayPlan.pace(daily, spending, today, zone, balances, null);
        var needs = NeedsYouResolver.resolveForApp(rows, daily, spending, pace, today, zone, nowMs);
        var nextBill = pickNextBill(rows, daily, today);
        var nextCardBill = nextBill == null ? CardBillingSummary.nextUpcomingDue(cards, today, zone) : null;
        boolean hasHistoryBeforeToday;
        if (knownHistoryBeforeToday != null) {
            hasHistoryBeforeToday = knownHistoryBeforeToday;
        } else {
            long todayStartMs = today.atStartOfDay(zone).toInstant().toEpochMilli();
            boolean prior = false;
            for (var r : rows) {
                if (r.date < todayStartMs) {
                    prior = true;
                    break;
                }
            }
            hasHistoryBeforeToday = prior;
        }
        return new Prepared(rows, daily, adjustments, spending, pace, needs, nextBill, nextCardBill, true,
            hasHistoryBeforeToday, skippedPaise, nowMs);
    }

    private static DueReminder pickNextBill(List<Ledger.Message> messages, DailyLedger daily, LocalDate today) {
        DueReminder bestBill = null;
        for (var b : DueReminder.all(messages, daily)) {
            if (b.closed(daily) || b.paise() <= 0) continue;
            if (b.at().toLocalDate().isBefore(today)) continue;
            if (bestBill == null || b.at().isBefore(bestBill.at())) bestBill = b;
        }
        return bestBill;
    }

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
        return inflateAndBind(
            activity, container, theme, archiveReady, summaryReady, demo, showBalance, false,
            selectedHistory, messages, cardAccounts, daily, adjustments, homeActions, snapshot, zone,
            prepare(messages, daily, adjustments, zone, System.currentTimeMillis()), cb
        );
    }

    static View inflateAndBind(
            MainActivity activity,
            LinearLayout container,
            ThemeTokens theme,
            boolean archiveReady,
            boolean summaryReady,
            boolean demo,
            boolean showBalance,
            boolean importingSms,
            BankBalances.History selectedHistory,
            List<Ledger.Message> messages,
            List<CardAccounts.Account> cardAccounts,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            HomeActionSummary homeActions,
            HomeSnapshot snapshot,
            ZoneId zone,
            Prepared prepared,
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
        if (!archiveReady) {
            balanceRow.setVisibility(View.GONE);
            paceCard.setVisibility(View.GONE);
            pauseCard.setVisibility(View.GONE);
            if (importingSms) {
                emptyCard.setVisibility(View.GONE);
                return root;
            }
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
                emptyCard.setContentDescription("Loading Today");
                ThemeAttrs.addSkeletonBar(activity, emptyCard, theme, 140, 14, 12);
                ThemeAttrs.addSkeletonBar(activity, emptyCard, theme, -1, 32, 12);
                ThemeAttrs.addSkeletonBar(activity, emptyCard, theme, 210, 14, 0);
            }
            return root;
        }

        // Empty Inbox State (zero messages)
        if (archiveReady && messages.isEmpty() && !demo) {
            balanceRow.setVisibility(View.GONE);
            paceCard.setVisibility(View.GONE);
            pauseCard.setVisibility(View.GONE);
            if (importingSms) {
                emptyCard.setVisibility(View.GONE);
                return root;
            }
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
        var spending = prepared.spending();
        var snap = prepared.pace();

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

            boolean hasHistoryBeforeToday = prepared.hasHistoryBeforeToday();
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
        NeedsYouSpec ny = bindNeedsYou(prepared.needs(), cb);
        if (ny != null) {
            needsYouCard.setVisibility(View.VISIBLE);
            needsYouCard.bind(ny.header(), ny.title(), ny.subtitle(), ny.footer(), ny.actions(), theme);
        } else {
            needsYouCard.setVisibility(View.GONE);
        }

        // Primary Pause before buying action
        pauseCard.setOnClickListener(v -> cb.openPauseBeforeBuying());

        // Saved by waiting line (shown only when > 0)
        long skippedPaise = prepared.skippedPaise();
        if (skippedPaise > 0) {
            savedCard.setVisibility(View.VISIBLE);
            savedAmount.setWhole(CategorySplit.rupees(skippedPaise));
            savedCard.setOnClickListener(v -> cb.openPausedItems());
        } else {
            savedCard.setVisibility(View.GONE);
        }

        // Next upcoming bill row (opens Plan)
        bindNextBillRow(billCard, billTitle, billSubtitle, messages, cardAccounts, daily, homeActions, prepared, todayDate, zone, cb);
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
        var item = NeedsYouResolver.resolveForApp(messages, daily, spending, snap, today, zone, nowMs);
        return bindNeedsYou(item, cb);
    }

    private static NeedsYouSpec bindNeedsYou(NeedsYouResolver.PendingItem item, Callbacks cb) {
        if (item == null) return null;
        return switch (item.kind()) {
            case SUGGESTED_TRANSFER -> {
                var h = item.suggestion();
                List<NeedsYouCardView.Action> actions = cb == null ? Collections.emptyList() : List.of(
                    new NeedsYouCardView.Action("Transfer", true, () -> cb.resolveTransferHold(h, FlowType.TRANSFER)),
                    new NeedsYouCardView.Action("Spending", false, () -> cb.resolveTransferHold(h, FlowType.SPEND)),
                    new NeedsYouCardView.Action("Not Me", false, () -> cb.resolveTransferHold(h, FlowType.NOT_ME))
                );
                yield new NeedsYouSpec(
                    "Needs You · " + item.matchCount(),
                    MoneyFormat.compact(item.amount()) + " sent to " + item.payeeName(),
                    item.reason() + ". Was this a transfer rather than spending?",
                    "Held out of today's pace until you answer.",
                    actions
                );
            }
            case UNUSUAL_DEBIT -> {
                var um = item.message();
                List<NeedsYouCardView.Action> actions = cb == null ? Collections.emptyList() : List.of(
                    new NeedsYouCardView.Action("Transfer", true, () -> cb.resolveUnusualDebit(um, FlowType.TRANSFER)),
                    new NeedsYouCardView.Action("Spending", false, () -> cb.resolveUnusualDebit(um, FlowType.SPEND)),
                    new NeedsYouCardView.Action("Not Me", false, () -> cb.resolveUnusualDebit(um, FlowType.NOT_ME))
                );
                yield new NeedsYouSpec(
                    "Needs You · Unusual",
                    MoneyFormat.compact(item.amount()) + " paid to " + item.payeeName(),
                    "Larger than your usual payments. Should this count as spending?",
                    null,
                    actions
                );
            }
            case UNLABELED_LARGE -> {
                var lm = item.message();
                List<NeedsYouCardView.Action> actions = cb == null ? Collections.emptyList() : List.of(
                    new NeedsYouCardView.Action("Label", true, () -> cb.openTransactionDetails(lm)),
                    new NeedsYouCardView.Action("Not a Spend", false, () -> cb.dismissLargeUnlabeled(lm, true)),
                    new NeedsYouCardView.Action("Skip", false, () -> cb.dismissLargeUnlabeled(lm, false))
                );
                yield new NeedsYouSpec(
                    "Needs You · Label",
                    MoneyFormat.compact(item.amount()) + " at " + item.payeeName(),
                    "Sitting in \"" + item.categoryName() + "\" this month.",
                    null,
                    actions
                );
            }
            case UPCOMING_BILL_SHORTFALL -> {
                var p = item.bill();
                List<NeedsYouCardView.Action> actions = cb == null ? Collections.emptyList() : List.of(
                    new NeedsYouCardView.Action("Open Plan", true, cb::openPlan),
                    new NeedsYouCardView.Action("Mark Paid", false, () -> cb.markBillPaid(p)),
                    new NeedsYouCardView.Action("Dismiss", false, () -> cb.dismissBillPrompt(p.id()))
                );
                yield new NeedsYouSpec(
                    "Needs You · Upcoming Bill",
                    p.label() + " (" + MoneyFormat.compactPaise(p.paise()) + ")",
                    SHORT_DAY_DATE.format(p.at().toLocalDate()) + " · " + MoneyFormat.whole(item.shortfall()) + " short of balance.",
                    null,
                    actions
                );
            }
        };
    }

    private static void bindNextBillRow(
            WorkbenchCardView card,
            MoneyTextView titleView,
            TextView subtitleView,
            List<Ledger.Message> messages,
            List<CardAccounts.Account> cardAccounts,
            DailyLedger daily,
            HomeActionSummary homeActions,
            Prepared prepared,
            LocalDate today,
            ZoneId zone,
            Callbacks cb
    ) {
        DueReminder bestBill = prepared != null && prepared.nextBillReady()
            ? prepared.nextBill()
            : pickNextBill(messages, daily, today);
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
        // Or upcoming credit card statement bill due (precomputed off main thread)
        CardBillingSummary.UpcomingCardDue cardHint = prepared != null && prepared.nextBillReady() ? prepared.nextCardBill() : null;
        if (cardHint != null) {
            long days = ChronoUnit.DAYS.between(today, cardHint.dueDate());
            String when = days == 0 ? "today" : days == 1 ? "tomorrow" : "in " + days + " days";
            card.setVisibility(View.VISIBLE);
            titleView.setText(cardHint.issuer() + " Card · " + MoneyFormat.whole(cardHint.remaining()));
            subtitleView.setText(SHORT_DAY_DATE.format(cardHint.dueDate()) + ", " + when);
            card.setOnClickListener(v -> cb.openPlan());
            return;
        }
        card.setVisibility(View.GONE);
    }
}
