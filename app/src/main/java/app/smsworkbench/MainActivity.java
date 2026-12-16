package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;
import app.smsworkbench.domain.text.SmsLinks;
import app.smsworkbench.domain.text.SmsNumbers;
import app.smsworkbench.core.privacy.SensitiveClipboard;
import app.smsworkbench.core.format.MoneyFormat;
import app.smsworkbench.core.executors.AppExecutors;
import app.smsworkbench.core.executors.TaskQueueRunner;
import app.smsworkbench.core.logging.SafeLog;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.ActivityNotFoundException;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.math.BigDecimal;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

public final class MainActivity extends GateActivity {
    static final String TAB_EXTRA = "app.smsworkbench.tab";
    static final String[] TABS = {"Today", "Activity", "Plan", "Insights"};
    static final int[] TAB_ICONS = {R.drawable.nav_today, R.drawable.nav_activity, R.drawable.nav_plan, R.drawable.nav_spending};
    private static final DateTimeFormatter TRANSACTION_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm");
    static final DateTimeFormatter MESSAGE_DATE = DateTimeFormatter.ofPattern("dd MMM");
    private static final DateTimeFormatter MONTH_TITLE = DateTimeFormatter.ofPattern("MMMM yyyy");
    private static final DateTimeFormatter MONTH_SHORT = DateTimeFormatter.ofPattern("MMM");
    private static final int FORECAST_MODEL = 22;
    private static final int STATEMENT_CSV = 21;
    static final int IMPORT = 10;
    private static final int BACKUP = 11;
    private static final int RESTORE = 12;
    private static final int PHONE_SMS = 13;
    private static final int ALERT_SMS = 14;
    static final int ALERT_NOTIFICATIONS = 15;
    static final int PHONE_CONTACTS = 16;
    private static final int OTP_SMS = 17;
    static final int OTP_NOTIFICATIONS = 18;
    private static final int BACKUP_FOLDER = 19;
    private int PAPER;
    int OUTLINE;
    int INK;
    int MUTED;
    int DEEP;
    int PINE;
    int PALE;
    int MINT;
    int MINT_INK;
    int ON_DEEP;
    private static final int CHART_MUTED = 0xFF7FAF9C;
    int EXPENSE_BAR;
    private final AppExecutors.Scope executors = AppExecutors.newScope();
    final AppExecutors.Lane worker = executors.serial();
    private final AppExecutors.Lane categoryReader = executors.serial();
    private final AppExecutors.Lane tabWorker = executors.bounded(2);
    private final AppExecutors.Lane homeCardWorker = executors.serial();
    private final AppExecutors.Lane warmWorker = executors.serial();
    private final AppExecutors.Lane maintenanceWorker = executors.serial();
    private final AppExecutors.Lane smsExecutor = executors.serial();
    final ZoneId zone = ZoneId.systemDefault();
    List<Ledger.Message> messages = new ArrayList<>();
    private Map<YearMonth, Map<String, BigDecimal>> spendingByMonth = Collections.emptyMap();
    private List<CardAccounts.Account> cardAccounts = Collections.emptyList();
    private List<BankBalances.History> bankBalances = Collections.emptyList();
    private Map<YearMonth, MonthAnalytics> analytics = Collections.emptyMap();
    WorkbenchStore store;
    FinanceAdjustments adjustments = FinanceAdjustments.EMPTY;
    InboxRules rules;
    DailyLedger daily = DailyLedger.EMPTY;
    int SURFACE;
    private boolean reloadAfterTrips;
    private long beforeTrips;
    private long inboxBeforeTrips;
    String threadSender;
    String phoneRegion;
    boolean grouped;
    boolean selecting;
    final Set<String> selectedMessages = new HashSet<>();
    Set<String> deletedMessages = Collections.emptySet();
    InboxFilter inboxFilter = InboxFilter.DEFAULT;
    InboxFilter parentInboxFilter = InboxFilter.DEFAULT;
    String parentSearch = "";
    String parentCategory = "All";
    TextView selectionCount;
    Button deleteSelected;
    Button copySelected;
    Button selectShown;
    List<Ledger.Message> shownMessages = Collections.emptyList();
    ContactNames contactNames;
    boolean loadingContacts;
    private LinearLayout root;
    LinearLayout content;
    private ScrollView currentScroll;
    private LinearLayout shellHeader;
    private LinearLayout shellUndoSlot;
    private LinearLayout shellNavigation;
    private View shellNavDivider;
    private final Map<String, Integer> tabScrollY = new HashMap<>();
    private final List<NavTabItem> navTabItems = new ArrayList<>();
    String renderedDestination;
    String page = "";
    private String homePageName() { return "Today"; }
    String filter = "All";
    String query = "";
    private YearMonth month = YearMonth.now(zone);
    private YearMonth activityMonth = YearMonth.now(zone);
    private YearMonth currentCalendarMonth = YearMonth.now(zone);
    static final int RECENT_MESSAGES = 5;
    static final int OLDER_PAGE = 35;
    private static final int PAGE_SIZE = 40;
    int visible = RECENT_MESSAGES;
    final List<Ledger.Message> pagedMessages = new ArrayList<>();
    private int pagedOffset;
    boolean pagedHasMore;
    private boolean loadingPage;
    LinearLayout inboxRows;
    TextView inboxCount;
    private boolean watchingSms;
    private boolean inboxForeground;
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refreshRecent = this::refreshRecentSms;
    private final android.database.ContentObserver smsChanges = new android.database.ContentObserver(mainHandler) {
        @Override public void onChange(boolean selfChange) { scheduleRecentSms(); }
    };
    boolean busy;
    private String busyLabel = "Working...";
    private LinearLayout busyBar;
    private TextView busyStatus;
    private String freshnessState = "updating";
    private long lastLoadedAt;
    private boolean importingSms;
    private int importProcessed;
    private int importTotal;
    private volatile boolean importPaused;
    boolean demo;
    boolean archiveReady;
    private boolean summaryReady;
    private volatile boolean balancesAndCardsReady;
    private long appliedInboxRevision = -1;
    private boolean loadingArchive;
    private HomeActionSummary homeActions = HomeActionSummary.EMPTY;
    private int summaryMessageCount;
    private int summaryAutoCount;
    private long firstFrameMs = -1;
    private boolean homeVisibleLogged;
    boolean pendingUnderlyingRefresh;
    private List<Ledger.Message> financialMessagesCache = Collections.emptyList();
    private volatile SpendingLedger cachedSpendingLedger;
    private int renderedThemeHash = Integer.MIN_VALUE;
    private ImageButton accountsEyeButton;
    private java.util.function.Consumer<Boolean> accountsBalanceUpdater;
    private java.util.function.BiConsumer<Boolean, String> balanceHistoryUpdater;

    private static final class NavTabItem {
        final String destination;
        final LinearLayout tab;
        final ImageView icon;
        final TextView label;
        int appliedColor = Integer.MIN_VALUE;

        NavTabItem(String destination, LinearLayout tab, ImageView icon, TextView label) {
            this.destination = destination;
            this.tab = tab;
            this.icon = icon;
            this.label = label;
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        renderedThemeHash = Integer.MIN_VALUE;
        if (root != null && !isDestroyed()) {
            buildShell();
            showPage(page);
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        final long processStartMs = android.os.Process.getStartElapsedRealtime();
        if (page.isEmpty()) page = homePageName();
        selectIntentTab(getIntent());
        if (state != null) {
            page = state.getString("screen", page);
            showBalance = state.getBoolean("showBalance", true);
            month = YearMonth.parse(state.getString("month", month.toString()));
            activityMonth = YearMonth.parse(state.getString("activityMonth", activityMonth.toString()));
        }
        rules = new InboxRules(this);
        applyScreenshotPreference();
        phoneRegion = Locale.getDefault().getCountry();
        render();
        if (root != null) {
            root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    if (root != null) root.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (firstFrameMs < 0) {
                        firstFrameMs = android.os.SystemClock.elapsedRealtime() - processStartMs;
                        android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                            "startup_first_frame process_to_first_frame_ms=%d", firstFrameMs));
                        schedulePostFrameSetup();
                    }
                    return true;
                }
            });
        }
        freshnessState = "updating";
        worker.execute(() -> {
            try {
            long t0 = System.nanoTime();
            store = new WorkbenchStore(this);
            var summary = store.readHomeSummary();
            long tSum = System.nanoTime();
            if (summary != null) {
                var savedActions = store.readHomeActions(summary.dataRevision());
                int currentRules = ParsedSmsIndex.rulesVersion(summary.daily(), summary.adjusted(), store.autoCategorizeEnabled());
                boolean fresh = savedActions.revision() >= 0 && !store.summaryNeedsRefresh() && summary.dataRevision() == WorkbenchStore.revision()
                    && summary.inboxRevision() == WorkbenchStore.inboxRevision()
                    && summary.parserVersion() == ParsedSmsIndex.PARSER_VERSION
                    && summary.rulesVersion() == currentRules
                    && LocalDate.now(zone).equals(summary.planDate());
                android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                    "startup_summary hit=true fresh=%s read_ms=%.1f messages=%d",
                    fresh, (tSum - t0) / 1e6, summary.messageCount()));
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    homeActions = savedActions;
                    applyHomeSummary(summary);
                    lastLoadedAt = summary.computedAt();
                    freshnessState = fresh ? "loaded" : "updating";
                    render();
                    logHomeVisible(processStartMs);
                    ensureDestinationData();
                    if (fresh) {
                        openNoticeIfReady();
                        runPendingWidgetAction();
                        scheduleIdleMaintenance(false);
                    } else {
                        refreshHomeSummaryAsync(processStartMs);
                    }
                });
                maintenanceWorker.execute(() -> {
                    if (!isDestroyed() && store != null) {
                        store.allPayeeRules();
                        AlertHistory.hasUnread(this);
                    }
                });
                return;
            }
            android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                "startup_summary hit=false read_ms=%.1f", (tSum - t0) / 1e6));
            runOnUiThread(() -> {
                if (!isDestroyed()) refreshHomeSummaryAsync(processStartMs);
            });
            maintenanceWorker.execute(() -> {
                if (!isDestroyed() && store != null) {
                    store.allPayeeRules();
                    AlertHistory.hasUnread(this);
                }
            });
            } catch (Exception unavailable) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    freshnessState = "failed";
                    render();
                });
            }
        });
    }

    private void logHomeVisible(long processStartMs) {
        if (!homeVisibleLogged && root != null) {
            homeVisibleLogged = true;
            root.post(() -> {
                long homeMs = android.os.SystemClock.elapsedRealtime() - processStartMs;
                long ff = firstFrameMs >= 0 ? firstFrameMs : homeMs;
                android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                    "startup_timeline process_to_first_frame_ms=%d first_frame_to_home_ms=%d process_to_home_ms=%d",
                    ff, Math.max(0L, homeMs - ff), homeMs));
            });
        }
    }

    private record HomeRefresh(HomeSummaryCodec.Summary summary, HomeActionSummary actions) {}

    private void refreshHomeSummaryAsync(long processStartMs) {
        runBackground(() -> {
            var summary = new HomeSummaryController().refresh(store, zone);
            return new HomeRefresh(summary, store.readHomeActions(summary.dataRevision()));
        }, result -> {
            if (demo) return;
            var summary = result.summary();
            homeActions = result.actions();
            applyHomeSummary(summary);
            lastLoadedAt = summary.computedAt();
            freshnessState = "loaded";
            render();
            logHomeVisible(processStartMs);
            ensureDestinationData();
            openNoticeIfReady();
            runPendingWidgetAction();
            scheduleIdleMaintenance(false);
        });
    }

    private void ensureDestinationData() {
        if (archiveReady || demo) return;
        if (messagePage() && pagedMessages.isEmpty()) loadInboxPage(true);
    }

    private record LoadedInboxBundle(
        InboxData inbox,
        TodayScreenBinder.Prepared today,
        PlanScreenBinder.Prepared plan,
        ActivityScreenBinder.Prepared activity,
        InsightsScreenBinder.Prepared insights,
        YearMonth targetMonth,
        long revision,
        boolean demoMode
    ) {}

    private void loadFullInboxAsync(long processStartMs, boolean hasSummary) {
        if (loadingArchive) return;
        loadingArchive = true;
        final YearMonth activeMonth = month;
        final String activePage = page;
        final boolean preview = demo;
        final ZoneId z = zone;
        Task<LoadedInboxBundle> task = () -> {
            long t0 = System.nanoTime();
            if (store == null) store = new WorkbenchStore(this);
            var data = store.read();
            long t1 = System.nanoTime();
            var inboxData = new InboxData(data);
            long rev = WorkbenchStore.revision();
            long now = System.currentTimeMillis();
            var rules = !preview ? store.allPayeeRules() : PayeeRule.fromDaily(inboxData.finance);
            TodayScreenBinder.Prepared todayPrep = ("Today".equals(activePage) || "Home".equals(activePage))
                ? TodayScreenBinder.prepare(inboxData.financial, inboxData.finance, inboxData.adjusted, rules, inboxData.spending, inboxData.balances, z, now)
                : null;
            PlanScreenBinder.Prepared planPrep = "Plan".equals(activePage)
                ? PlanScreenBinder.prepare(inboxData.financial, inboxData.finance, inboxData.adjusted, rules, inboxData.balances, inboxData.spending, activeMonth, z, now)
                : null;
            ActivityScreenBinder.Prepared actPrep = ("Activity".equals(activePage) || "Daily".equals(activePage) || "Transactions".equals(activePage))
                ? ActivityScreenBinder.prepare(inboxData.financial, inboxData.finance, inboxData.adjusted, rules, inboxData.spending, z, now)
                : null;
            InsightsScreenBinder.Prepared insPrep = ("Insights".equals(activePage) || "Analytics".equals(activePage) || "Spending".equals(activePage))
                ? InsightsScreenBinder.prepare(activeMonth, inboxData.totals, inboxData.spending, inboxData.financial, inboxData.derived,
                    inboxData.finance, inboxData.adjusted, rules, WaitListStore.skippedTotalPaise(this), z, now)
                : null;
            long t2 = System.nanoTime();
            android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                "startup_read=%.1fms inbox_data=%.1fms messages=%d",
                (t1 - t0) / 1e6, (t2 - t1) / 1e6, inboxData.items.size()));
            return new LoadedInboxBundle(inboxData, todayPrep, planPrep, actPrep, insPrep, activeMonth, rev, preview);
        };
        java.util.function.Consumer<LoadedInboxBundle> done = bundle -> {
            loadingArchive = false;
            var result = bundle.inbox();
            setInbox(result);
            if (bundle.revision() == WorkbenchStore.revision() && bundle.demoMode() == demo) {
                syncExternalDirtyDelta();
                LocalDate today = LocalDate.now(zone);
                if (bundle.today() != null) {
                    putPrepared(CACHE_TODAY, null, bundle.revision(), scopeEpoch(CACHE_TODAY, null),
                        bundle.demoMode(), zone, today, bundle.today().computedAt(), bundle.today());
                }
                if (bundle.plan() != null) {
                    putPrepared(CACHE_PLAN, bundle.targetMonth(), bundle.revision(), scopeEpoch(CACHE_PLAN, bundle.targetMonth()),
                        bundle.demoMode(), zone, today, bundle.plan().computedAt(), bundle.plan());
                }
                if (bundle.activity() != null) {
                    putPrepared(CACHE_ACTIVITY, null, bundle.revision(), scopeEpoch(CACHE_ACTIVITY, null),
                        bundle.demoMode(), zone, today, bundle.activity().computedAt(), bundle.activity());
                }
                if (bundle.insights() != null) {
                    putPrepared(CACHE_INSIGHTS, bundle.targetMonth(), bundle.revision(), scopeEpoch(CACHE_INSIGHTS, bundle.targetMonth()),
                        bundle.demoMode(), zone, today, bundle.insights().computedAt(), bundle.insights());
                }
            }
            archiveReady = true;
            freshnessState = "loaded";
            lastLoadedAt = System.currentTimeMillis();
            saveHomeSnapshot();
            render();
            logHomeVisible(processStartMs);
            ensureDestinationData();
            openNoticeIfReady();
            runPendingWidgetAction();
            scheduleIdleMaintenance(true);
            completeArchiveWaiters();
        };
        runBackground(task, done);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (selectIntentTab(intent)) {
            clearSelection();
            visible = RECENT_MESSAGES;
            render();
            openNoticeIfReady();
            runPendingWidgetAction();
            scheduleRecentSms();
        }
    }

    private String pendingWidgetAction;
    private String pendingWidgetFp;

    private void registerShortcuts() {
        var shortcuts = getSystemService(android.content.pm.ShortcutManager.class);
        if (shortcuts == null) return;
        var intent = new Intent(this, MainActivity.class)
            .setAction(PaydayWidgetRenderer.ACTION_CHECK_BEFORE_BUY);
        var checkBuy = new android.content.pm.ShortcutInfo.Builder(this, "check_before_buy_dynamic")
            .setShortLabel(getString(R.string.check_buy_short))
            .setLongLabel(getString(R.string.check_buy_long))
            .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.trip_upi))
            .setIntent(intent)
            .build();
        shortcuts.setDynamicShortcuts(Collections.singletonList(checkBuy));
    }

    private Map<String, Ledger.Message> messagesById = Collections.emptyMap();

    private void runPendingWidgetAction() {
        if (pendingWidgetAction == null) return;
        if (!archiveReady) { if (store != null) loadFullInboxAsync(android.os.SystemClock.elapsedRealtime(), summaryReady); return; }
        String action = pendingWidgetAction;
        String fp = pendingWidgetFp;
        pendingWidgetAction = null;
        pendingWidgetFp = null;
        if (PaydayWidgetRenderer.ACTION_SETUP_PAYDAY.equals(action) || WidgetType.ROUTE_SET_PACE.equals(action)) {
            whenUnlocked(this::paydayPlan);
        } else if (PaydayWidgetRenderer.ACTION_CHECK_BEFORE_BUY.equals(action)
                || WidgetType.ROUTE_PAUSE.equals(action)
                || WidgetType.ROUTE_WAITING.equals(action)) {
            whenUnlocked(this::checkBeforeYouBuy);
        } else if (WidgetType.ROUTE_BUDGETS.equals(action)) {
            whenUnlocked(() -> withFullArchive(() -> dailyScreen().budgets()));
        } else if (WidgetType.ROUTE_LABEL_SPENDING.equals(action)) {
            whenUnlocked(this::bulkReview);
        } else if (WidgetType.ROUTE_NEEDS_YOU.equals(action) && fp != null && !fp.isEmpty()) {
            var message = messagesById.get(fp);
            if (message != null) whenUnlocked(() -> showMessage(message));
        }
    }

    private void openNoticeIfReady() {
        var intent=getIntent();
        var uri=intent.getData();
        if (!FinanceAlerts.OPEN_SPENDING.equals(intent.getAction()) || uri==null
                || !"notice".equals(uri.getHost()) || uri.getPathSegments().size()!=2) return;
        if (!archiveReady) { if (store != null) loadFullInboxAsync(android.os.SystemClock.elapsedRealtime(), summaryReady); return; }
        intent.setData(null);
        var path=uri.getPathSegments();
        if ("pledge".equals(path.get(0))) {
            whenUnlocked(() -> openPledgeDialog(path.get(1)));
            return;
        }
        String suggestedCategory=uri.getQueryParameter("category");
        whenUnlocked(() -> runBackground(() -> {
            var synced = canReadSms() ? store.syncNewSms() : null;
            return new InboxData(synced == null ? store.read() : synced);
        }, data -> {
            setInbox(data);
            var message = messagesById.get(path.get(1));
            if (message != null) {
                if ("paid".equals(path.get(0)) || "snooze".equals(path.get(0))) {
                    var bill = DueReminder.from(message,daily);
                    if (bill == null || bill.closed(daily)) return;
                    boolean paid = "paid".equals(path.get(0));
                    String label = paid ? (bill.paise() > 0 ? "Mark paid" : "Mark done") : "Snooze one day";
                    PrivacyDialog.builder(this).setTitle(label + "?").setMessage(bill.label())
                        .setNegativeButton(R.string.ui_button_cancel_19766e,null).setPositiveButton(label,(dialog,which) ->
                            saveDaily(state -> paid ? state.with("paid:"+bill.id(),"1") :
                                state.with("snooze:"+bill.id(),Long.toString(java.time.ZonedDateTime.now(zone).plusDays(1).toInstant().toEpochMilli()))
                                    .with("notified:"+bill.id(),""), () -> getSystemService(android.app.NotificationManager.class).cancel("bill:"+bill.id(),717))).show();
                    return;
                }
                if ("payday".equals(path.get(0))) paydayPlan();
                else if ("accounts".equals(path.get(0))) navigate("Accounts");
                else if ("commitments".equals(path.get(0))) navigate("Plan");
                else if ("refund".equals(path.get(0))) {
                    runBackground(() -> RefundMatchController.candidates(store.read(), message),
                        candidates -> RefundMatchController.show(this, message, candidates));
                }
                else if("category".equals(path.get(0))) notificationCategory(message,suggestedCategory); else showMessage(message);
                return;
            }
            toast("Connect SMS or import this message to open the transaction.");
        }));
    }

    private void notificationCategory(Ledger.Message message, String suggested) {
        if (message.hasSplit() || message.hasPeople()) { editCategory(message); return; }
        var dialog = privateDialog();
        var panel = column();
        panel.setPadding(dp(20),dp(12),dp(20),dp(24));
        panel.setBackground(shape(SURFACE,20));
        text(panel,"Categorize",20,INK,true);
        String merchant = CategoryReview.merchant(message);
        text(panel,merchant.isEmpty()?message.sender:merchant,17,INK,true);
        var amount = Ledger.expense(message);
        if (amount != null) text(panel,"−"+money(amount),22,theme.expense(),true);
        var currentAllocations=daily.allocations(adjustments,message);
        String currentCategory=currentAllocations.size()==1?currentAllocations.keySet().iterator().next():Ledger.category(message);
        String[] selected = {daily.categories().contains(suggested) ? suggested : currentCategory};
        text(panel,"Suggested and all categories",12,MUTED,false);
        var choices = new java.util.ArrayList<Button>();
        java.util.function.Consumer<String> choose = category -> {
            selected[0]=category;
            for (var chip:choices) {
                boolean active=category.equals(chip.getTag());
                chip.setTextColor(active?ThemeTokens.accessible(0xFF21151E,PINE,4.5):INK);
                chip.setBackground(shape(active?PINE:PALE,20));
            }
        };
        var categories = new java.util.LinkedHashSet<String>();
        if (daily.categories().contains(suggested)) categories.add(suggested);
        categories.add(Ledger.category(message));
        categories.addAll(daily.categories());
        LinearLayout line = null; int index=0;
        for (String category:categories) {
            if (!daily.categories().contains(category)) continue;
            if (index++%3==0) { line=new LinearLayout(this); panel.addView(line); }
            var chip = button(line,daily.displayName(category),()->choose.accept(category));
            chip.setTag(category); chip.setTextSize(12);
            chip.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1)); choices.add(chip);
        }
        choose.accept(selected[0]);
        var remember = new Switch(this);
        remember.setText("Always use for "+(merchant.isEmpty()?"this merchant":merchant));
        remember.setTextColor(INK); remember.setMinHeight(dp(48));
        remember.setEnabled(!merchant.isEmpty()); panel.addView(remember);
        button(panel,"Save",()-> {
            if (!daily.categories().contains(selected[0])) { toast("Choose a category"); return; }
            String category=selected[0], vendor=DailyLedger.key(merchant);
            boolean always=remember.isChecked();
            if (!always && message.categoryOverride == null) {
                dialog.dismiss();
                saveTransactionCategory(message, category,
                    () -> worker.execute(() -> NotificationFactory.updateCategory(this, message, category)), null);
                return;
            }
            saveDaily(d -> {
                var next=d.with("category:"+message.fingerprint(),category);
                if (always) next=next.with("merchant:"+vendor,category)
                    .with("merchantdate:"+vendor,Long.toString(System.currentTimeMillis()));
                return next;
            },()-> { worker.execute(() -> NotificationFactory.updateCategory(this,message,category)); dialog.dismiss(); toast("Category saved"); });
        });
        var scroll=new ScrollView(this); scroll.addView(panel); dialog.setContentView(scroll);
        var window=dialog.getWindow();
        if (window!=null) { window.setBackgroundDrawableResource(android.R.color.transparent); window.setGravity(Gravity.BOTTOM); }
        dialog.show();
        if (window!=null) window.setLayout(-1,-2);
    }

    private boolean selectIntentTab(Intent intent) {
        if (WidgetRenderer.ACTION_WIDGET_LINK.equals(intent.getAction())) {
            var uri = intent.getData();
            String route = uri != null && !uri.getPathSegments().isEmpty()
                ? uri.getPathSegments().get(0)
                : intent.getStringExtra(WidgetRenderer.EXTRA_WIDGET_ROUTE);
            if (route == null) route = WidgetType.ROUTE_TODAY;
            String fp = uri != null ? uri.getQueryParameter("fp") : intent.getStringExtra(WidgetRenderer.EXTRA_WIDGET_FP);
            switch (route) {
                case WidgetType.ROUTE_ACTIVITY -> {
                    page = "Activity";
                    dailyMethod = "All methods";
                }
                case "activity_upi" -> {
                    page = "Activity";
                    expandedSpendingDay = LocalDate.now(zone);
                    activityMonth = YearMonth.from(expandedSpendingDay);
                    dailySearch = "";
                    dailyMethod = "UPI";
                    oldestFirst = false;
                    dailyRows = 25;
                }
                case WidgetType.ROUTE_PLAN -> page = "Plan";
                case WidgetType.ROUTE_DEDUCTIONS -> page = "Deductions";
                case WidgetType.ROUTE_INSIGHTS -> {
                    page = "Insights";
                    month = YearMonth.now(zone);
                }
                case WidgetType.ROUTE_ACCOUNTS -> page = "Accounts";
                case WidgetType.ROUTE_SETTINGS_WIDGETS -> page = "Settings";
                case WidgetType.ROUTE_BUDGETS -> {
                    page = "Plan";
                    pendingWidgetAction = WidgetType.ROUTE_BUDGETS;
                }
                case WidgetType.ROUTE_LABEL_SPENDING -> {
                    page = "Insights";
                    pendingWidgetAction = WidgetType.ROUTE_LABEL_SPENDING;
                }
                case WidgetType.ROUTE_PAUSE, WidgetType.ROUTE_WAITING, WidgetType.ROUTE_SET_PACE -> {
                    page = homePageName();
                    pendingWidgetAction = route;
                }
                case WidgetType.ROUTE_NEEDS_YOU -> {
                    page = homePageName();
                    pendingWidgetAction = WidgetType.ROUTE_NEEDS_YOU;
                    pendingWidgetFp = fp;
                }
                default -> page = homePageName();
            }
            return true;
        }
        if (PaydayWidget.OPEN.equals(intent.getAction())) { page = homePageName(); return true; }
        if (PaydayWidgetRenderer.ACTION_SETUP_PAYDAY.equals(intent.getAction())) {
            page = homePageName();
            pendingWidgetAction = PaydayWidgetRenderer.ACTION_SETUP_PAYDAY;
            return true;
        }
        if (PaydayWidgetRenderer.ACTION_CHECK_BEFORE_BUY.equals(intent.getAction())) {
            page = homePageName();
            pendingWidgetAction = PaydayWidgetRenderer.ACTION_CHECK_BEFORE_BUY;
            return true;
        }
        if (UpiPaydayWidget.OPEN.equals(intent.getAction())) {
            page = "Activity";
            expandedSpendingDay = LocalDate.now(zone);
            activityMonth = YearMonth.from(expandedSpendingDay);
            dailySearch = "";
            dailyMethod = "UPI";
            oldestFirst = false;
            dailyRows = 25;
            return true;
        }
        if (CardPaydayWidget.OPEN.equals(intent.getAction()) || CreditCardWidget.OPEN.equals(intent.getAction())) {
            page = "Accounts";
            return true;
        }
        if (DailySpendingWidget.OPEN.equals(intent.getAction())) {
            page = "Activity";
            expandedSpendingDay = LocalDate.now(zone);
            activityMonth = YearMonth.from(expandedSpendingDay);
            dailySearch = "";
            dailyMethod = "All methods";
            oldestFirst = false;
            dailyRows = 25;
            return true;
        }
        if (SpendingWidget.OPEN.equals(intent.getAction()) || FinanceAlerts.OPEN_SPENDING.equals(intent.getAction())) {
            page = "Insights";
            month = YearMonth.now(zone);
            return true;
        }
        String tab = intent.getStringExtra(TAB_EXTRA);
        if ("Backup".equals(tab)) { page = "Backup"; return true; }
        if (tab == null || (!Arrays.asList(TABS).contains(tab)
                && !Arrays.asList("Home", "Transactions", "Analytics", "Trips", "Accounts", "Settings", "Inbox", "Offers", "Daily", "Spending").contains(tab))) return false;
        if ("Trips".equals(tab)) { whenUnlocked(this::openTrips); return true; }
        page = switch (tab) {
            case "Home" -> "Today";
            case "Transactions", "Daily" -> "Activity";
            case "Analytics", "Spending" -> "Insights";
            default -> tab;
        };
        return true;
    }

    boolean offersPage() { return "Offers".equals(page); }

    boolean messagePage() { return offersPage() || "Inbox".equals(page); }

    ThemeTokens theme;

    private void resolveTheme() {
        theme = themeTokens();
        PAPER = theme.background();
        SURFACE = theme.surface();
        INK = theme.ink();
        MUTED = theme.muted();
        OUTLINE = theme.border();
        PINE = theme.accent();
        PALE = MINT = theme.tint();
        MINT_INK = PINE;
        DEEP = theme.hero();
        ON_DEEP = theme.onHero();
        EXPENSE_BAR = theme.expense();
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(SURFACE);
        getWindow().getDecorView().setSystemUiVisibility(theme.dark() ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private void buildShell() {
        resolveTheme();
        int themeSig = Objects.hash(PAPER, SURFACE, INK, PINE, theme.dark());
        if (root != null && renderedThemeHash == themeSig && currentScroll != null && content != null
                && shellHeader != null && shellUndoSlot != null && shellNavigation != null) {
            return;
        }
        renderedThemeHash = themeSig;
        root = (LinearLayout) getLayoutInflater().inflate(R.layout.shell_main, null);
        root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard));
            }
            return insets;
        });
        setContentView(root);
        shellHeader = root.findViewById(R.id.shell_header);
        busyBar = root.findViewById(R.id.shell_busy_bar);
        busyStatus = root.findViewById(R.id.shell_busy_status);
        ProgressBar shellProgress = root.findViewById(R.id.shell_busy_progress);
        shellProgress.setIndeterminateTintList(ColorStateList.valueOf(PINE));
        currentScroll = root.findViewById(R.id.shell_scroll);
        FrameLayout wrapper = root.findViewById(R.id.shell_scroll_host);
        content = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = Math.min(View.MeasureSpec.getSize(widthSpec), dp(680));
                super.onMeasure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), heightSpec);
            }
        };
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dim(R.dimen.page_padding_h), 0, dim(R.dimen.page_padding_h), dim(R.dimen.page_padding_v) + dp(8));
        wrapper.addView(content, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        shellUndoSlot = root.findViewById(R.id.shell_undo_slot);
        shellNavigation = root.findViewById(R.id.shell_bottom_nav);
        shellNavigation.setBackgroundColor(SURFACE);
        shellNavDivider = root.findViewById(R.id.shell_nav_divider);
        shellNavDivider.setBackgroundColor(theme.divider());
        navTabItems.clear();
        shellNavigation.removeAllViews();
        for (int i = 0; i < TABS.length; i++) navigationTab(shellNavigation, TABS[i], TAB_ICONS[i]);
    }

    void render() {
        buildShell();
        showPage(page);
    }

    private void showPage(String targetPage) {
        final long debugTapStartNs = BuildConfig.DEBUG ? System.nanoTime() : 0L;
        if (targetPage != null && !targetPage.isEmpty()) page = targetPage;
        else if (page.isEmpty()) page = homePageName();
        resolveTheme();
        int themeSig = Objects.hash(PAPER, SURFACE, INK, PINE, theme.dark());
        if (root == null || renderedThemeHash != themeSig || currentScroll == null || content == null
                || shellHeader == null || shellUndoSlot == null || shellNavigation == null) {
            buildShell();
        }
        String destination = page + ":" + (messagePage() ? Objects.toString(threadSender, "")
            : ("Daily".equals(page) || "Activity".equals(page)) ? activityMonth.toString()
            : ("Spending".equals(page) || "Insights".equals(page)) ? month.toString() : "");
        if (root != null && "Today".equals(page) && destination.equals(renderedDestination) && content != null && currentScroll != null) {
            int previousY = currentScroll.getScrollY();
            content.removeAllViews();
            todayShellScreen();
            updateBusyBar();
            updateUndoSlot();
            if (previousY != 0) {
                currentScroll.post(() -> {
                    if (currentScroll != null && destination.equals(renderedDestination)) {
                        currentScroll.scrollTo(0, previousY);
                    }
                });
            }
            if (BuildConfig.DEBUG) logDebugTabFrame(page, destination, debugTapStartNs);
            return;
        }
        if (renderedDestination != null && currentScroll != null && !destination.equals(renderedDestination)) {
            tabScrollY.put(renderedDestination, currentScroll.getScrollY());
        }
        final int targetY = destination.equals(renderedDestination)
            ? currentScroll.getScrollY()
            : tabScrollY.getOrDefault(destination, 0);
        renderedDestination = destination;
        inboxRows = null;
        inboxCount = null;
        selectionCount = null;
        deleteSelected = null;
        selectShown = null;
        accountsEyeButton = null;
        accountsBalanceUpdater = null;
        balanceHistoryUpdater = null;

        shellHeader.removeAllViews();
        if (!Arrays.asList(TABS).contains(page)) {
            var backBtn = circularHeaderButton(R.drawable.trip_back, "Back", () -> {
                if ("Balance history".equals(page)) navigate("Accounts");
                else if ("Deductions".equals(page)) navigate("Plan");
                else if ("Appearance".equals(page) || "Backup".equals(page) || "Inbox".equals(page)) navigate("Settings");
                else navigate("Today");
            });
            var backLp = new LinearLayout.LayoutParams(dp(ThemeTokens.TOUCH), dp(ThemeTokens.TOUCH));
            backLp.setMarginEnd(dp(12));
            backBtn.setLayoutParams(backLp);
            shellHeader.addView(backBtn);
        }
        var title = column();
        shellHeader.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if ("Today".equals(page)) {
            text(title, LocalDate.now(zone).format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), 14, MUTED, false)
                .setPadding(0, 0, 0, dp(2));
        }
        if (demo) text(title, "Sample Data", 12, MINT_INK, true);
        String heading = !offersPage() && messagePage() && threadSender != null ? "Conversation"
            : "Inbox".equals(page) ? "Source Messages"
            : "Balance history".equals(page) ? "Balance History"
            : page;
        var screenTitle = text(title, heading, 28, INK, true);
        screenTitle.setPadding(0, 0, 0, 0);
        if (android.os.Build.VERSION.SDK_INT >= 28) screenTitle.setAccessibilityHeading(true);
        if ("Plan".equals(page)) {
            preparePlanInBackground();
            var plan = cachedPreparedValue(CACHE_PLAN, month, PlanScreenBinder.Prepared.class);
            String planSubtitle = plan != null ? plan.subtitle() : PlanScreenBinder.quickSubtitle(daily, zone);
            text(title, planSubtitle, 14, MUTED, false)
                .setPadding(0, dp(2), 0, 0);
        } else if ("Deductions".equals(page)) {
            text(title, "Balance After Commitments", 14, MUTED, false)
                .setPadding(0, dp(2), 0, 0);
        }

        if ("Today".equals(page)) {
            var bellWrap = new FrameLayout(this);
            var bellBtn = circularHeaderButton(R.drawable.ic_bell, "Alerts",
                () -> whenUnlocked(() -> startActivity(new Intent(this, AlertsActivity.class))));
            bellWrap.addView(bellBtn);
            boolean hasAttention = hasUnresolvedNeedsYou();
            if (hasAttention) {
                var dot = new View(this);
                dot.setBackground(ThemeAttrs.rounded(this, theme.attention(), 99, 0));
                var dotLp = new FrameLayout.LayoutParams(dp(9), dp(9), Gravity.TOP | Gravity.END);
                dotLp.setMargins(0, dp(8), dp(8), 0);
                bellWrap.addView(dot, dotLp);
            }
            var bellLp = new LinearLayout.LayoutParams(-2, -2);
            bellLp.setMarginEnd(dp(8));
            shellHeader.addView(bellWrap, bellLp);
            shellHeader.addView(circularHeaderButton(R.drawable.nav_settings, "Settings", () -> navigate("Settings")));
        } else if ("Activity".equals(page) || "Daily".equals(page) || "Transactions".equals(page)) {
            var searchBtn = circularHeaderButton(R.drawable.finance_search, "Search Payments", this::editDailyFilters);
            var sLp = new LinearLayout.LayoutParams(dp(ThemeTokens.TOUCH), dp(ThemeTokens.TOUCH));
            sLp.setMarginEnd(dp(8));
            shellHeader.addView(searchBtn, sLp);
            boolean filterActive = !dailySearch.isEmpty() || !"All methods".equals(dailyMethod) || oldestFirst;
            var filterBtn = circularHeaderButton(R.drawable.inbox_filter, "Filter and Sort", this::editDailyFilters);
            if (filterActive) filterBtn.setColorFilter(theme.accent());
            shellHeader.addView(filterBtn);
        } else if ("Insights".equals(page) || "Analytics".equals(page) || "Spending".equals(page)) {
            shellHeader.addView(InsightsScreenBinder.createMonthPill(this, theme, month, this::chooseInsightsMonth));
        } else if ("Accounts".equals(page)) {
            accountsEyeButton = circularHeaderButton(
                showBalance ? R.drawable.balance_hide : R.drawable.balance_show,
                showBalance ? "Hide Balances" : "Show Balances",
                this::toggleShowBalanceInPlace
            );
            shellHeader.addView(accountsEyeButton);
        }
        if (messagePage() && archiveReady) {
            var overflow = control(shellHeader, "⋮", false, "chip", () -> {});
            overflow.setTextSize(23);
            overflow.setContentDescription("More inbox actions");
            overflow.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
            overflow.setOnClickListener(view -> inboxActions(overflow));
        }

        updateBusyBar();
        content.removeAllViews();
        switch (page) {
            case "Today":
            case "Home":
                todayShellScreen();
                break;
            case "Plan": planShellScreen(); break;
            case "Deductions": deductionsScreen(); break;
            case "Accounts": accountsScreen(); break;
            case "Balance history": balanceTrend(); break;
            case "Insights":
            case "Analytics":
            case "Spending":
                insightsScreen();
                break;
            case "Activity":
            case "Daily":
            case "Transactions":
                activityScreen();
                break;
            case "Settings": workbenchSettings(); break;
            case "Appearance": appearanceScreen(); break;
            case "Backup": backup(); break;
            default: inbox();
        }
        if (targetY != 0) {
            currentScroll.post(() -> {
                if (currentScroll != null && destination.equals(renderedDestination)) {
                    currentScroll.scrollTo(0, targetY);
                }
            });
        } else {
            currentScroll.scrollTo(0, 0);
        }

        updateUndoSlot();
        updateNavigationTabs();
        if (BuildConfig.DEBUG) logDebugTabFrame(page, destination, debugTapStartNs);
    }

    private void logDebugTabFrame(String tabName, String destination, long startNs) {
        final double uiMs = (System.nanoTime() - startNs) / 1e6;
        final boolean placeholder = renderedShowingPlaceholder;
        android.view.Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {
            if (!isDestroyed() && destination.equals(renderedDestination)) {
                double frameMs = (System.nanoTime() - startNs) / 1e6;
                android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                    "tab_switch tab=%s ui_ms=%.2f first_frame_ms=%.2f placeholder=%s archive_ready=%s",
                    tabName, uiMs, frameMs, placeholder, archiveReady));
            }
        });
    }

    private void updateUndoSlot() {
        if (shellUndoSlot == null) return;
        if (activeUndoLabel != null && activeUndoAction != null) {
            shellUndoSlot.removeAllViews();
            shellUndoSlot.setVisibility(View.VISIBLE);
            var undoView = new WorkbenchUndoBarView(this);
            undoView.bind(activeUndoLabel, theme, activeUndoAction, () -> {
                activeUndoLabel = null;
                activeUndoAction = null;
                showPage(page);
            });
            shellUndoSlot.addView(undoView);
        } else if (shellUndoSlot.getVisibility() != View.GONE || shellUndoSlot.getChildCount() > 0) {
            shellUndoSlot.removeAllViews();
            shellUndoSlot.setVisibility(View.GONE);
        }
    }

    private boolean isNavTabSelected(String destination) {
        return page.equals(destination)
            || ("Today".equals(destination) && "Home".equals(page))
            || ("Activity".equals(destination) && ("Daily".equals(page) || "Transactions".equals(page)))
            || ("Insights".equals(destination) && ("Analytics".equals(page) || "Spending".equals(page)));
    }

    private void updateNavigationTabs() {
        if (navTabItems.isEmpty()) return;
        int activeColor = theme.accent();
        for (var item : navTabItems) {
            boolean selected = isNavTabSelected(item.destination);
            int color = selected ? activeColor : MUTED;
            if (item.tab.isSelected() == selected && item.appliedColor == color) continue;
            item.tab.setSelected(selected);
            item.icon.setColorFilter(color);
            item.label.setTextColor(color);
            item.label.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            item.appliedColor = color;
        }
    }

    private ImageButton circularHeaderButton(int iconRes, String desc, Runnable click) {
        var btn = new ImageButton(this);
        btn.setImageResource(iconRes);
        btn.setColorFilter(INK);
        btn.setBackground(ThemeAttrs.rounded(this, theme.surfaceRaised(), 99, theme.divider()));
        btn.setScaleType(ImageView.ScaleType.CENTER);
        btn.setContentDescription(desc);
        btn.setTooltipText(desc);
        btn.setOnClickListener(v -> click.run());
        int size = dp(ThemeTokens.TOUCH);
        btn.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return btn;
    }

    private boolean hasUnresolvedNeedsYou() {
        var todayPrep = cachedPreparedValue(CACHE_TODAY, null, TodayScreenBinder.Prepared.class);
        if (todayPrep != null && todayPrep.needs() != null) return true;
        return AlertHistory.hasUnreadCached(this);
    }

    private void todayShellScreen() {
        prepareTodayInBackground();
        var todayPrep = cachedPreparedValue(CACHE_TODAY, null, TodayScreenBinder.Prepared.class);
        renderedShowingPlaceholder = (todayPrep == null);
        renderedContentSignature = signatureOf(todayPrep);
        if (importingSms || migratingStorage) importProgressCard();
        var snapshot = (todayPrep != null || GateActivity.pinEnabled(this)) ? null : HomeSnapshot.read(this);
        freshnessBanner(snapshot);
        weeklyAllowanceCard();
        View todayView = TodayScreenBinder.inflateAndBind(
            this, content, theme, todayPrep != null, summaryReady, demo, showBalance, importingSms,
            selectedHistory(), todayPrep == null ? Collections.emptyList() : todayPrep.messages(), cardAccounts,
            todayPrep == null ? daily : todayPrep.daily(), todayPrep == null ? adjustments : todayPrep.adjustments(),
            homeActions, snapshot, zone, todayPrep,
            new TodayScreenBinder.Callbacks() {
                @Override public void openAccounts() { navigate("Accounts"); }
                @Override public void openPaydaySetup() { paydayPlan(); }
                @Override public void openPlan() { navigate("Plan"); }
                @Override public void openPauseBeforeBuying() { checkBeforeYouBuy(); }
                @Override public void openPausedItems() { checkBeforeYouBuy(); }
                @Override public void openConnectSms() { connectSms(); }
                @Override public void openImportXml() { choose(IMPORT, false); }
                @Override public void openDemo() { openDemoData(); }
                @Override public void openMessage(Ledger.Message message) { showMessage(message); }
                @Override public void resolveTransferHold(TransferDetector.Suggestion hold, FlowType chosenFlow) {
                    var debit = hold.debit();
                    var amt = debit.transaction() == null ? BigDecimal.ZERO : debit.transaction().amount;
                    String pairFp = chosenFlow == FlowType.TRANSFER && hold.credit() != null ? hold.credit().fingerprint() : null;
                    if (chosenFlow == FlowType.NOT_ME) recordNotMeAlert(debit, amt);
                    String label = chosenFlow == FlowType.TRANSFER ? "Marked Pair as Transfer"
                        : chosenFlow == FlowType.SPEND ? "Kept as Spending" : "Flagged as Not Me";
                    applyFlowBatchWithUndo(List.of(debit), chosenFlow, pairFp, null, null, label);
                }
                @Override public void resolveUnusualDebit(Ledger.Message message, FlowType chosenFlow) {
                    var amt = message.transaction() == null ? BigDecimal.ZERO : message.transaction().amount;
                    if (chosenFlow == FlowType.NOT_ME) recordNotMeAlert(message, amt);
                    String label = chosenFlow == FlowType.TRANSFER ? "Marked as Transfer"
                        : chosenFlow == FlowType.SPEND ? "Confirmed as Spending" : "Flagged as Not Me";
                    applyFlowBatchWithUndo(List.of(message), chosenFlow, null, null, null, label);
                }
                @Override public void dismissLargeUnlabeled(Ledger.Message message, boolean markNotSpend) {
                    if (markNotSpend) {
                        applyFlowBatchWithUndo(List.of(message), FlowType.EXCLUDED, null, null, null, "Marked as Not Spending");
                    } else {
                        saveDaily(d -> d.with("needsdismiss:" + message.fingerprint(), "1"), () -> toast("Dismissed Prompt"));
                    }
                }
                @Override public void openTransactionDetails(Ledger.Message message) { showMessage(message); }
                @Override public void markBillPaid(DueReminder bill) {
                    saveDaily(d -> d.with("paid:" + bill.id(), "1"), () -> toast("Marked " + bill.label() + " Paid"));
                }
                @Override public void dismissBillPrompt(String billId) {
                    saveDaily(d -> d.with("needsdismiss:" + billId, "1"), () -> toast("Dismissed Reminder Prompt"));
                }
            }
        );
        content.addView(todayView);
        SupportReminderBinder.bind(this, content, theme, this::render);
    }

    private static final String CACHE_TODAY = "Today";
    private static final String CACHE_PLAN = "Plan";
    private static final String CACHE_INSIGHTS = "Insights";
    private static final String CACHE_ACTIVITY = "Activity";
    private static final String CACHE_DEDUCTIONS = "Deductions";
    private static final String CACHE_ACCOUNTS = "Accounts";
    private static final String CACHE_BALANCE_HISTORY = "Balance history";

    private long cardSettingsVersion;

    private record PreparedEntry<T>(T value, long revision, long version, boolean demoMode, ZoneId zone,
                                    LocalDate computedDate, long computedAt) {
        boolean isCurrent(long rev, long scopeEpoch, boolean preview, ZoneId z, LocalDate today) {
            return (revision == rev || version == scopeEpoch)
                && version == scopeEpoch
                && demoMode == preview
                && Objects.equals(zone, z)
                && Objects.equals(computedDate, today);
        }
    }

    private final PreparedCache<PreparedCache.Key, PreparedEntry<?>> preparedCache = new PreparedCache<>(3);
    private long observedStoreRevision = WorkbenchStore.revision();
    private long todayEpoch;
    private long planEpoch;
    private long activityEpoch;
    private long deductionsEpoch;
    private long accountsEpoch;
    private long balanceHistoryEpoch;
    private long insightsGlobalEpoch;
    private final Set<String> dirtyAccountKeys = new HashSet<>();
    private final Set<String> dirtyCardKeys = new HashSet<>();
    private boolean dirtyAccountsAll;
    private boolean dirtyCardsAll;
    private final Map<YearMonth, Long> insightsMonthEpochs = new HashMap<>();
    private LocalDate lastCacheDay;
    private ZoneId lastCacheZone;

    private void dropStaleDateOrZoneEntries(LocalDate today, ZoneId currentZone) {
        if (Objects.equals(lastCacheDay, today) && Objects.equals(lastCacheZone, currentZone)) return;
        lastCacheDay = today;
        lastCacheZone = currentZone;
        preparedCache.removeEntriesIf((k, e) -> !Objects.equals(e.zone(), currentZone) || !Objects.equals(e.computedDate(), today));
    }

    private void syncExternalDirtyDelta() {
        long currentRev = WorkbenchStore.revision();
        if (currentRev == observedStoreRevision) return;
        var delta = WorkbenchStore.dirtyDeltaSince(observedStoreRevision);
        observedStoreRevision = currentRev;
        invalidateForDelta(delta);
    }

    private void invalidateForDelta(WorkbenchStore.DirtyDelta delta) {
        if (delta == null || delta.isEmpty()) return;
        if (delta.globalReset()) {
            insightsGlobalEpoch++;
            todayEpoch++;
            planEpoch++;
            activityEpoch++;
            deductionsEpoch++;
            accountsEpoch++;
            balanceHistoryEpoch++;
            dirtyAccountsAll = true;
            dirtyCardsAll = true;
            dirtyAccountKeys.clear();
            dirtyCardKeys.clear();
            return;
        }
        if (!delta.months().isEmpty()) {
            for (var m : delta.months()) {
                insightsMonthEpochs.merge(m, 1L, Long::sum);
                insightsMonthEpochs.merge(m.plusMonths(1), 1L, Long::sum);
            }
            activityEpoch++;
            todayEpoch++;
            planEpoch++;
            deductionsEpoch++;
        }
        if (delta.touchesDaily()) {
            todayEpoch++;
            planEpoch++;
            deductionsEpoch++;
            activityEpoch++;
        }
        if (delta.touchesBalances()) {
            accountsEpoch++;
            balanceHistoryEpoch++;
            todayEpoch++;
            planEpoch++;
            deductionsEpoch++;
            if (delta.accountKeys().isEmpty()
                    || delta.accountKeys().contains(WorkbenchStore.DirtyDelta.ALL_ACCOUNTS_SENTINEL)) {
                dirtyAccountsAll = true;
            } else {
                dirtyAccountKeys.addAll(delta.accountKeys());
            }
        }
        if (delta.touchesCards()) {
            accountsEpoch++;
            deductionsEpoch++;
            if (delta.cardKeys().isEmpty()
                    || delta.cardKeys().contains(WorkbenchStore.DirtyDelta.ALL_ACCOUNTS_SENTINEL)) {
                dirtyCardsAll = true;
            } else {
                dirtyCardKeys.addAll(delta.cardKeys());
            }
        }
    }

    private long monthEpoch(YearMonth targetMonth) {
        return targetMonth == null ? 0L : insightsMonthEpochs.getOrDefault(targetMonth, 0L);
    }

    private long scopeEpoch(String screen, YearMonth targetMonth) {
        if (CACHE_INSIGHTS.equals(screen)) return insightsGlobalEpoch + monthEpoch(targetMonth);
        if (CACHE_PLAN.equals(screen)) return planEpoch + insightsGlobalEpoch + monthEpoch(targetMonth);
        if (CACHE_TODAY.equals(screen)) return todayEpoch + insightsGlobalEpoch;
        if (CACHE_ACTIVITY.equals(screen)) return activityEpoch + insightsGlobalEpoch;
        if (CACHE_DEDUCTIONS.equals(screen)) return deductionsEpoch + cardSettingsVersion + insightsGlobalEpoch;
        if (CACHE_ACCOUNTS.equals(screen)) return accountsEpoch + cardSettingsVersion + insightsGlobalEpoch;
        if (CACHE_BALANCE_HISTORY.equals(screen)) return balanceHistoryEpoch + insightsGlobalEpoch;
        return insightsGlobalEpoch;
    }

    @SuppressWarnings("unchecked")
    private <T> PreparedEntry<T> cachedEntry(String screen, YearMonth targetMonth, Class<T> type) {
        syncExternalDirtyDelta();
        LocalDate today = LocalDate.now(zone);
        dropStaleDateOrZoneEntries(today, zone);
        long rev = WorkbenchStore.revision();
        long expectedEpoch = scopeEpoch(screen, targetMonth);
        var exactKey = new PreparedCache.Key(screen, targetMonth, demo, rev, zone);
        PreparedEntry<?> exact = preparedCache.get(exactKey);
        if (exact != null && type.isInstance(exact.value())
                && exact.isCurrent(rev, expectedEpoch, demo, zone, today)) {
            return (PreparedEntry<T>) exact;
        }
        PreparedEntry<?> latest = preparedCache.latestMatching(k ->
            Objects.equals(screen, k.screen()) && Objects.equals(targetMonth, k.month())
                && k.demo() == demo && Objects.equals(zone, k.zone()));
        if (latest != null && type.isInstance(latest.value())
                && latest.demoMode() == demo && Objects.equals(latest.zone(), zone)
                && Objects.equals(latest.computedDate(), today)) {
            return (PreparedEntry<T>) latest;
        }
        return null;
    }

    private <T> T cachedPreparedValue(String screen, YearMonth targetMonth, Class<T> type) {
        PreparedEntry<T> entry = cachedEntry(screen, targetMonth, type);
        return entry == null ? null : entry.value();
    }

    private <T> void putPrepared(String screen, YearMonth targetMonth, long rev, long scopeEpoch,
                                 boolean preview, ZoneId z, LocalDate computedDate, long computedAt, T value) {
        if (value == null) return;
        var key = new PreparedCache.Key(screen, targetMonth, preview, rev, z);
        preparedCache.removeIf(k -> k.sameScope(key));
        preparedCache.put(key, new PreparedEntry<>(value, rev, scopeEpoch, preview, z, computedDate, computedAt));
    }

    @Override protected void onLockCleared() {
        recoveredMonths.clear();
        archiveWaiters.clear();
        renderedDestination = null;
        renderedThemeHash = Integer.MIN_VALUE;
        renderedContentSignature = 0L;
        renderedShowingPlaceholder = false;
        tabScrollY.clear();
        if (content != null) content.removeAllViews();
    }

    @Override protected void onPinUnlocked() {
        renderedThemeHash = Integer.MIN_VALUE;
        if (root != null && !isDestroyed()) render();
    }

    private WorkbenchStore.WeeklyAllowanceState weeklyAllowanceState;
    private boolean preparingToday;
    private long todayPrepareFailedAt;
    private long renderedContentSignature;
    private boolean renderedShowingPlaceholder;

    private static long signatureOf(Object prepared) {
        if (prepared instanceof TodayScreenBinder.Prepared p) return p.contentSignature();
        if (prepared instanceof PlanScreenBinder.Prepared p) return p.contentSignature();
        if (prepared instanceof InsightsScreenBinder.Prepared p) return p.contentSignature();
        if (prepared instanceof ActivityScreenBinder.Prepared p) return p.contentSignature();
        if (prepared instanceof DeductionsModel.Prepared p) return p.contentSignature();
        if (prepared instanceof AccountsModel.AccountsPrepared p) return p.contentSignature();
        if (prepared instanceof AccountsModel.BalanceHistoryPrepared p) return p.contentSignature();
        return 0L;
    }

    private <T> void commitPreparedResult(
            String cacheScreen, YearMonth cacheMonth,
            long scope, boolean preview, ZoneId z,
            long computedAt, T out, boolean viewingCurrentPage
    ) {
        syncExternalDirtyDelta();
        if (scope != scopeEpoch(cacheScreen, cacheMonth) || preview != demo || !Objects.equals(z, zone)) return;
        LocalDate curDay = LocalDate.now(zone);
        long rev = WorkbenchStore.revision();
        long nextSig = signatureOf(out);
        putPrepared(cacheScreen, cacheMonth, rev, scope, preview, z, curDay, computedAt, out);
        if (CACHE_ACCOUNTS.equals(cacheScreen) && out instanceof AccountsModel.AccountsPrepared ap) {
            dirtyAccountKeys.clear();
            dirtyCardKeys.clear();
            dirtyAccountsAll = false;
            dirtyCardsAll = false;
            for (var b : ap.bankCards()) {
                putPrepared(CACHE_ACCOUNTS + ":bank:" + b.accountKey(), null, rev, scope, preview, z, curDay, computedAt, b);
            }
            for (var c : ap.visibleCards()) {
                putPrepared(CACHE_ACCOUNTS + ":card:" + AccountsModel.cardKey(c.id()), null, rev, scope, preview, z, curDay, computedAt, c);
            }
        }
        if (!viewingCurrentPage) return;
        if (!renderedShowingPlaceholder && renderedContentSignature == nextSig && nextSig != 0L) return;
        showPage(page);
    }

    List<Ledger.Message> financialInput(List<Ledger.Message> fallback) {
        return !financialMessagesCache.isEmpty() || fallback.isEmpty() ? financialMessagesCache : fallback;
    }

    private void prepareTodayInBackground() {
        syncExternalDirtyDelta();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        dropStaleDateOrZoneEntries(today, zone);
        long revision = WorkbenchStore.revision();
        long scope = scopeEpoch(CACHE_TODAY, null);
        if (preparingToday || (!archiveReady && !summaryReady && !demo) || now - todayPrepareFailedAt < 10_000) return;
        var hit = cachedEntry(CACHE_TODAY, null, TodayScreenBinder.Prepared.class);
        if (hit != null && hit.isCurrent(revision, scope, demo, zone, today)) return;
        var rows = financialInput(messages);
        var journal = daily;
        var adjusted = adjustments;
        var cachedLedger = cachedSpendingLedger;
        var cachedBalances = bankBalances;
        var cachedCards = cardAccounts;
        var activeStore = store;
        boolean full = archiveReady || demo;
        boolean preview = demo;
        ZoneId z = zone;
        preparingToday = true;
        tabWorker.execute(() -> {
            TodayScreenBinder.Prepared prepared = null;
            try {
                long skippedPaise = WaitListStore.skippedTotalPaise(this);
                if (full) {
                    var rules = activeStore != null && !preview ? activeStore.allPayeeRules() : PayeeRule.fromDaily(journal);
                    prepared = TodayScreenBinder.prepare(
                        rows, journal, adjusted, rules, cachedLedger, cachedBalances, cachedCards, null, skippedPaise, z, System.currentTimeMillis());
                } else if (activeStore != null) {
                    long todayStartMs = today.atStartOfDay(z).toInstant().toEpochMilli();
                    long sinceMs = recentWindowStartMs(journal, today, YearMonth.from(today), z);
                    var windowRows = activeStore.readFinancialMessagesInRange(sinceMs, System.currentTimeMillis() + 86_400_000L);
                    boolean hasPrior = activeStore.hasFinancialBefore(todayStartMs);
                    var rules = activeStore.allPayeeRules();
                    prepared = TodayScreenBinder.prepare(
                        windowRows, journal, adjusted, rules, null, cachedBalances, cachedCards, hasPrior, skippedPaise, z, System.currentTimeMillis());
                }
            } catch (Exception unavailable) {
                SafeLog.failure("MainActivity-prepare-today", unavailable);
            }
            final TodayScreenBinder.Prepared out = prepared;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                preparingToday = false;
                if (out == null) {
                    todayPrepareFailedAt = System.currentTimeMillis();
                    if ("Today".equals(page) || "Home".equals(page)) showPage(page);
                    return;
                }
                commitPreparedResult(CACHE_TODAY, null, scope, preview, z, out.computedAt(), out,
                    "Today".equals(page) || "Home".equals(page));
            });
        });
    }

    private static long recentWindowStartMs(DailyLedger journal, LocalDate today, YearMonth targetMonth, ZoneId z) {
        long fortyFiveDaysAgo = today.minusDays(45).atStartOfDay(z).toInstant().toEpochMilli();
        long monthStart = targetMonth.atDay(1).minusDays(4).atStartOfDay(z).toInstant().toEpochMilli();
        long start = Math.min(fortyFiveDaysAgo, monthStart);
        if (journal != null) {
            String rawSince = journal.get("payday:since");
            if (!rawSince.isEmpty()) {
                try {
                    long since = Long.parseLong(rawSince);
                    if (since > 0L) start = Math.min(start, since - 4L * 86_400_000L);
                } catch (NumberFormatException ignored) {}
            }
        }
        return start;
    }

    private boolean preparingPlan;
    private long planPrepareFailedAt;

    private void preparePlanInBackground() {
        syncExternalDirtyDelta();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        dropStaleDateOrZoneEntries(today, zone);
        long revision = WorkbenchStore.revision();
        YearMonth targetMonth = month;
        long scope = scopeEpoch(CACHE_PLAN, targetMonth);
        if (preparingPlan || (!archiveReady && !summaryReady && !demo) || now - planPrepareFailedAt < 10_000) return;
        var hit = cachedEntry(CACHE_PLAN, targetMonth, PlanScreenBinder.Prepared.class);
        if (hit != null && hit.isCurrent(revision, scope, demo, zone, today)) return;
        var rows = financialInput(messages);
        var journal = daily;
        var adjusted = adjustments;
        var balances = bankBalances;
        var cachedLedger = cachedSpendingLedger;
        var activeStore = store;
        boolean full = archiveReady || demo;
        boolean preview = demo;
        ZoneId z = zone;
        preparingPlan = true;
        tabWorker.execute(() -> {
            PlanScreenBinder.Prepared prepared = null;
            try {
                if (full) {
                    var rules = activeStore != null && !preview ? activeStore.allPayeeRules() : PayeeRule.fromDaily(journal);
                    prepared = PlanScreenBinder.prepare(rows, journal, adjusted, rules, balances, cachedLedger, targetMonth, z, System.currentTimeMillis());
                } else if (activeStore != null) {
                    long sinceMs = recentWindowStartMs(journal, today, targetMonth, z);
                    long endMs = Math.max(
                        System.currentTimeMillis() + 86_400_000L,
                        targetMonth.plusMonths(1).atDay(1).plusDays(4).atStartOfDay(z).toInstant().toEpochMilli()
                    );
                    var windowRows = activeStore.readFinancialMessagesInRange(sinceMs, endMs);
                    var rules = activeStore.allPayeeRules();
                    prepared = PlanScreenBinder.prepare(
                        windowRows, journal, adjusted, rules, balances, null, targetMonth, z, System.currentTimeMillis());
                }
            } catch (Exception unavailable) {
                SafeLog.failure("MainActivity-prepare-plan", unavailable);
            }
            final PlanScreenBinder.Prepared out = prepared;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                preparingPlan = false;
                if (out == null) {
                    planPrepareFailedAt = System.currentTimeMillis();
                    if ("Plan".equals(page)) showPage(page);
                    return;
                }
                commitPreparedResult(CACHE_PLAN, targetMonth, scope, preview, z, out.computedAt(), out,
                    "Plan".equals(page));
            });
        });
    }

    private boolean preparingInsights;
    private long insightsPrepareFailedAt;

    private InsightsScreenBinder.Prepared computeInsightsPrepared(
            YearMonth targetMonth,
            Map<YearMonth, Map<String, BigDecimal>> totalsSnapshot,
            SpendingLedger cachedLedger,
            List<Ledger.Message> rows,
            List<ParsedSmsIndex.Row> derivedSnapshot,
            DailyLedger journal,
            FinanceAdjustments adjusted,
            WorkbenchStore activeStore,
            boolean full,
            boolean preview,
            ZoneId z
    ) throws Exception {
        long skippedPaise = WaitListStore.skippedTotalPaise(this);
        if (!preview && activeStore != null && activeStore.hasFreshTransactionIndex(journal, adjusted)) {
            long nowMs = System.currentTimeMillis();
            var summary = activeStore.monthSpendSummary(targetMonth, z);
            var priorSummary = activeStore.monthSpendSummary(targetMonth.minusMonths(1), z);
            boolean personalShares = activeStore.monthHasPersonalShares(targetMonth, z);
            boolean hasAny = !summary.totals().isEmpty() || !priorSummary.totals().isEmpty()
                || activeStore.hasAnySpend(nowMs);
            String habit = derivedSnapshot != null && !derivedSnapshot.isEmpty()
                ? DerivedInsights.habitTimeInsight(derivedSnapshot, targetMonth.atDay(1), z)
                : DerivedInsights.habitTimeInsightFromTimestamps(activeStore.spendTimestamps(nowMs), z);
            return InsightsScreenBinder.prepareFromAggregates(
                targetMonth,
                summary.totals(),
                summary.categoryCounts(),
                summary.expenseCount(),
                personalShares,
                priorSummary.totals().isEmpty() ? null : priorSummary.totals(),
                hasAny,
                habit,
                journal,
                skippedPaise,
                z,
                nowMs
            );
        } else if (full || preview || (totalsSnapshot != null && !totalsSnapshot.isEmpty()) || cachedLedger != null) {
            var rules = activeStore != null && !preview ? activeStore.allPayeeRules() : PayeeRule.fromDaily(journal);
            return InsightsScreenBinder.prepare(
                targetMonth, totalsSnapshot, cachedLedger, rows, derivedSnapshot,
                journal, adjusted, rules, skippedPaise, z, System.currentTimeMillis());
        }
        return null;
    }

    private void prepareInsightsInBackground() {
        syncExternalDirtyDelta();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        dropStaleDateOrZoneEntries(today, zone);
        long revision = WorkbenchStore.revision();
        YearMonth targetMonth = month;
        long scope = scopeEpoch(CACHE_INSIGHTS, targetMonth);
        if (preparingInsights || (!archiveReady && !summaryReady && !demo) || now - insightsPrepareFailedAt < 10_000) return;
        var hit = cachedEntry(CACHE_INSIGHTS, targetMonth, InsightsScreenBinder.Prepared.class);
        if (hit != null && hit.isCurrent(revision, scope, demo, zone, today)) return;
        var totalsSnapshot = spendingByMonth;
        var cachedLedger = cachedSpendingLedger;
        var rows = financialInput(messages);
        var derivedSnapshot = derivedRows;
        var journal = daily;
        var adjusted = adjustments;
        var activeStore = store;
        boolean full = archiveReady;
        boolean preview = demo;
        ZoneId z = zone;
        preparingInsights = true;
        tabWorker.execute(() -> {
            InsightsScreenBinder.Prepared prepared = null;
            try {
                prepared = computeInsightsPrepared(
                    targetMonth, totalsSnapshot, cachedLedger, rows, derivedSnapshot,
                    journal, adjusted, activeStore, full, preview, z);
            } catch (Exception unavailable) {
                SafeLog.failure("MainActivity-prepare-insights", unavailable);
            }
            final InsightsScreenBinder.Prepared out = prepared;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                preparingInsights = false;
                boolean onPage = "Insights".equals(page) || "Analytics".equals(page) || "Spending".equals(page);
                if (out == null) {
                    insightsPrepareFailedAt = System.currentTimeMillis();
                    if (onPage) showPage(page);
                    return;
                }
                commitPreparedResult(CACHE_INSIGHTS, targetMonth, scope, preview, z, out.computedAt(), out, onPage);
            });
        });
    }

    private boolean preparingActivity;
    private long activityPrepareFailedAt;

    private ActivityScreenBinder.Prepared cachedActivityPrepared(YearMonth targetMonth) {
        var fullPrep = cachedPreparedValue(CACHE_ACTIVITY, null, ActivityScreenBinder.Prepared.class);
        if (fullPrep != null) return fullPrep;
        return cachedPreparedValue(CACHE_ACTIVITY, targetMonth, ActivityScreenBinder.Prepared.class);
    }

    private record RecoveredMonth(long revision, YearMonth month, ZoneId zone, List<Ledger.Message> rows) {}
    private final Object recoveryLock = new Object();
    private final PreparedCache<YearMonth, RecoveredMonth> recoveredMonths = new PreparedCache<>(3);

    private List<Ledger.Message> recoverActivityRange(WorkbenchStore source, YearMonth month,
            ZoneId zone, long start, long end) throws Exception {
        synchronized (recoveryLock) {
            long revision = WorkbenchStore.revision();
            long epoch = PreparedCache.clearEpoch();
            var previous = recoveredMonths.get(month);
            if (previous != null && previous.revision() == revision && previous.zone().equals(zone)) return previous.rows();
            var rows = new ArrayList<Ledger.Message>();
            for (var item : source.read().inbox().messages()) {
                long time = Trip.effectiveMs(item, zone);
                if (time >= start && time < end) rows.add(item);
            }
            var result = new RecoveredMonth(revision, month, zone, List.copyOf(rows));
            if (epoch == PreparedCache.clearEpoch() && revision == WorkbenchStore.revision())
                recoveredMonths.put(month, result);
            return result.rows();
        }
    }

    private ActivityScreenBinder.Prepared computeActivityPrepared(
            YearMonth targetMonth,
            Set<YearMonth> knownMonths,
            List<Ledger.Message> rows,
            DailyLedger journal,
            FinanceAdjustments adjusted,
            SpendingLedger cachedLedger,
            WorkbenchStore activeStore,
            boolean full,
            boolean preview,
            ZoneId z
    ) throws Exception {
        if (full || preview) {
            var rules = activeStore != null && !preview ? activeStore.allPayeeRules() : PayeeRule.fromDaily(journal);
            return ActivityScreenBinder.prepare(rows, journal, adjusted, rules, cachedLedger, z, System.currentTimeMillis());
        } else if (activeStore != null) {
            long padStart = targetMonth.atDay(1).minusDays(4).atStartOfDay(z).toInstant().toEpochMilli();
            long padEnd = targetMonth.plusMonths(1).atDay(1).plusDays(4).atStartOfDay(z).toInstant().toEpochMilli();
            // A saved Home summary can become available before the transaction index.
            // Validate it on the worker before caching the month's result, including warmups.
            if (!activeStore.hasFreshTransactionIndex(journal, adjusted)) {
                activeStore.readFinanceState();
            }
            var rangeMsgs = activeStore.readFinancialMessagesInRange(padStart, padEnd);
            boolean hasMonthRows = rangeMsgs.stream().anyMatch(m ->
                YearMonth.from(Trip.effectiveInstant(m, z).atZone(z)).equals(targetMonth));
            if (!hasMonthRows && knownMonths.contains(targetMonth)) {
                // An index can have the right row count but missing financial flags or
                // timestamps outside the padded range. Recover from the saved messages.
                rangeMsgs = recoverActivityRange(activeStore, targetMonth, z, padStart, padEnd);
            }
            var rules = activeStore.allPayeeRules();
            return ActivityScreenBinder.prepareForMonth(
                rangeMsgs, targetMonth, knownMonths, journal, adjusted, rules, z, System.currentTimeMillis());
        }
        return null;
    }

    private void prepareActivityInBackground() {
        syncExternalDirtyDelta();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        dropStaleDateOrZoneEntries(today, zone);
        long revision = WorkbenchStore.revision();
        boolean full = archiveReady || demo;
        YearMonth targetMonth = activityMonth;
        YearMonth cacheMonth = full ? null : targetMonth;
        long scope = scopeEpoch(CACHE_ACTIVITY, cacheMonth);
        if (preparingActivity || (!archiveReady && !summaryReady && !demo) || now - activityPrepareFailedAt < 10_000) return;
        var hit = cachedEntry(CACHE_ACTIVITY, cacheMonth, ActivityScreenBinder.Prepared.class);
        if (hit != null && hit.isCurrent(revision, scope, demo, zone, today)) return;
        if (!full) {
            var fullHit = cachedEntry(CACHE_ACTIVITY, null, ActivityScreenBinder.Prepared.class);
            if (fullHit != null && fullHit.isCurrent(revision, scope, demo, zone, today)) return;
        }
        var knownMonths = new HashSet<YearMonth>(spendingByMonth.keySet());
        knownMonths.addAll(analytics.keySet());
        var rows = financialInput(messages);
        var journal = daily;
        var adjusted = adjustments;
        var cachedLedger = cachedSpendingLedger;
        var activeStore = store;
        boolean preview = demo;
        ZoneId z = zone;
        preparingActivity = true;
        tabWorker.execute(() -> {
            ActivityScreenBinder.Prepared prepared = null;
            try {
                prepared = computeActivityPrepared(
                    targetMonth, knownMonths, rows, journal, adjusted, cachedLedger, activeStore, full, preview, z);
            } catch (Exception unavailable) {
                SafeLog.failure("MainActivity-prepare-activity", unavailable);
            }
            final ActivityScreenBinder.Prepared out = prepared;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                preparingActivity = false;
                boolean onPage = "Activity".equals(page) || "Daily".equals(page) || "Transactions".equals(page);
                if (out == null) {
                    activityPrepareFailedAt = System.currentTimeMillis();
                    if (onPage) showPage(page);
                    return;
                }
                commitPreparedResult(CACHE_ACTIVITY, cacheMonth, scope, preview, z, out.computedAt(), out, onPage);
            });
        });
    }

    private boolean preparingDeductions;
    private boolean deductionsRefreshing;
    private long deductionsPrepareFailedAt;

    private void prepareDeductionsInBackground(boolean forceRefresh) {
        syncExternalDirtyDelta();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        dropStaleDateOrZoneEntries(today, zone);
        long revision = WorkbenchStore.revision();
        long scope = scopeEpoch(CACHE_DEDUCTIONS, null);
        if (preparingDeductions) return;
        if (!forceRefresh && now - deductionsPrepareFailedAt < 10_000) return;
        var hit = cachedEntry(CACHE_DEDUCTIONS, null, DeductionsModel.Prepared.class);
        if (!forceRefresh && hit != null && hit.isCurrent(revision, scope, demo, zone, today)) {
            return;
        }
        var rows = financialInput(messages);
        var journal = daily;
        var adjusted = adjustments;
        var balances = bankBalances;
        var activeStore = store;
        boolean preview = demo;
        boolean full = archiveReady;
        ZoneId z = zone;
        preparingDeductions = true;
        deductionsRefreshing = forceRefresh;
        tabWorker.execute(() -> {
            DeductionsModel.Prepared prepared = null;
            try {
                CommitmentModels.CommitmentsSnapshot snap;
                if (preview) {
                    var demoRules = PayeeRule.fromDaily(journal);
                    snap = CommitmentEngine.compute(
                        rows, journal, adjusted, demoRules, balances,
                        Collections.emptySet(),
                        today, z, System.currentTimeMillis()
                    );
                } else if (full) {
                    var rules = activeStore != null ? activeStore.allPayeeRules() : PayeeRule.fromDaily(journal);
                    snap = CommitmentsRepository.recomputeIncremental(
                        this, rows, journal, adjusted, rules, balances, z
                    );
                } else if (activeStore != null) {
                    snap = forceRefresh
                        ? CommitmentsRepository.getOrCompute(this, activeStore, true, z)
                        : CommitmentsRepository.peekBest(this);
                    if (snap == null) snap = CommitmentsRepository.getOrCompute(this, activeStore, false, z);
                } else {
                    snap = CommitmentsRepository.peekBest(this);
                }
                if (snap != null) {
                    var candidateRows = !rows.isEmpty() || activeStore == null || preview
                        ? rows
                        : activeStore.readFinancialMessagesInRange(
                            today.minusDays(46).atStartOfDay(z).toInstant().toEpochMilli(),
                            System.currentTimeMillis() + 86_400_000L);
                    prepared = DeductionsScreenBinder.prepare(snap, candidateRows, System.currentTimeMillis());
                }
            } catch (Exception unavailable) {
                SafeLog.failure("MainActivity-prepare-deductions", unavailable);
            }
            final DeductionsModel.Prepared out = prepared;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                preparingDeductions = false;
                deductionsRefreshing = false;
                if (out == null) {
                    deductionsPrepareFailedAt = System.currentTimeMillis();
                    if (forceRefresh) toast("Couldn't Refresh; Keeping Last Saved Data");
                    if ("Deductions".equals(page)) showPage(page);
                    return;
                }
                if (forceRefresh && scope == scopeEpoch(CACHE_DEDUCTIONS, null) && preview == demo && Objects.equals(z, zone)) {
                    toast("Updated Balance After Commitments");
                    if (!preview) WidgetUpdater.update(this, WidgetType.PLAN_4X2);
                }
                commitPreparedResult(CACHE_DEDUCTIONS, null, scope, preview, z, out.computedAt(), out,
                    "Deductions".equals(page));
            });
        });
    }

    private boolean preparingAccounts;
    private long accountsPrepareFailedAt;
    private long accountsIndexProbeRevision = -1L;

    private AccountsModel.CardPrefReader cardPrefReader() {
        var prefs = cardPrefs();
        return new AccountsModel.CardPrefReader() {
            @Override public boolean hidden(CardAccounts.Id id) { return prefs.getBoolean("hidden:" + id, false); }
            @Override public boolean configured(CardAccounts.Id id) { return prefs.contains("close:" + id); }
            @Override public int closeDay(CardAccounts.Id id) { return prefs.getInt("close:" + id, 19); }
            @Override public int dueDay(CardAccounts.Id id) { return prefs.getInt("due:" + id, 8); }
            @Override public String limit(CardAccounts.Id id) { return prefs.getString("limit:" + id, ""); }
            @Override public String budget(CardAccounts.Id id) { return prefs.getString("budget:" + id, ""); }
        };
    }

    private AccountsModel.AccountsPrepared computeAccountsPrepared(
            List<BankBalances.History> balances,
            List<CardAccounts.Account> cards,
            List<Ledger.Message> rows,
            DailyLedger journal,
            FinanceAdjustments adjusted,
            AccountsModel.CardPrefReader prefReader,
            ContactNames contacts,
            WorkbenchStore activeStore,
            boolean full,
            boolean preview,
            ZoneId z,
            LocalDate today
    ) throws Exception {
        return computeAccountsPrepared(
            null, null, null, balances, cards, rows, journal, adjusted, prefReader, contacts, activeStore, full, preview, z, today);
    }

    private AccountsModel.AccountsPrepared computeAccountsPrepared(
            AccountsModel.AccountsPrepared previous,
            Set<String> dirtyAccts,
            Set<String> dirtyCards,
            List<BankBalances.History> balances,
            List<CardAccounts.Account> cards,
            List<Ledger.Message> rows,
            DailyLedger journal,
            FinanceAdjustments adjusted,
            AccountsModel.CardPrefReader prefReader,
            ContactNames contacts,
            WorkbenchStore activeStore,
            boolean full,
            boolean preview,
            ZoneId z,
            LocalDate today
    ) throws Exception {
        boolean hasIndexedDetails = !preview && activeStore != null && activeStore.hasFreshTransactionIndex(journal, adjusted);
        boolean detailsReady = full || preview || hasIndexedDetails;
        boolean selective = previous != null && previous.detailsReady() == detailsReady
            && (dirtyAccts != null || dirtyCards != null);
        List<BankBalances.History> balancesToQuery = balances;
        if (selective && dirtyAccts != null) {
            var prevKeys = new HashSet<String>(previous.bankCards().size() * 2 + 1);
            for (var b : previous.bankCards()) prevKeys.add(b.accountKey());
            var filtered = new ArrayList<BankBalances.History>(Math.min(balances.size(), dirtyAccts.size() + 2));
            for (var h : balances) {
                String key = AccountsModel.bankKey(h);
                if (dirtyAccts.contains(key) || !prevKeys.contains(key)) filtered.add(h);
            }
            balancesToQuery = filtered;
        }
        Map<String, List<Ledger.Message>> indexedAccountMessages = null;
        List<Ledger.Message> accountRows = Collections.emptyList();
        if (detailsReady) {
            if (!preview && activeStore != null && activeStore.hasFreshTransactionIndex(journal, adjusted)) {
                indexedAccountMessages = balancesToQuery.isEmpty()
                    ? Collections.emptyMap()
                    : activeStore.readRecentAccountMessages(balancesToQuery, 10);
            } else {
                accountRows = rows;
            }
        }
        return AccountsScreenBinder.prepareAccounts(
            previous, balances, cards, indexedAccountMessages, accountRows,
            dirtyAccts, dirtyCards, journal, adjusted, prefReader, contacts, preview, detailsReady, z, today, System.currentTimeMillis());
    }

    private void prepareAccountsInBackground() {
        syncExternalDirtyDelta();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        dropStaleDateOrZoneEntries(today, zone);
        long revision = WorkbenchStore.revision();
        long scope = scopeEpoch(CACHE_ACCOUNTS, null);
        if (preparingAccounts || (!archiveReady && !summaryReady && !balancesAndCardsReady && !demo && store == null) || now - accountsPrepareFailedAt < 10_000) return;
        boolean full = archiveReady;
        boolean needFastFallback = !full && !summaryReady && !balancesAndCardsReady && !demo;
        var hit = cachedEntry(CACHE_ACCOUNTS, null, AccountsModel.AccountsPrepared.class);
        boolean wantUpgrade = hit != null && !hit.value().detailsReady()
            && (full || demo || accountsIndexProbeRevision != revision);
        if (!needFastFallback && hit != null && hit.isCurrent(revision, scope, demo, zone, today)
                && !wantUpgrade) return;
        boolean canSlice = !dirtyAccountsAll && !dirtyCardsAll && hit != null
            && hit.demoMode() == demo && Objects.equals(hit.zone(), zone)
            && Objects.equals(hit.computedDate(), today) && hit.value().detailsReady();
        final AccountsModel.AccountsPrepared prevAccounts = canSlice ? hit.value() : null;
        final Set<String> dirtyAcctSnapshot = canSlice ? Set.copyOf(dirtyAccountKeys) : null;
        final Set<String> dirtyCardSnapshot = canSlice ? Set.copyOf(dirtyCardKeys) : null;
        var balances = bankBalances;
        var cards = cardAccounts;
        var rows = financialInput(messages);
        var journal = daily;
        var adjusted = adjustments;
        var prefReader = cardPrefReader();
        var contacts = contactNames;
        var activeStore = store;
        boolean preview = demo;
        ZoneId z = zone;
        preparingAccounts = true;
        tabWorker.execute(() -> {
            AccountsModel.AccountsPrepared prepared = null;
            HomeSummaryController.BalanceCardProjection fastProj = null;
            try {
                var effBalances = balances;
                var effCards = cards;
                var effJournal = journal;
                var effAdjusted = adjusted;
                if (needFastFallback && activeStore != null) {
                    fastProj = new HomeSummaryController().refreshBalancesAndCards(activeStore, z);
                    effBalances = fastProj.balances();
                    effCards = fastProj.cards();
                    effJournal = fastProj.daily();
                    effAdjusted = fastProj.adjustments();
                }
                prepared = computeAccountsPrepared(
                    prevAccounts, dirtyAcctSnapshot, dirtyCardSnapshot,
                    effBalances, effCards, rows, effJournal, effAdjusted, prefReader, contacts, activeStore, full, preview, z, today);
            } catch (Exception unavailable) {
                SafeLog.failure("MainActivity-prepare-accounts", unavailable);
            }
            final var out = prepared;
            final var proj = fastProj;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                preparingAccounts = false;
                accountsIndexProbeRevision = WorkbenchStore.revision();
                if (proj != null && !archiveReady && !summaryReady && !demo && !balancesAndCardsReady
                        && proj.revision() == WorkbenchStore.revision()) {
                    bankBalances = proj.balances();
                    cardAccounts = proj.cards();
                    daily = proj.daily();
                    adjustments = proj.adjustments();
                    balancesAndCardsReady = true;
                }
                if (out == null) {
                    accountsPrepareFailedAt = System.currentTimeMillis();
                    if ("Accounts".equals(page)) showPage(page);
                    return;
                }
                commitPreparedResult(CACHE_ACCOUNTS, null, scope, preview, z, out.computedAt(), out,
                    "Accounts".equals(page));
            });
        });
    }

    private boolean preparingBalanceHistory;
    private long balanceHistoryPrepareFailedAt;

    private void prepareBalanceHistoryInBackground() {
        syncExternalDirtyDelta();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        dropStaleDateOrZoneEntries(today, zone);
        long revision = WorkbenchStore.revision();
        YearMonth targetMonth = month;
        long scope = scopeEpoch(CACHE_BALANCE_HISTORY, targetMonth);
        if (preparingBalanceHistory || (!archiveReady && !summaryReady && !balancesAndCardsReady && !demo && store == null)
                || now - balanceHistoryPrepareFailedAt < 10_000) return;
        boolean needFastFallback = !archiveReady && !summaryReady && !balancesAndCardsReady && !demo;
        var hit = cachedEntry(CACHE_BALANCE_HISTORY, targetMonth, AccountsModel.BalanceHistoryPrepared.class);
        if (!needFastFallback && hit != null && hit.isCurrent(revision, scope, demo, zone, today)) return;
        var balances = bankBalances;
        var activeStore = store;
        boolean preview = demo;
        ZoneId z = zone;
        preparingBalanceHistory = true;
        tabWorker.execute(() -> {
            AccountsModel.BalanceHistoryPrepared prepared = null;
            HomeSummaryController.BalanceCardProjection fastProj = null;
            try {
                var effBalances = balances;
                if (needFastFallback && activeStore != null) {
                    fastProj = new HomeSummaryController().refreshBalancesAndCards(activeStore, z);
                    effBalances = fastProj.balances();
                }
                prepared = AccountsScreenBinder.prepareBalanceHistory(targetMonth, effBalances, System.currentTimeMillis());
            } catch (Exception unavailable) {
                SafeLog.failure("MainActivity-prepare-balance-history", unavailable);
            }
            final var out = prepared;
            final var proj = fastProj;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                preparingBalanceHistory = false;
                if (proj != null && !archiveReady && !summaryReady && !demo && !balancesAndCardsReady
                        && proj.revision() == WorkbenchStore.revision()) {
                    bankBalances = proj.balances();
                    cardAccounts = proj.cards();
                    daily = proj.daily();
                    adjustments = proj.adjustments();
                    balancesAndCardsReady = true;
                }
                if (out == null) {
                    balanceHistoryPrepareFailedAt = System.currentTimeMillis();
                    if ("Balance history".equals(page)) showPage(page);
                    return;
                }
                commitPreparedResult(CACHE_BALANCE_HISTORY, targetMonth, scope, preview, z, out.computedAt(), out,
                    "Balance history".equals(page));
            });
        });
    }
    private boolean loadingWeeklyAllowance;
    private long weeklyAllowanceLoadedAt;
    private long weeklyAllowanceAttemptAt;

    private void weeklyAllowanceCard() {
        var box = card(content, SURFACE);
        text(box, "Weekly allowance", 18, INK, true);
        if (demo) {
            text(box, "Set an allowance after connecting your own inbox.", 14, MUTED, false);
            return;
        }
        long now = System.currentTimeMillis();
        var today = LocalDate.now(zone);
        boolean fresh = weeklyAllowanceState != null && weeklyAllowanceState.revision() == WorkbenchStore.revision()
            && weeklyAllowanceState.snapshot().start().equals(WeeklyAllowance.start(today))
            && weeklyAllowanceLoadedAt >= WeeklyAllowanceNotifications.changedAt(this)
            && Instant.ofEpochMilli(weeklyAllowanceLoadedAt).atZone(zone).toLocalDate().equals(today);
        if (fresh) {
            var weekly = weeklyAllowanceState.snapshot();
            if (weekly.enabled()) {
                text(box, showBalance ? weekly.status() : "₹ •••••• left this week", 28,
                    showBalance && weekly.remaining().signum() < 0 ? theme.attention() : INK, true);
                text(box, showBalance ? money(weekly.spent()) + " spent of " + money(weekly.allowance())
                    : "Weekly spending amounts hidden", 14, MUTED, false);
                var dates = java.time.format.DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
                text(box, weekly.start().format(dates) + " – " + weekly.start().plusDays(6).format(dates)
                    + " · Resets Monday · No carryover", 13, MUTED, false);
                text(box, "Based on detected personal spending in your chosen categories, not your bank balance.", 13, MUTED, false);
            } else {
                text(box, "Choose how much you want to spend each week.", 16, INK, false);
                text(box, "Keep essentials separate by choosing the categories that count.", 14, MUTED, false);
            }
            button(box, weekly.enabled() ? "Edit weekly allowance" : "Set weekly allowance", this::editWeeklyAllowance);
        } else {
            text(box, "Updating this week's remaining amount…", 15, MUTED, false);
            if (!loadingWeeklyAllowance && (archiveReady || summaryReady) && store != null
                    && now - weeklyAllowanceAttemptAt > 10_000) {
                loadingWeeklyAllowance = true;
                var activeStore = store;
                ZoneId z = zone;
                homeCardWorker.execute(() -> {
                    WorkbenchStore.WeeklyAllowanceState nextState = null;
                    try { nextState = WeeklyAllowanceNotifications.snapshot(this, activeStore, z, System.currentTimeMillis()); }
                    catch (Exception unavailable) { SafeLog.failure("MainActivity-weekly-allowance", unavailable); }
                    final var out = nextState;
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        loadingWeeklyAllowance = false;
                        weeklyAllowanceState = out;
                        weeklyAllowanceLoadedAt = now;
                        weeklyAllowanceAttemptAt = out == null ? System.currentTimeMillis() : 0;
                        if ("Today".equals(page) || "Home".equals(page)) render();
                    });
                });
            }
            if (!loadingWeeklyAllowance && (archiveReady || summaryReady))
                button(box, "Set or review weekly allowance", this::editWeeklyAllowance);
        }
    }

    void editWeeklyAllowance() {
        if (demo) { toast("Connect your own inbox to set an allowance."); return; }
        if (!archiveReady && !summaryReady) { toast("Wait for your inbox to finish loading."); return; }
        var panel = column();
        panel.setPadding(dp(20), dp(8), dp(20), dp(8));
        text(panel, "Monday–Sunday. This limit repeats each week; unused money does not carry over."
            + " Changes apply to the whole current week, including earlier spending.", 14, MUTED, false);
        var allowance = planInput(panel, "Weekly amount ₹", daily.get(WeeklyAllowance.AMOUNT),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        var chosen = new LinkedHashSet<>(WeeklyAllowance.categories(daily));
        var categoryButton = button(panel, chosen.isEmpty() ? "Categories: all personal spending" : "Review chosen categories", () -> {});
        categoryButton.setOnClickListener(v -> {
            var ids = new ArrayList<>(daily.categories());
            // Keep saved selections visible even if a category was subsequently hidden.
            for (String id : chosen) if (!ids.contains(id)) ids.add(id);
            String[] labels = ids.stream().map(daily::displayName).toArray(String[]::new);
            boolean[] checked = new boolean[ids.size()];
            for (int i = 0; i < ids.size(); i++) checked[i] = chosen.isEmpty() || chosen.contains(ids.get(i));
            var picker = PrivacyDialog.builder(this).setTitle(R.string.ui_title_categories_that_count_1d14b3)
                .setMultiChoiceItems(labels, checked, (d, which, on) -> checked[which] = on)
                .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_use_categories_31b671, null).show();
            picker.getButton(-1).setOnClickListener(w -> {
                var selected = new LinkedHashSet<String>();
                for (int i = 0; i < ids.size(); i++) if (checked[i]) selected.add(ids.get(i));
                if (selected.isEmpty()) { toast("Choose at least one category."); return; }
                chosen.clear();
                if (selected.size() != ids.size()) chosen.addAll(selected);
                categoryButton.setText(chosen.isEmpty() ? "Categories: all personal spending" : chosen.size() + " categories selected");
                picker.dismiss();
            });
        });
        text(panel, "Transfers, repayments, excluded items and other people's shares do not count."
            + " Only recorded expenses are included; missing SMS or cash expenses can make the remaining amount too high.", 13, MUTED, false);
        var scroll = new ScrollView(dialogContext());
        scroll.addView(panel);
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_weekly_allowance_606996).setView(scroll)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setNeutralButton(R.string.ui_button_turn_off_09b179, (d, w) -> {
                weeklyAllowanceState = null;
                weeklyAllowanceAttemptAt = 0;
                saveDaily(journal -> journal.with(WeeklyAllowance.AMOUNT, ""), () -> {
                    WeeklyAllowanceNotifications.clear(this);
                    toast("Weekly allowance turned off");
                });
            }).setPositiveButton(R.string.ui_button_save_allowance_5fcdf6, null).show();
        dialog.getButton(-1).setOnClickListener(v -> {
            try {
                var amount = planAmount(allowance);
                if (amount.signum() <= 0) throw new IllegalArgumentException();
                String categories = String.join("\n", chosen);
                if (busy || taskQueue.hasPendingUserTask()) {
                    toast("Finishing the previous change. Please wait.");
                    return;
                }
                dialog.getButton(-1).setEnabled(false);
                dialog.getButton(-1).setText(R.string.ui_text_saving_23e392);
                saveDaily(journal -> journal.with(WeeklyAllowance.AMOUNT, amount.toPlainString())
                    .with(WeeklyAllowance.CATEGORIES, categories), () -> {
                        weeklyAllowanceState = null;
                        weeklyAllowanceAttemptAt = 0;
                        dialog.dismiss();
                        toast("Weekly allowance saved");
                    });
            } catch (RuntimeException invalid) {
                allowance.setError("Enter an amount greater than zero, with up to two decimal places.");
            }
        });
    }

    private void openDemoData() {
        openDemo();
    }

    private void planShellScreen() {
        preparePlanInBackground();
        var activePlan = cachedPreparedValue(CACHE_PLAN, month, PlanScreenBinder.Prepared.class);
        var rules = store != null && !demo ? store.payeeRulesForUi(daily) : PayeeRule.fromDaily(daily);
        PlanScreenBinder.Prepared prepared;
        boolean effectiveArchiveReady;
        if (activePlan != null) {
            prepared = activePlan;
            effectiveArchiveReady = true;
        } else if ((archiveReady || demo) && messages.isEmpty()) {
            prepared = PlanScreenBinder.prepare(messages, daily, adjustments, rules, bankBalances, cachedSpendingLedger, month, zone, System.currentTimeMillis());
            effectiveArchiveReady = true;
        } else {
            prepared = null;
            effectiveArchiveReady = false;
        }
        renderedShowingPlaceholder = (prepared == null);
        renderedContentSignature = signatureOf(prepared);
        View view = PlanScreenBinder.inflateAndBind(
            this, content, theme, month, zone, effectiveArchiveReady, messages, daily, adjustments, rules, bankBalances, prepared,
            new PlanScreenBinder.Callbacks() {
                @Override public void openSetPace() { paydayPlan(); }
                @Override public void openReminderOptions(DueReminder bill) {
                    dailyScreen().reminderOptions(bill, () -> render());
                }
                @Override public void openReminderCalendar() { withFullArchive(() -> dailyScreen().reminders()); }
                @Override public void addManualReminder(String title, LocalDate date, long paise) {
                    saveDaily(d -> DueReminder.addManual(d, title, date, paise), () -> {
                        toast("Saved Reminder");
                        render();
                    });
                }
                @Override public void saveCategoryLimit(YearMonth period, String categoryId, long paise) {
                    saveDaily(d -> d.budget(period, categoryId, paise), () -> {
                        toast("Saved " + daily.displayName(categoryId) + " Limit");
                        render();
                    });
                }
                @Override public void openAllBudgets() { withFullArchive(() -> dailyScreen().budgets()); }
                @Override public void openSavingsWhatIf() { savingsScenario(); }
                @Override public void openTrips() { MainActivity.this.openTrips(); }
                @Override public void openDeductions() { navigate("Deductions"); }
                @Override public void openAccounts() { navigate("Accounts"); }
                @Override public void openExpectedEmis() { emiTracker(); }
            }
        );
        content.addView(view);
    }

    private void deductionsScreen() {
        prepareDeductionsInBackground(false);
        var deductionsPrepared = cachedPreparedValue(CACHE_DEDUCTIONS, null, DeductionsModel.Prepared.class);
        renderedShowingPlaceholder = (deductionsPrepared == null || deductionsPrepared.snapshot() == null);
        renderedContentSignature = signatureOf(deductionsPrepared);
        View view = DeductionsScreenBinder.buildView(
            this, theme, deductionsPrepared, preparingDeductions || deductionsPrepared == null,
            CommitmentsRepository.lastRefreshFailed(), zone,
            new DeductionsScreenBinder.Callbacks() {
                @Override public void onRefreshRequested() {
                    if (demo) { toast("Refresh Uses Sample Data In Preview Mode"); return; }
                    toast("Refreshing Balance After Commitments…");
                    prepareDeductionsInBackground(true);
                }
                @Override public void onAddCommitment(
                        CommitmentModels.CommitmentCategory category, String title, long amountPaise,
                        LocalDate dueDate, CommitmentModels.CommitmentRecurrence recurrence, String accountHint) {
                    saveDaily(d -> CommitmentEngine.addManualCommitment(d, category, title, amountPaise, dueDate, recurrence, accountHint), () -> {
                        toast("Saved Commitment: " + title);
                        render();
                    });
                }
                @Override public void onEditCommitment(
                        CommitmentModels.CommitmentRecord original, CommitmentModels.CommitmentCategory category,
                        String title, long amountPaise, LocalDate dueDate,
                        CommitmentModels.CommitmentRecurrence recurrence, String accountHint) {
                    saveDaily(d -> CommitmentEngine.saveManualOrUpdated(
                            d, original.id(), category, title, amountPaise, dueDate, recurrence, accountHint, original.sourceRef()),
                        () -> {
                            toast("Updated Commitment: " + title);
                            render();
                        });
                }
                @Override public void onMarkPaid(CommitmentModels.CommitmentRecord record, long paidPaise, String linkedFingerprint) {
                    final YearMonth activePeriod = YearMonth.now(zone);
                    saveDaily(d -> CommitmentEngine.markPaid(d, record, activePeriod, paidPaise, linkedFingerprint), () -> {
                        toast(paidPaise >= record.amountPaise() ? "Marked Paid: " + record.title() : "Recorded Partial Payment: " + record.title());
                        render();
                    });
                }
                @Override public void onSetSkipped(CommitmentModels.CommitmentRecord record, boolean skipped) {
                    final YearMonth activePeriod = YearMonth.now(zone);
                    saveDaily(d -> CommitmentEngine.setSkipped(d, record, activePeriod, skipped), () -> {
                        toast((skipped ? "Skipped: " : "Reopened: ") + record.title());
                        render();
                    });
                }
                @Override public void onRejectCandidate(CommitmentModels.CommitmentRecord record, String candidateFp) {
                    saveDaily(d -> CommitmentEngine.rejectCandidate(d, record, candidateFp), () -> {
                        toast("Dismissed Candidate Payment");
                        render();
                    });
                }
                @Override public void onSetManualBalance(long paise) {
                    final long ts = System.currentTimeMillis();
                    saveDaily(d -> CommitmentEngine.setManualBankBalance(d, paise, ts), () -> {
                        toast("Saved Manual Bank Balance");
                        render();
                    });
                }
                @Override public void onClearManualBalance() {
                    saveDaily(CommitmentEngine::clearManualBankBalance, () -> {
                        toast("Switched Back To SMS Bank Balances");
                        render();
                    });
                }
                @Override public void onInspectSms(String fingerprint) {
                    if (fingerprint == null || fingerprint.isEmpty()) return;
                    var finSnapshot = financialInput(messages);
                    var activeStore = store;
                    homeCardWorker.execute(() -> {
                        Ledger.Message found = null;
                        for (var m : finSnapshot) {
                            if (fingerprint.equals(m.fingerprint())) {
                                found = m;
                                break;
                            }
                        }
                        if (found == null && activeStore != null && !demo) {
                            found = activeStore.readMessageByFingerprint(fingerprint);
                        }
                        final Ledger.Message resolved = found;
                        runOnUiThread(() -> {
                            if (isDestroyed()) return;
                            if (resolved != null) showMessage(resolved);
                            else toast("Original SMS Is Not Available In Local Archive");
                        });
                    });
                }
                @Override public void onOpenAccounts() { navigate("Accounts"); }
            }
        );
        content.addView(view);
    }

    private void insightsScreen() {
        prepareInsightsInBackground();
        var activeInsights = cachedPreparedValue(CACHE_INSIGHTS, month, InsightsScreenBinder.Prepared.class);
        InsightsScreenBinder.Prepared prepared = activeInsights != null && month.equals(activeInsights.month())
            ? activeInsights : null;
        renderedShowingPlaceholder = (prepared == null);
        renderedContentSignature = signatureOf(prepared);
        boolean effectiveArchiveReady = prepared != null;
        boolean emptyInbox = demo ? messages.isEmpty() : (summaryReady ? summaryMessageCount == 0 : messages.isEmpty());
        boolean canConnect = !demo && (!BuildConfig.FINANCE_ONLY || canReadSms());
        var tools=card(content,SURFACE);
        text(tools,"Mindful Spending",18,INK,true);
        text(tools,"Review Small Purchases, Autopays and Savings Goals",14,MUTED,false);
        button(tools,"Open Spending Tools",()->startActivity(MindfulProgrammeActivity.intent(this)));
        if(BuildConfig.PHONE_SMS)button(tools,"Parsing Coverage",()->startActivity(ParsingCoverageActivity.intent(this)));
        View view = InsightsScreenBinder.inflateAndBind(
            this, content, theme, effectiveArchiveReady, month, zone, emptyInbox, canConnect, prepared,
            new InsightsScreenBinder.Callbacks() {
                @Override public void openMonthTransactions(YearMonth m) {
                    dailyScreen().results(
                        new DailyLedger.Query("", m.atDay(1), m.atEndOfMonth(), null, null, null, "", ""),
                        0
                    );
                }
                @Override public void openLabelSpending() { bulkReview(); }
                @Override public void openCategory(String category) {
                    new CategoryExpensesPanel(MainActivity.this, category, month, zone).open();
                }
                @Override public void openSavingsWhatIf() { savingsScenario(); }
                @Override public void openMonthlyStatistics(SpendingReport report) { monthlyStatistics(report); }
                @Override public void openPauseBeforeBuying() { checkBeforeYouBuy(); }
                @Override public void openMonthPicker() { chooseInsightsMonth(); }
                @Override public void openConnectSms() { connectSms(); }
                @Override public void openOwedToMe() { showOwed(); }
                @Override public void openWeeklyRecap() { moneyInsights(true); }
                @Override public void openRecurringCharges() { moneyInsights(false); }
            }
        );
        content.addView(view);
    }

    private void chooseInsightsMonth() {
        var monthsSet = new TreeSet<YearMonth>(Comparator.reverseOrder());
        monthsSet.addAll(spendingByMonth.keySet());
        monthsSet.addAll(analytics.keySet());
        var now = YearMonth.now(zone);
        for (int i = 0; i < 6; i++) monthsSet.add(now.minusMonths(i));
        monthsSet.add(month);
        var list = new ArrayList<YearMonth>(monthsSet);
        var labels = new String[list.size()];
        int checked = 0;
        for (int i = 0; i < list.size(); i++) {
            YearMonth m = list.get(i);
            labels[i] = m.format(MONTH_TITLE);
            if (m.equals(month)) checked = i;
        }
        PrivacyDialog.builder(this)
            .setTitle(R.string.ui_title_choose_month_b0e111)
            .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                month = list.get(which);
                dialog.dismiss();
                showPage(page);
            })
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .show();
    }

    private void navigationTab(LinearLayout navigation, String destination, int iconResource) {
        boolean selected = isNavTabSelected(destination);
        var tab = column();
        tab.setGravity(Gravity.CENTER);
        tab.setMinimumHeight(dp(58));
        tab.setPadding(dp(4), dp(6), dp(4), dp(4));
        tab.setBackground(touchShape(Color.TRANSPARENT, 16));
        var layout = new LinearLayout.LayoutParams(0, -1, 1);
        layout.setMargins(dp(1), 0, dp(1), 0);
        navigation.addView(tab, layout);
        var icon = new ImageView(this);
        icon.setImageResource(iconResource);
        int activeColor = theme.accent();
        int initialColor = selected ? activeColor : MUTED;
        icon.setColorFilter(initialColor);
        tab.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var label = text(tab, destination,
            11, initialColor, selected);
        label.setMaxLines(1);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, dp(4), 0, 0);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tab.setSelected(selected);
        tab.setFocusable(true);
        tab.setContentDescription(destination);
        tab.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
        tab.setOnClickListener(view -> {
            if (!page.equals(destination)) {
                view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                navigate(destination);
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    content.setAlpha(.9f);
                    content.animate().alpha(1f).setDuration(130).start();
                }
            }
        });
        var item = new NavTabItem(destination, tab, icon, label);
        item.appliedColor = initialColor;
        navTabItems.add(item);
    }

    void openDestination(String destination) { navigate(destination); }

    void openManageCategories() { withFullArchive(() -> dailyScreen().manageCategories()); }

    private void navigate(String destination) {
        if ("Trips".equals(destination)) { openTrips(); return; }
        clearSelection();
        if (offersPage() || "Offers".equals(destination)) {
            threadSender = null;
            filter = "All";
            query = "";
        }
        page = destination;
        visible = RECENT_MESSAGES;
        if (("Inbox".equals(destination) || "Offers".equals(destination))
                && !archiveReady && !demo && store != null) {
            if (pagedMessages.isEmpty()) loadInboxPage(true);
        }
        showPage(destination);
        scheduleRecentSms();
    }

    void loadNextInboxPage() { loadInboxPage(false); }

    private void loadInboxPage(boolean reset) {
        if (loadingPage || store == null || demo) return;
        loadingPage = true;
        final int offset = reset ? 0 : pagedOffset;
        worker.execute(() -> {
            try {
                var pageRows = store.readMessagePage(offset, PAGE_SIZE);
                runOnUiThread(() -> {
                    loadingPage = false;
                    if (isDestroyed()) return;
                    if (reset) {
                        pagedMessages.clear();
                        pagedOffset = 0;
                    }
                    pagedMessages.addAll(pageRows);
                    pagedOffset += pageRows.size();
                    pagedHasMore = pageRows.size() == PAGE_SIZE;
                    if (inboxRows != null) InboxController.showRows(this, inboxRows);
                    else if ("Inbox".equals(page) || "Offers".equals(page)) render();
                });
            } catch (Exception failure) { SafeLog.failure("MainActivity-site-1451", failure);
                runOnUiThread(() -> loadingPage = false);
            }
        });
    }

    private void openTrips() {
        if (busy) { toast("Please wait for the current change to finish."); return; }
        beforeTrips = WorkbenchStore.revision();
        inboxBeforeTrips = WorkbenchStore.inboxRevision();
        reloadAfterTrips = true;
        startActivity(new Intent(this, TripActivity.class));
    }

    private void inboxActions(View anchor) { InboxController.inboxActions(this, anchor); }

    private void inbox() { InboxController.inbox(this); }

    Button splitControl(LinearLayout row, String label, boolean active, Runnable action) {
        var button = control(row, label, active, "chip", action);
        var size = (LinearLayout.LayoutParams) button.getLayoutParams();
        size.width = 0;
        size.weight = 1;
        button.setLayoutParams(size);
        return button;
    }

    void rowsHeading(LinearLayout rows, String title) {
        var heading = text(rows, title, 16, INK, true);
        heading.setPadding(dp(4), dp(12), 0, 0);
    }

    private void clearSelection() { InboxController.clearSelection(this); }

    private String conversationKey(String address) { return InboxController.conversationKey(this, address); }

    String sender(Ledger.Message message) { return InboxController.senderName(this, message.sender); }

    private void openConversation(String address) { InboxController.openConversation(this, address); }

    private void closeConversation() { InboxController.closeConversation(this); }

    @Override public void onBackPressed() {
        if ("Balance history".equals(page)) { navigate("Accounts"); return; }
        if ("Deductions".equals(page)) { navigate("Plan"); return; }
        if ("Backup".equals(page) || "Appearance".equals(page)
                || ("Inbox".equals(page) && threadSender == null && !selecting)) {
            navigate("Settings"); return;
        }
        if ("Accounts".equals(page) || "Settings".equals(page)) {
            navigate("Today"); return;
        }
        if (messagePage() && selecting) {
            clearSelection();
            render();
        } else if (messagePage() && threadSender != null) {
            closeConversation();
        } else {
            super.onBackPressed();
        }
    }

    private boolean canReadContacts() { return InboxController.canReadContacts(this); }

    private void refreshContacts() { InboxController.refreshContacts(this); }

    private void monthNavigation(LinearLayout panel) {
        var controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(controls);
        monthButton(controls, "‹", "Previous month", -1);
        var title = text(controls, month.format(MONTH_TITLE), 17, ON_DEEP, true);
        title.setGravity(Gravity.CENTER);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        monthButton(controls, "›", "Next month", 1).setEnabled(month.isBefore(YearMonth.now(zone)));
    }

    private LocalDate expandedSpendingDay;
    private String selectedBalanceAccount;

    private String dailySearch = "";
    private LocalDate activityDate;
    private String dailyMethod = "All methods";
    private String dailyFlowFilter = "All";
    private boolean oldestFirst;
    private int dailyRows = 25;
    private boolean dailySelecting;
    private final Set<String> dailySelected = new LinkedHashSet<>();
    private String activeUndoLabel;
    private Runnable activeUndoAction;

    private static final java.util.regex.Pattern TRANSFER_METHOD = java.util.regex.Pattern.compile("(?i)\\b(?:NEFT|RTGS|IMPS|bank transfer)\\b");

    String paymentMethod(Ledger.Message message) {
        var method = adjustments.method(message);
        if (method != Trip.Method.UNKNOWN) return method.label;
        if (TRANSFER_METHOD.matcher(message.body).find()) return "Bank transfer";
        if (message.toll) return "FASTag";
        if (message.transaction() != null && TransactionParties.hasCardDetails(message.body)) return "Card";
        return "Unknown";
    }

    private void editDailyFilters() {
        var fields = column();
        fields.setPadding(dp(16), 0, dp(16), 0);
        var search = new EditText(dialogContext());
        search.setSingleLine(true);
        search.setHint(R.string.ui_text_merchant_category_or_sms_11f478);
        search.setText(dailySearch);
        fields.addView(search);
        var options = new String[]{"All methods", "UPI", "Debit card", "Credit card", "Card", "Bank transfer", "Cash", "FASTag", "Unknown"};
        var picker = new Spinner(dialogContext());
        var labels = new ArrayAdapter<>(dialogContext(), android.R.layout.simple_spinner_dropdown_item, options);
        picker.setAdapter(labels);
        picker.setSelection(Arrays.asList(options).indexOf(dailyMethod));
        picker.setContentDescription("Payment method");
        picker.setMinimumHeight(dp(ThemeTokens.TOUCH));
        fields.addView(picker);
        var order = new CheckBox(dialogContext());
        order.setChecked(oldestFirst);
        order.setText(R.string.ui_text_oldest_dates_first_d550ab);
        fields.addView(order);
        PrivacyDialog.builder(this).setTitle(R.string.ui_title_search_and_filter_transactions_1f9c65).setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setNeutralButton(R.string.ui_button_clear_83b12c, (dialog, which) -> {
                dailySearch = ""; dailyMethod = options[0]; oldestFirst = false; dailyRows = 25; render();
            }).setPositiveButton(R.string.ui_button_apply_31e392, (dialog, which) -> {
                dailySearch = search.getText().toString().trim();
                dailyMethod = options[picker.getSelectedItemPosition()];
                oldestFirst = order.isChecked();
                dailyRows = 25;
                render();
            }).show();
    }

    boolean hasActivityInbox() {
        return !messages.isEmpty() || (!demo && summaryReady && summaryMessageCount > 0);
    }

    private void activityScreen() {
        prepareActivityInBackground();
        var activityPrepared = cachedActivityPrepared(activityMonth);
        boolean readyActivity = activityPrepared != null;
        var rules = store != null && !demo ? store.payeeRulesForUi(daily) : PayeeRule.fromDaily(daily);
        ActivityScreenBinder.Prepared prepared;
        boolean effectiveArchiveReady;
        if (readyActivity) {
            prepared = activityPrepared;
            effectiveArchiveReady = true;
        } else if ((archiveReady || demo) && messages.isEmpty()) {
            prepared = ActivityScreenBinder.prepare(messages, daily, adjustments, rules, cachedSpendingLedger, zone, System.currentTimeMillis());
            effectiveArchiveReady = true;
        } else {
            prepared = null;
            effectiveArchiveReady = false;
        }
        renderedShowingPlaceholder = (prepared == null);
        renderedContentSignature = signatureOf(prepared);
        View view = ActivityScreenBinder.inflateAndBind(
            this, content, theme, activityMonth, zone, effectiveArchiveReady, messages, daily, adjustments, rules,
            dailySearch, dailyMethod, dailyFlowFilter, oldestFirst, dailySelecting, dailySelected, prepared,
            activityDate != null && YearMonth.from(activityDate).equals(activityMonth) ? activityDate : null, dailyRows,
            new ActivityScreenBinder.Callbacks() {
                @Override public void onMonthSelected(YearMonth selected) {
                    activityDate = null;
                    activityMonth = selected;
                    dailyRows = 25;
                    renderedDestination = null;
                    showPage(page);
                }
                @Override public void onDateSelected(LocalDate selected) {
                    activityDate = selected;
                    dailyRows = 25;
                    if (selected != null) activityMonth = YearMonth.from(selected);
                    renderedDestination = null;
                    showPage(page);
                }
                @Override public void onFlowFilterChanged(String f) { dailyFlowFilter = f; dailyRows = 25; render(); }
                @Override public void showMorePayments() { dailyRows += 25; render(); }
                @Override public void openBatchLabeling() { bulkReview(); }
                @Override public void clearSearchAndMethod() {
                    dailySearch = "";
                    dailyMethod = "All methods";
                    oldestFirst = false;
                    dailyRows = 25;
                    render();
                }
                @Override public void markSelectionNotSpend(List<Ledger.Message> chosen) {
                    if (chosen.isEmpty()) { toast("Select Payments First"); return; }
                    dailySelecting = false;
                    dailySelected.clear();
                    applyFlowBatchWithUndo(chosen, FlowType.EXCLUDED, null, null, null,
                        "Marked " + chosen.size() + (chosen.size() == 1 ? " Payment" : " Payments") + " as Not Spending");
                }
                @Override public void changeSelectionCategory(List<Ledger.Message> chosen) {
                    if (chosen.isEmpty()) { toast("Select Payments First"); return; }
                    chooseBatchCategory(chosen);
                }
                @Override public void cancelSelection() {
                    dailySelecting = false;
                    dailySelected.clear();
                    render();
                }
                @Override public void toggleSelection(String fingerprint, boolean enterSelectMode) {
                    if (enterSelectMode) dailySelecting = true;
                    if (!dailySelected.add(fingerprint)) dailySelected.remove(fingerprint);
                    if (dailySelected.isEmpty()) dailySelecting = false;
                    render();
                }
                @Override public void resolveTransferPair(TransferDetector.Suggestion hold) {
                    String pairFp = hold.credit() == null ? null : hold.credit().fingerprint();
                    applyFlowBatchWithUndo(List.of(hold.debit()), FlowType.TRANSFER, pairFp, null, null,
                        "Marked Pair as Transfer");
                }
                @Override public void openPayment(Ledger.Message message, BigDecimal displayedAmount) {
                    showMessage(message, displayedAmount);
                }
                @Override public void openConnectSms() { connectSms(); }
                @Override public void openSearchAll() { withFullArchive(() -> dailyScreen().search()); }
                @Override public void openOriginalMessages() { withFullArchive(() -> dailyScreen().originalMessages()); }
            }
        );
        content.addView(view);
    }

    private boolean showBalance = true;
    private int balanceRange = 30;
    private final Set<String> expandedAccounts = new HashSet<>();

    private record PreparedBulkReview(ReviewBatch batch, List<ReviewBatch.Group> groups,
                                      Map<String, Integer> usage, DailyLedger journal,
                                      InboxData loadedInbox) {}

    private void bulkReview() {
        var journal = daily;
        var adjusted = adjustments;
        run(() -> {
            long t0 = System.nanoTime();
            InboxData loaded = null;
            List<Ledger.Message> rows = messages;
            DailyLedger activeDaily = journal;
            FinanceAdjustments activeAdj = adjusted;
            if (!archiveReady && !demo && store != null) {
                var data = store.read();
                loaded = new InboxData(data);
                rows = loaded.items;
                activeDaily = loaded.finance;
                activeAdj = loaded.adjusted;
            }
            if (store != null && !demo) store.warmAllMerchants(rows);
            var batch = new ReviewBatch(rows, activeDaily, activeAdj);
            var groups = batch.groups(activeDaily, activeAdj);
            var usage = ReviewBatch.categoryUsage(rows, activeDaily, activeAdj);
            long elapsedMs = Math.round((System.nanoTime() - t0) / 1e6);
            android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                "bulk_review_prepare_ms=%d groups=%d pending=%d", elapsedMs, groups.size(), batch.pending.size()));
            return new PreparedBulkReview(batch, groups, usage, activeDaily, loaded);
        }, prep -> {
            if (prep.loadedInbox() != null) {
                setInbox(prep.loadedInbox());
                archiveReady = true;
            }
            new LabelSpendingFlow(this, prep.batch(), prep.groups(), prep.usage(), prep.journal()).open();
        });
    }

    void runBatchLabelSave(
            List<Ledger.Message> items,
            FlowType flow,
            String categoryId,
            PayeeRule rule,
            long merchantDateSince,
            String merchantTitle,
            java.util.function.Consumer<DailyLedger> onDone,
            Runnable onError
    ) {
        if (busy) {
            onError.run();
            toast("Please Wait for the Current Operation to Finish.");
            return;
        }
        run(() -> {
            DailyLedger nextDaily;
            if (demo || store == null) {
                DailyLedger d = daily;
                for (var m : items) {
                    String fp = m.fingerprint();
                    d = d.with("flow:" + fp, flow.name()).with("flowsrc:" + fp, FlowTypeSource.USER.name());
                    if (categoryId != null && !categoryId.isEmpty()) d = d.with("category:" + fp, categoryId);
                }
                if (rule != null) d = PayeeRule.writeToDaily(d, rule);
                if (merchantTitle != null && categoryId != null) {
                    String vKey = DailyLedger.key(merchantTitle);
                    if (!vKey.isEmpty()) {
                        d = d.with("merchant:" + vKey, categoryId).with("merchantdate:" + vKey, Long.toString(merchantDateSince));
                    }
                }
                nextDaily = d;
            } else {
                nextDaily = store.applyFlowChange(items, flow, null, rule, categoryId, merchantTitle, merchantDateSince, zone);
            }
            return new InboxData(nextDaily);
        }, result -> {
            setInbox(result);
            onDone.accept(result.finance);
        });
    }

    void restoreBatchLabelSave(
            DailyLedger prevDaily,
            java.util.function.Consumer<DailyLedger> onDone,
            Runnable onError
    ) {
        if (busy) {
            onError.run();
            return;
        }
        run(() -> {
            DailyLedger restored = (demo || store == null)
                ? prevDaily
                : store.restoreDailyAndSync(prevDaily, new ArrayList<>(PayeeRule.fromDaily(prevDaily).values()), zone);
            return new InboxData(restored);
        }, result -> {
            setInbox(result);
            onDone.accept(result.finance);
        });
    }

    SharedPreferences supportPreferences() {
        return getSharedPreferences("support_reminders", MODE_PRIVATE);
    }

    void placeholderBlock(LinearLayout parent, int widthDp, int heightDp, int bottomDp) {
        var bar = new View(this);
        bar.setBackground(shape(PALE, 8));
        var lp = new LinearLayout.LayoutParams(widthDp < 0 ? -1 : dp(widthDp), dp(heightDp));
        lp.bottomMargin = dp(bottomDp);
        parent.addView(bar, lp);
    }

    private void freshnessBanner(HomeSnapshot snapshot) {
        if (importingSms) return;
        String timeLabel = snapshot != null ? snapshot.formattedTime(zone)
            : lastLoadedAt > 0 ? java.time.Instant.ofEpochMilli(lastLoadedAt).atZone(zone)
                .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)).toLowerCase(Locale.ENGLISH)
            : "earlier";
        if ("failed".equals(freshnessState)) {
            var banner = card(content, 0xFF3A2D18);
            var row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            banner.addView(row);
            var msg = text(row, "Couldn't refresh · showing numbers from " + timeLabel, 13, 0xFFF5C451, true);
            msg.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            control(row, "Retry", true, "chip", this::retryRefresh);
            return;
        }
        if ("loaded".equals(freshnessState) || snapshot != null || summaryReady || archiveReady) {
            var chip = text(content, "Saved data · " + timeLabel, 12, theme.income(), true);
            chip.setBackground(shape(SURFACE, 999));
            chip.setPadding(dp(10), dp(4), dp(10), dp(4));
            chip.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
            return;
        }
        if (snapshot != null || archiveReady || summaryReady) {
            var chip = text(content, "Syncing in background · Saved at " + timeLabel, 12, MUTED, true);
            chip.setBackground(shape(SURFACE, 999));
            chip.setPadding(dp(10), dp(4), dp(10), dp(4));
            chip.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        }
    }

    private void retryRefresh() {
        freshnessState = "updating";
        render();
        runBackground(() -> {
            if (store == null) store = new WorkbenchStore(this);
            var synced = canReadSms() ? store.syncNewSms() : null;
            return new InboxData(synced == null ? store.read() : synced);
        }, result -> {
            setInbox(result);
            archiveReady = true;
            freshnessState = "loaded";
            lastLoadedAt = System.currentTimeMillis();
            saveHomeSnapshot();
            render();
        });
    }

    private String importCardTitle = "Reading Your SMS";
    private boolean migratingStorage;
    private TextView importProgressTitleView, importProgressPercentView, importProgressCountView;
    private ProgressBar importProgressBarView;

    private void updateImportProgress() {
        if (importProgressTitleView == null) return;
        importProgressTitleView.setText(importCardTitle);
        importProgressPercentView.setText(importTotal > 0 ? Math.min(100, Math.round(importProcessed * 100f / importTotal)) + "%" : "");
        importProgressBarView.setMax(Math.max(1, importTotal));
        importProgressBarView.setIndeterminate(importTotal <= 0);
        importProgressBarView.setProgress(Math.min(importProcessed, Math.max(1, importTotal)));
        var fmt = java.text.NumberFormat.getIntegerInstance();
        importProgressCountView.setText(importTotal > 0 ? fmt.format(importProcessed) + " of " + fmt.format(importTotal) + " Messages"
            : fmt.format(importProcessed) + " Messages Read");
    }

    void ensureParsedIndexIfNeeded() {
        if (demo || store == null) return;
        var activeStore = store;
        var curDaily = daily;
        var curAdj = adjustments;
        var curMsgs = messages;
        boolean full = archiveReady;
        ZoneId z = zone;
        maintenanceWorker.execute(() -> {
            if (isDestroyed()) return;
            try {
                boolean rebuilt = false;
                if (full) {
                    if (activeStore.parsedIndexNeedsRebuild(curDaily, curAdj, curMsgs.size())) {
                        activeStore.rebuildParsedIndex(curMsgs, curDaily, curAdj, z);
                        rebuilt = true;
                    }
                } else if (!activeStore.hasFreshTransactionIndex(curDaily, curAdj)) {
                    var data = activeStore.read();
                    activeStore.rebuildParsedIndex(data.inbox().messages(), data.daily(), data.adjustments(), z);
                    rebuilt = true;
                }
                if (rebuilt) {
                    accountsIndexProbeRevision = -1L;
                    runOnUiThread(() -> {
                        if (!isDestroyed()) warmCurrentMonthTabsInBackground();
                    });
                }
            } catch (Exception unavailable) {
                SafeLog.failure("MainActivity-rebuild-index", unavailable);
            }
        });
    }

    private void startPlainMigrationIfNeeded() {
        if (demo || store == null || !store.needsPlainMigration() || importingSms || migratingStorage) return;
        migratingStorage = true;
        importCardTitle = "Optimizing Local Storage";
        importProcessed = 0;
        importTotal = 0;
        if ("Home".equals(page) || "Today".equals(page)) render();
        maintenanceWorker.execute(() -> {
            try {
                store.migrateLegacyEncryptedToPlain(new WorkbenchStore.MigrationProgress() {
                    @Override public void onProgress(int processed, int total) {
                        runOnUiThread(() -> {
                            importCardTitle = "Optimizing Local Storage";
                            importProcessed = processed;
                            importTotal = total;
                            if (!isDestroyed()) updateImportProgress();
                        });
                    }
                    @Override public boolean isPaused() { return importPaused; }
                });
            } catch (Exception failure) { SafeLog.failure("MainActivity-site-2515", failure);
                // Legacy decode fallback remains active; migration resumes next launch.
            } finally {
                runOnUiThread(() -> {
                    migratingStorage = false;
                    importPaused = false;
                    importCardTitle = "Reading Your SMS";
                    if (!isDestroyed() && ("Home".equals(page) || "Today".equals(page))) render();
                });
            }
        });
    }

    private void importProgressCard() {
        var cardView = card(content, SURFACE);
        var head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        cardView.addView(head);
        importProgressTitleView = text(head, importCardTitle, 16, INK, true);
        importProgressTitleView.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        int pct = importTotal > 0 ? Math.min(100, Math.round(importProcessed * 100f / importTotal)) : 0;
        importProgressPercentView = text(head, importTotal > 0 ? pct + "%" : "", 15, PINE, true);
        var bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        importProgressBarView = bar;
        bar.setMax(Math.max(1, importTotal));
        bar.setProgress(Math.min(importProcessed, Math.max(1, importTotal)));
        bar.setIndeterminate(importTotal <= 0);
        bar.setProgressTintList(ColorStateList.valueOf(PINE));
        var barLp = new LinearLayout.LayoutParams(-1, dp(6));
        barLp.topMargin = dp(8);
        barLp.bottomMargin = dp(8);
        cardView.addView(bar, barLp);
        var fmt = java.text.NumberFormat.getIntegerInstance();
        String countText = importTotal > 0
            ? fmt.format(importProcessed) + " of " + fmt.format(importTotal) + " Messages"
            : fmt.format(importProcessed) + " Messages Read";
        var row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        cardView.addView(row);
        var info = column();
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        importProgressCountView = text(info, countText, 13, INK, true);
        text(info, "You Can Keep Using the App", 12, MUTED, false);
        var pause = control(row, importPaused ? "Resume" : "Pause", false, "chip", () -> {});
        pause.setOnClickListener(v -> {
            importPaused = !importPaused;
            pause.setText(importPaused ? "Resume" : "Pause");
        });
    }

    private void saveHomeSnapshot() {
        if (demo || GateActivity.pinEnabled(this)) return;
        var history = selectedHistory();
        String acct = history == null ? "Account" : balanceAccountLabel(history);
        BigDecimal bal = history == null ? BigDecimal.ZERO : history.estimate().amount();
        boolean est = history != null && history.estimate().movements() > 0;
        var stats = analytics.getOrDefault(month, new MonthAnalytics());
        int txCount = stats.incomeCount + stats.expenseCount;
        var currentMessages = messages;
        var currentDaily = daily;
        var currentAdj = adjustments;
        HomeSnapshot.save(this, acct, bal, est, stats.total.expenses, stats.total.income, txCount, BigDecimal.ZERO, homeActions.reviewCount());
        if (!archiveReady) return;
        mainHandler.postDelayed(() -> {
            if (isDestroyed() || demo) return;
            worker.execute(() -> {
                var financial = ParsedSmsIndex.filterFinancial(currentMessages);
                var uncat = new ReviewBatch(financial, currentDaily, currentAdj).pending;
                BigDecimal uncatAmt = ReviewBatch.uncategorizedTotal(uncat, currentDaily, currentAdj);
                HomeSnapshot.save(this, acct, bal, est, stats.total.expenses, stats.total.income, txCount, uncatAmt, uncat.size());
            });
        }, 500);
    }

    private BankBalances.History selectedHistory() {
        if (bankBalances.isEmpty()) return null;
        for (var history : bankBalances) if (balanceAccountLabel(history).equals(selectedBalanceAccount)) return history;
        return bankBalances.get(0);
    }

    private void accountsScreen() {
        prepareAccountsInBackground();
        var prepared = cachedPreparedValue(CACHE_ACCOUNTS, null, AccountsModel.AccountsPrepared.class);
        boolean updating = !demo && !archiveReady && (prepared == null || !prepared.detailsReady());
        renderedShowingPlaceholder = (prepared == null);
        renderedContentSignature = signatureOf(prepared);
        AccountsScreenBinder.bindAccounts(
            this, content, theme, INK, MUTED, SURFACE, PINE, showBalance, updating, expandedAccounts,
            smsActionLabel(), prepared, zone, accountsCallbacks()
        );
    }

    private void toggleShowBalanceInPlace() {
        showBalance = !showBalance;
        if (accountsEyeButton != null) {
            accountsEyeButton.setImageResource(showBalance ? R.drawable.balance_hide : R.drawable.balance_show);
            accountsEyeButton.setContentDescription(showBalance ? "Hide Balances" : "Show Balances");
        }
        if ("Accounts".equals(page) && accountsBalanceUpdater != null) {
            accountsBalanceUpdater.accept(showBalance);
        } else if ("Balance history".equals(page) && balanceHistoryUpdater != null) {
            balanceHistoryUpdater.accept(showBalance, selectedBalanceAccount);
        }
    }

    private AccountsScreenBinder.Callbacks accountsCallbacks() {
        return new AccountsScreenBinder.Callbacks() {
            @Override public boolean onToggleShowBalance() {
                toggleShowBalanceInPlace();
                return showBalance;
            }
            @Override public void onOpenBalanceHistory() { navigate("Balance history"); }
            @Override public void onConnectSms() { connectSms(); }
            @Override public boolean onToggleExpanded(String key) {
                if (!expandedAccounts.add(key)) {
                    expandedAccounts.remove(key);
                    return false;
                }
                return true;
            }
            @Override public void onOpenMessage(Ledger.Message message) { showMessage(message); }
            @Override public void onOpenMessageWithAmount(Ledger.Message message, BigDecimal amount) { showMessage(message, amount); }
            @Override public void onOpenCardDetail(CardAccounts.Id id) { openCardDetail(id); }
            @Override public void onOpenBillingCycle(CardAccounts.Id id) { configureCard(id); }
            @Override public void onHideCard(CardAccounts.Id id) {
                cardPrefs().edit().putBoolean("hidden:" + id, true).apply();
                cardSettingsVersion++;
                dirtyCardKeys.add(AccountsModel.cardKey(id));
                preparedCache.removeIf(k -> CACHE_DEDUCTIONS.equals(k.screen()));
                SpendingWidget.refresh(MainActivity.this);
                render();
            }
            @Override public void onRestoreHiddenCard(CardAccounts.Id id) {
                cardPrefs().edit().remove("hidden:" + id).apply();
                cardSettingsVersion++;
                dirtyCardKeys.add(AccountsModel.cardKey(id));
                preparedCache.removeIf(k -> CACHE_DEDUCTIONS.equals(k.screen()));
                SpendingWidget.refresh(MainActivity.this);
                render();
            }
            @Override public void onSelectBalanceAccount(String label) {
                selectedBalanceAccount = label;
                if ("Balance history".equals(page) && balanceHistoryUpdater != null) {
                    balanceHistoryUpdater.accept(showBalance, selectedBalanceAccount);
                }
            }
            @Override public void bindBalanceVisibilityUpdater(java.util.function.Consumer<Boolean> updater) {
                accountsBalanceUpdater = updater;
            }
            @Override public void bindBalanceHistoryUpdater(java.util.function.BiConsumer<Boolean, String> updater) {
                balanceHistoryUpdater = updater;
            }
        };
    }

    private android.content.SharedPreferences cardPrefs() {
        return getSharedPreferences("card_settings", MODE_PRIVATE);
    }

    private void openCardDetail(CardAccounts.Id id) {
        startActivity(CardProgrammeActivity.intent(this, id.toString(), "detail"));
    }

    private void configureCard(CardAccounts.Id id) {
        var form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(12), dp(24), 0);
        text(form, "Set statement day, due day and total credit limit to calculate your daily Safe to spend allowance for this credit card.", 13, MUTED, false);
        var fields = new ArrayList<NumberPicker>();
        String[] keys = {"close:", "due:"};
        int[] defaults = {19, 8};
        for (int i = 0; i < keys.length; i++) {
            text(form, i == 0 ? "Statement generation day" : "Payment due day", 15, INK, true);
            var picker = new NumberPicker(this);
            picker.setMinValue(1);
            picker.setMaxValue(31);
            picker.setValue(cardPrefs().getInt(keys[i] + id, defaults[i]));
            form.addView(picker);
            fields.add(picker);
        }
        text(form, "Total credit limit (₹)", 15, INK, true);
        var limit = new EditText(this);
        limit.setSingleLine(true);
        limit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        limit.setText(cardPrefs().getString("limit:" + id, ""));
        form.addView(limit);
        text(form, "Cycle budget (₹, optional)", 15, INK, true);
        var budget = new EditText(this);
        budget.setSingleLine(true);
        budget.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        budget.setText(cardPrefs().getString("budget:" + id, ""));
        form.addView(budget);
        String payKey = BankBalances.cardPaymentAccountKey(id);
        String currentPayAcct = daily.get(payKey);
        var payKeys = new ArrayList<String>();
        var payLabels = new ArrayList<String>();
        payKeys.add("");
        payLabels.add("None (SMS Only)");
        for (var h : bankBalances) {
            String key = h.latest().bank() + "|" + h.latest().account();
            payKeys.add(key);
            payLabels.add(balanceAccountLabel(h));
        }
        int payIdx = Math.max(0, payKeys.indexOf(currentPayAcct));
        text(form, "Payment Bank Account", 15, INK, true);
        text(form, "Used to deduct card payments from your bank balance when your bank does not send a separate debit SMS.", 12, MUTED, false);
        var payAccountPicker = new OptionPicker(this, "Payment Bank Account", payLabels.toArray(new String[0]), payIdx);
        form.addView(payAccountPicker);
        var scroll = new ScrollView(dialogContext());
        scroll.addView(form);
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_billing_cycle_limit_548f5b).setView(scroll)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_save_1509f5, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            form.clearFocus();
            String value = limit.getText().toString().trim();
            if (!value.isEmpty() && (!value.matches("[0-9]{1,12}(\\.[0-9]{1,2})?") || new BigDecimal(value).signum() <= 0)) {
                limit.setError("Enter a positive limit with up to two decimal places");
                return;
            }
            String budgetValue = budget.getText().toString().trim();
            if (!budgetValue.isEmpty() && (!budgetValue.matches("[0-9]{1,12}(\\.[0-9]{1,2})?") || new BigDecimal(budgetValue).signum() <= 0)) {
                budget.setError("Enter a positive budget with up to two decimal places");
                return;
            }
            cardPrefs().edit().putInt(keys[0] + id, fields.get(0).getValue())
                .putInt(keys[1] + id, fields.get(1).getValue()).putString("limit:" + id, value)
                .putString("budget:" + id, budgetValue).apply();
            cardSettingsVersion++;
            dirtyCardKeys.add(AccountsModel.cardKey(id));
            preparedCache.removeIf(k -> CACHE_DEDUCTIONS.equals(k.screen()));
            int selPay = payAccountPicker.getSelectedItemPosition();
            String chosenPayAcct = selPay >= 0 && selPay < payKeys.size() ? payKeys.get(selPay) : "";
            if (!chosenPayAcct.equals(currentPayAcct) && (archiveReady || summaryReady) && !demo) {
                dialog.dismiss();
                saveDaily(d -> d.with(payKey, chosenPayAcct), () -> {
                    SpendingWidget.refresh(this);
                    toast("Card Settings Saved.");
                });
                return;
            }
            SpendingWidget.refresh(this);
            dialog.dismiss();
            toast("Card Settings Saved.");
            render();
        });
    }

    void drawBalanceChart(LinearLayout host, List<BankBalances.Point> points, LocalDate from, LocalDate until) {
        drawBalanceChart(host, points, from, until, PINE, OUTLINE);
    }

    private void drawBalanceChart(LinearLayout host, List<BankBalances.Point> points, LocalDate from, LocalDate until, int accent, int grid) {
        var chart = new BalanceChart(this, points, from, until, accent, grid, point ->
            toast(point.day().format(MESSAGE_DATE) + " · " + money(point.snapshot().amount())));
        host.addView(chart, new LinearLayout.LayoutParams(-1, dp(132)));
    }

    private String balanceAccountLabel(BankBalances.History history) {
        return AccountsModel.accountLabel(history);
    }

    private void balanceTrend() {
        prepareBalanceHistoryInBackground();
        var prepared = cachedPreparedValue(CACHE_BALANCE_HISTORY, month, AccountsModel.BalanceHistoryPrepared.class);
        renderedShowingPlaceholder = (prepared == null);
        renderedContentSignature = signatureOf(prepared);
        AccountsScreenBinder.bindBalanceHistory(
            this, content, theme, INK, MUTED, SURFACE, showBalance, selectedBalanceAccount,
            prepared, accountsCallbacks()
        );
    }

    private String transactionWhen(Ledger.Message message) {
        var time = Trip.time(message, zone);
        return (time.received() ? "SMS received " : "") + TRANSACTION_TIME.format(time.instant().atZone(zone));
    }

    LinearLayout financeRow(LinearLayout host, String title, String detail, String amount) {
        var row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(6), dp(8), dp(6));
        row.setMinimumHeight(dp(52));
        row.setBackground(touchShape(SURFACE, 10));
        host.addView(row);
        var labels = column();
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        text(labels, title, 15, INK, true);
        text(labels, detail, 12, MUTED, false);
        var value = text(row, amount, 15, INK, true);
        value.setFontFeatureSettings("tnum");
        value.setPadding(dp(8), 0, 0, 0);
        return row;
    }

    private void monthlyStatistics(SpendingReport report) {
        var screen = new FinancePanel(this, "Monthly spending");
        var panel = screen.body();
        screen.scroll().addView(panel);
        var hero = screen.card(panel, SURFACE);
        text(hero, month.format(MONTH_TITLE), 16, MUTED, true);
        text(hero, debitText(report.total), 30, theme.expense(), true);
        text(hero, report.count() + " SMS-detected expenses", 14, MUTED, false);
        screen.gap(panel, 12);
        int totalCount = report.count();
        if (totalCount > 0) financeRow(panel, "Average expense", totalCount + " detected expenses",
            money(report.total.divide(BigDecimal.valueOf(totalCount), 2, java.math.RoundingMode.HALF_UP)));
        if (report.previousTotal != null) {
            var change = report.total.subtract(report.previousTotal);
            financeRow(panel, "Change from " + month.minusMonths(1).format(MONTH_TITLE),
                "SMS coverage may differ", (change.signum() < 0 ? "−" : "+") + money(change.abs()));
        }
        screen.gap(panel, 16);
        text(panel, "Spending by category", 18, INK, true);
        for (var entry : report.ranked) {
            screen.gap(panel, 6);
            int count = report.counts.getOrDefault(entry.getKey(), 0);
            var row = financeRow(panel, daily.displayName(entry.getKey()), count + (count == 1 ? " expense · " : " expenses · ")
                + SpendingReport.percent(entry.getValue(), report.total), debitText(entry.getValue()));
            ((TextView) row.getChildAt(1)).setTextColor(theme.expense());
        }
        screen.show();
    }

    private String debitText(BigDecimal amount) {
        return (amount.signum() > 0 ? "−" : "") + money(amount);
    }

    private EditText planInput(LinearLayout panel, String label, String value, int type) {
        text(panel,label,14,INK,true);
        var input = new EditText(dialogContext());
        input.setSingleLine(true);
        input.setInputType(type);
        input.setText(value);
        panel.addView(input);
        return input;
    }

    private BigDecimal planAmount(EditText field) {
        String raw = field.getText().toString().trim();
        if (!raw.matches("[0-9]{1,11}(\\.[0-9]{1,2})?")) throw new IllegalArgumentException();
        return new BigDecimal(raw);
    }

    private void paydayPlan() {
        if (!archiveReady && !demo && store != null) {
            withFullArchive(this::paydayPlan);
            return;
        }
        var screen = new FinancePanel(this, "Set Your Pace");
        var body = screen.body();
        screen.scroll().addView(body);
        View sheetView = SetPaceSheetBinder.inflateAndBind(
            this, body, screen.theme, daily, messages, bankBalances, zone,
            (payday, goal, extraBills, overrideBal, income, cardBudget, upiShare, checkedBills, candidateBillIds) -> {
                long now = System.currentTimeMillis();
                screen.dismiss();
                saveDaily(d -> {
                    DailyLedger next = d;
                    for (String id : candidateBillIds) {
                        next = next.with("reserve:" + id, checkedBills.contains(id) ? "1" : "");
                    }
                    return next.with("payday:balance", overrideBal)
                        .with("payday:goal", goal.toPlainString())
                        .with("payday:bills", extraBills.toPlainString())
                        .with("payday:income", income)
                        .with("payday:card_budget", cardBudget)
                        .with("payday:upi_share", upiShare)
                        .with("payday:date", payday.toString())
                        .with("payday:since", Long.toString(now));
                }, () -> {
                    SpendingWidget.refresh(this);
                    toast("Saved Plan");
                });
            }
        );
        body.addView(sheetView);
        screen.show();
    }

    private record PauseSheetPrep(PaydayPlan.PaceSnapshot snap, List<WaitListStore.Item> waiting, PriceInTerms.Config terms) {}

    private void checkBeforeYouBuy() {
        var today = LocalDate.now(zone);
        var activeStore = store;
        boolean full = archiveReady || demo || activeStore == null;
        var currentMessages = messages;
        var currentDaily = daily;
        var currentAdjustments = adjustments;
        var currentBalances = bankBalances;
        ZoneId z = zone;
        long sinceMs = recentWindowStartMs(currentDaily, today, YearMonth.from(today), z);
        run(() -> {
            long nowMs = System.currentTimeMillis();
            var rows = full
                ? currentMessages
                : activeStore.readFinancialMessagesInRange(sinceMs, nowMs + 86_400_000L);
            var rules = activeStore != null && !demo ? activeStore.allPayeeRules() : PayeeRule.fromDaily(currentDaily);
            var spending = SpendingLedger.build(rows, currentDaily, currentAdjustments, rules, null, null, true, z, nowMs);
            var snap = PaydayPlan.pace(currentDaily, spending, today, z, currentBalances, null);
            var waiting = WaitListStore.waiting(this);
            return new PauseSheetPrep(snap, waiting, PriceInTerms.config(currentDaily, snap.hasPayday() ? snap.pace() : null));
        }, prep -> PauseBuySheetBinder.open(this, themeTokens(), prep.snap(), prep.waiting(), prep.terms(), new PauseBuySheetBinder.Callbacks() {
            @Override public void onRemindTomorrow(String name, long paise) {
                worker.execute(() -> {
                    WaitListStore.add(MainActivity.this, name, paise, System.currentTimeMillis());
                    runOnUiThread(() -> {
                        toast("Reminder Set for Tomorrow");
                        render();
                    });
                });
            }
            @Override public void onSkipIt(String name, long paise) {
                worker.execute(() -> {
                    var created = WaitListStore.recordSkippedNow(MainActivity.this, name, paise, System.currentTimeMillis());
                    SpendingWidget.refresh(MainActivity.this);
                    runOnUiThread(() -> {
                        activeUndoLabel = "Saved " + MoneyFormat.wholePaise(paise) + " by Waiting";
                        activeUndoAction = () -> worker.execute(() -> {
                            WaitListStore.undoSkippedNow(MainActivity.this, created.id());
                            SpendingWidget.refresh(MainActivity.this);
                            runOnUiThread(() -> {
                                activeUndoLabel = null;
                                activeUndoAction = null;
                                render();
                            });
                        });
                        toast("Counted " + MoneyFormat.wholePaise(paise) + " as Saved");
                        render();
                    });
                });
            }
            @Override public void onResolveWaiting(WaitListStore.Item item, boolean skipped) {
                worker.execute(() -> {
                    if (skipped) WaitListStore.markSkipped(MainActivity.this, item.id());
                    else WaitListStore.markBought(MainActivity.this, item.id());
                    SpendingWidget.refresh(MainActivity.this);
                    runOnUiThread(() -> {
                        toast(skipped ? "Counted " + MoneyFormat.wholePaise(item.amountPaise()) + " as Saved" : "Marked as Bought");
                        render();
                    });
                });
            }
        }));
    }

    private void openPledgeDialog(String category) {
        var period = YearMonth.now(zone);
        long budget = daily.budget(period, category);
        BigDecimal spent = spendingByMonth.getOrDefault(period, Collections.emptyMap()).getOrDefault(category, BigDecimal.ZERO);
        BigDecimal remaining = budget > 0 ? CategorySplit.rupees(budget).subtract(spent).max(BigDecimal.ZERO) : BigDecimal.ZERO;
        var daysLeft = Math.max(1L, period.lengthOfMonth() - LocalDate.now(zone).getDayOfMonth() + 1L);
        var weekCap = remaining.multiply(BigDecimal.valueOf(Math.min(7L, daysLeft)))
            .divide(BigDecimal.valueOf(daysLeft), 0, java.math.RoundingMode.DOWN);
        String name = daily.displayName(category);
        var panel = column();
        text(panel, name + " is nearing its monthly budget.", 14, MUTED, false);
        text(panel, "Hold the rest of this week to " + money(weekCap), 18, INK, true);
        PrivacyDialog.builder(this)
            .setTitle(R.string.ui_title_weekly_budget_pledge_ed271b)
            .setView(panel)
            .setNegativeButton(R.string.ui_button_not_now_ccb4c3, null)
            .setPositiveButton(R.string.ui_button_accept_89713b, (d, w) -> {
                saveDaily(state -> state.with("pledge:" + category + ":" + period, weekCap.toPlainString()),
                    () -> toast("Pledge saved for " + name + "."));
            })
            .show();
    }

    private void emiTracker() {
        if (!archiveReady && !demo) { toast("Loading Inbox… Please Try Again."); return; }
        var panel = column();
        var scroll = new ScrollView(dialogContext()); scroll.addView(panel);
        var period = month;
        var dialog = PrivacyDialog.builder(this).setTitle("Expected EMIs · " + period).setView(scroll).setNegativeButton(R.string.ui_button_close_7d9eb7,null).create();
        int count = 0;
        for (String key : new TreeSet<>(daily.keys())) {
            if (!key.startsWith("expectedemi:")) continue;
            count++;
            String[] fields = daily.get(key).split("\\|",-1);
            LocalDate due = period.atDay(Math.min(period.lengthOfMonth(),Integer.parseInt(fields[2])));
            String paid = "emipaid:" + key.substring(12) + ":" + period;
            boolean manual = !daily.get(paid).isEmpty();
            boolean detected = false;
            for (var m : financialInput(messages)) {
                var t = m.transaction();
                if (t == null || t.kind != FinanceSms.Kind.EXPENSE && t.kind != FinanceSms.Kind.TRANSFER
                    || t.amount.compareTo(new BigDecimal(fields[1])) != 0 || !m.body.toLowerCase(Locale.ROOT).contains(fields[0].toLowerCase(Locale.ROOT))) continue;
                var day = Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
                if (Math.abs(day.toEpochDay()-due.toEpochDay()) <= 3) { detected = true; break; }
            }
            text(panel,fields[0]+" · "+money(new BigDecimal(fields[1]))+" · "+due,15,INK,true);
            text(panel,manual ? "Marked Paid" : detected ? "Matching SMS Detected" : due.isBefore(LocalDate.now(zone)) ? "Payment Unconfirmed" : "Upcoming",14,MUTED,false);
            if (!detected || manual) button(panel,manual ? "Undo Paid" : "Mark Paid",()->{dialog.dismiss();saveDaily(d->d.with(paid,manual ? "" : "1"),this::emiTracker);});
        }
        if (count == 0) {
            text(panel, "No Expected EMIs Added Yet. Add One to Track Monthly Loan Payments.", 14, MUTED, false);
        }
        button(panel,"Add Monthly EMI",()->{dialog.dismiss(); addExpectedEmi();});
        dialog.show();
    }

    private void addExpectedEmi() {
        var panel = column();
        var name = planInput(panel,"Lender or loan keyword in SMS","",InputType.TYPE_CLASS_TEXT);
        var amount = planInput(panel,"Monthly EMI ₹","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        var day = planInput(panel,"Due day (1–31)","",InputType.TYPE_CLASS_NUMBER);
        var dlg = PrivacyDialog.builder(this).setTitle(R.string.ui_title_add_monthly_emi_376cd0).setView(panel).setPositiveButton(R.string.ui_button_save_1509f5,null).setNegativeButton(R.string.ui_button_cancel_19766e,null).show();
        dlg.getButton(-1).setOnClickListener(v -> {
            try {
                String lender = name.getText().toString().trim();
                int n = Integer.parseInt(day.getText().toString());
                var value = planAmount(amount);
                if (n<1 || n>31 || lender.isEmpty() || lender.contains("|") || value.signum()==0) throw new IllegalArgumentException();
                dlg.dismiss();
                saveDaily(d->d.with("expectedemi:"+UUID.randomUUID(),lender+"|"+value+"|"+n),this::emiTracker);
            } catch (RuntimeException invalid) { toast("Check lender, amount and due day"); }
        });
    }

    private void savingsScenario() {
        run(() -> MonthlyOutlook.from(store.read(),LocalDate.now(zone),zone,ExpenseForecast.selectedModel(getSharedPreferences("expense_forecast",MODE_PRIVATE).getString("model",""))),this::showSavingsScenario);
    }

    private void showSavingsScenario(MonthlyOutlook forecast) {
        var panel = column();
        var result = text(panel,"",17,INK,true);
        var cuts = new BigDecimal[]{BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO};
        Runnable update = () -> {
            var total = cuts[0].add(cuts[1]).add(cuts[2]);
            result.setText("Potential monthly saving  "+money(total)+(forecast.nextSavings()==null ? "\nSavings forecast pending" : "\nProjected next month after cuts  "+money(forecast.nextSavings().add(total))));
        };
        var cats = new String[]{"Food","Shopping","Transport"};
        for(int i=0;i<cats.length;i++) {
            final int slot=i;
            String category=cats[i];
            var amount=spendingByMonth.getOrDefault(month,Collections.emptyMap()).getOrDefault(category,BigDecimal.ZERO);
            var label=text(panel,category+" · "+money(amount)+" · 0% cut",14,MUTED,false);
            var bar=new SeekBar(dialogContext()); panel.addView(bar);
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onStartTrackingTouch(SeekBar b) {}
                public void onStopTrackingTouch(SeekBar b) {}
                public void onProgressChanged(SeekBar b,int progress,boolean user){
                    cuts[slot]=amount.multiply(BigDecimal.valueOf(progress)).movePointLeft(2);
                    label.setText(category+" · "+money(amount)+" · "+progress+"% cut"); update.run();
                }
            });
        }
        update.run();
        text(panel,"Assumes "+month+" category cuts repeat next month.",13,MUTED,false);
        PrivacyDialog.builder(this).setTitle(R.string.ui_title_savings_what_if_75b4d9).setView(panel).setPositiveButton(R.string.ui_button_close_7d9eb7,null).show();
    }

    void showMessage(Ledger.Message message) {
        showMessage(message, null);
    }

    void showMessage(Ledger.Message message, BigDecimal displayedAmount) {
        if (rules.unread(message)) rules.read(message, true);
        var transaction = message.transaction();
        if (transaction != null) {
            showTransaction(message, transaction, displayedAmount);
            return;
        }
        String name = sender(message);
        String details = name.equals(message.sender) || message.sender.isEmpty()
            ? message.body : message.sender + "\n\n" + message.body;
        var scroll = new ScrollView(this);
        var messagePanel = column();
        messagePanel.setPadding(dp(20), dp(8), dp(20), dp(12));
        scroll.addView(messagePanel);
        if (CardAccounts.isBillOffer(message.body)) text(messagePanel, "EMI offer", 16, INK, true);
        text(messagePanel, details, 16, INK, false).setTextIsSelectable(true);
        var smsControls = new LinearLayout(this);
        messagePanel.addView(smsControls);
        smsActions(smsControls, message);
        numberChips(messagePanel, message, 6);
        boolean reminder = DueReminder.from(message, daily) != null || "Reminders".equals(Ledger.label(message));
        var reminderAction = reminder ? button(messagePanel, "Reminder details", () -> {}) : null;
        var readAction = message.type == 1 ? button(messagePanel, "Mark unread in Workbench", () -> {}) : null;
        var dialog = PrivacyDialog.builder(this).setTitle(name).setView(scroll)
            .setNegativeButton(R.string.ui_button_close_7d9eb7, null)
            .setPositiveButton(message.starred ? "Unstar" : "Star", (view, choice) -> star(message));
        if (message.type == 1 && OtpCode.isOtp(message.body)) {
            dialog.setNeutralButton(R.string.ui_button_copy_otp_5bf373, (view, choice) -> copyOtpFromMessage(message.body));
        } else if (!message.sender.isEmpty() && threadSender == null) {
            dialog.setNeutralButton(R.string.ui_button_conversation_ccca18, (view, choice) -> openConversation(message.sender));
        }
        var opened = dialog.show();
        if (reminderAction != null) reminderAction.setOnClickListener(view -> {
            opened.dismiss();
            dailyScreen().editReminder(message, DueReminder.from(message, daily));
        });
        if (readAction != null) readAction.setOnClickListener(view -> { rules.read(message, false); opened.dismiss(); render(); });
    }

    private void showTransaction(Ledger.Message message, FinanceSms.Transaction transaction, BigDecimal displayedAmount) {
        showRedesignedPayment(message, transaction, displayedAmount);
    }

    private void editMapPin(FinancePanel screen, Ledger.Message message, BigDecimal amount) {
        var coordinates = new EditText(dialogContext());
        coordinates.setSingleLine(true);
        coordinates.setHint(R.string.ui_text_latitude_longitude_9a1c11);
        coordinates.setText(ExpenseLocation.manualPin(this, message));
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_expense_map_pin_54e902)
            .setMessage(R.string.ui_text_enter_coordinates_to_save_a_pin_leave_bl_2b516e)
            .setView(coordinates).setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_save_1509f5, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                ExpenseLocation.saveManualPin(this, message, coordinates.getText().toString().trim());
                dialog.dismiss();
                screen.dismiss();
                showMessage(message, amount);
            } catch (IllegalArgumentException invalid) {
                coordinates.setError("Enter valid latitude and longitude.");
            } catch (Exception failed) {
                coordinates.setError("Could not save the pin.");
            }
        });
    }

    private String resolveDisplayCategory(Ledger.Message message, Map<String, PayeeRule> rules) {
        String explicit = daily.category(message);
        if (!explicit.isEmpty()) return explicit;
        if (message.categoryOverride != null && !message.categoryOverride.isEmpty()) return message.categoryOverride;
        String key = PayeeRule.normalizeKey(CategoryReview.merchant(message));
        if (!key.isEmpty() && rules != null) {
            var r = rules.get(key);
            if (r != null && r.category() != null && !r.category().isEmpty()) return r.category();
        }
        return Ledger.category(message);
    }

    private void showRedesignedPayment(Ledger.Message message, FinanceSms.Transaction transaction, BigDecimal displayedAmount) {
        var screen = new FinancePanel(this, "Payment");
        screen.menu(anchor -> transactionActions(screen, anchor, message));
        var body = screen.body();
        screen.scroll().addView(body);
        var rules = store != null && !demo ? store.payeeRulesForUi(daily) : PayeeRule.fromDaily(daily);
        BigDecimal amt = displayedAmount == null ? transaction.amount : displayedAmount;
        View sheetView = PaymentSheetBinder.inflateAndBind(
            this, body, screen.theme, message, transaction, amt, messages, daily, adjustments, rules, zone,
            activeUndoLabel,
            activeUndoAction == null ? null : () -> {
                Runnable undo = activeUndoAction;
                screen.dismiss();
                if (undo != null) undo.run();
            },
            () -> {
                activeUndoLabel = null;
                activeUndoAction = null;
            },
            new PaymentSheetBinder.Callbacks() {
                @Override public void onFlowChanged(FlowType nextFlow, String pairedFp, PayeeRule optionalRule, String undoMsg) {
                    if (nextFlow == FlowType.NOT_ME) recordNotMeAlert(message, amt);
                    applyFlowBatchWithUndo(List.of(message), nextFlow, pairedFp, optionalRule, null, undoMsg, () -> {
                        if (!isDestroyed()) {
                            screen.dismiss();
                            showRedesignedPayment(message, transaction, displayedAmount);
                        }
                    });
                }
                @Override public void onCategoryChanged(String categoryId, PayeeRule optionalRule) {
                    applyFlowBatchWithUndo(List.of(message), FlowType.SPEND, null, optionalRule, categoryId,
                        "Category: " + daily.displayName(categoryId), () -> {
                            if (!isDestroyed()) {
                                screen.dismiss();
                                showRedesignedPayment(message, transaction, displayedAmount);
                            }
                        });
                }
                @Override public void onCreateCategoryAndApply(String newCategoryName, PayeeRule optionalRule) {
                    try {
                        DailyLedger testAdded = daily.addCategory(newCategoryName);
                        String createdName = Trip.cleanName(newCategoryName);
                        final DailyLedger prevDaily = daily;
                        final List<PayeeRule> prevRules = new ArrayList<>();
                        run(() -> {
                            if (store != null && !demo) prevRules.addAll(store.allPayeeRules().values());
                            DailyLedger next = prevDaily.addCategory(createdName)
                                .with("category:" + message.fingerprint(), createdName)
                                .with("flow:" + message.fingerprint(), FlowType.SPEND.name())
                                .with("flowsrc:" + message.fingerprint(), FlowTypeSource.USER.name());
                            if (optionalRule != null) next = PayeeRule.writeToDaily(next, optionalRule);
                            if (demo || store == null) return new InboxData(next);
                            DailyLedger applied = store.putDailyOnly(cur -> {
                                DailyLedger u = cur.addCategory(createdName)
                                    .with("category:" + message.fingerprint(), createdName);
                                if (optionalRule != null) u = PayeeRule.writeToDaily(u, optionalRule);
                                return u;
                            });
                            if (optionalRule != null) store.savePayeeRule(optionalRule);
                            return new InboxData(applied);
                        }, result -> {
                            setInbox(result);
                            activeUndoLabel = "Created " + createdName;
                            activeUndoAction = () -> {
                                if (busy) return;
                                run(() -> new InboxData(demo || store == null ? prevDaily : store.restoreDailyAndSync(prevDaily, prevRules, zone)),
                                    restored -> { activeUndoLabel = null; activeUndoAction = null; setInbox(restored); render(); });
                            };
                            toast("Saved Category: " + createdName);
                            render();
                            if (!isDestroyed()) {
                                screen.dismiss();
                                showRedesignedPayment(message, transaction, displayedAmount);
                            }
                        });
                    } catch (IllegalArgumentException invalid) {
                        toast(invalid.getMessage());
                    }
                }
                @Override public void onSaveNoteAndTag(String note, String tripTag) {
                    final DailyLedger prevDaily = daily;
                    final List<PayeeRule> prevRules = new ArrayList<>();
                    run(() -> {
                        if (store != null && !demo) prevRules.addAll(store.allPayeeRules().values());
                        DailyLedger updated;
                        if (demo || store == null) {
                            updated = prevDaily.with("note:" + message.fingerprint(), note)
                                .with("tags:" + message.fingerprint(), tripTag)
                                .with("triptag:" + message.fingerprint(), tripTag);
                        } else {
                            updated = store.putDailyOnly(cur -> cur.with("note:" + message.fingerprint(), note)
                                .with("tags:" + message.fingerprint(), tripTag)
                                .with("triptag:" + message.fingerprint(), tripTag));
                        }
                        return new InboxData(updated);
                    }, result -> {
                        setInbox(result);
                        activeUndoLabel = "Saved Note & Tag";
                        activeUndoAction = () -> {
                            if (busy) return;
                            run(() -> new InboxData(demo || store == null ? prevDaily : store.restoreDailyAndSync(prevDaily, prevRules, zone)),
                                restored -> { activeUndoLabel = null; activeUndoAction = null; setInbox(restored); render(); });
                        };
                        toast("Saved Note & Tag");
                        render();
                        if (!isDestroyed()) {
                            screen.dismiss();
                            showRedesignedPayment(message, transaction, displayedAmount);
                        }
                    });
                }
                @Override public void openSplitByCategory() {
                    screen.dismiss();
                    editCategorySplit(message, () -> showTransaction(message, transaction, displayedAmount));
                }
                @Override public void openSplitWithPeople() {
                    screen.dismiss();
                    openPeopleExpense(message, () -> showTransaction(message, transaction, displayedAmount));
                }
                @Override public void openMapPin() {
                    editMapPin(screen, message, displayedAmount);
                }
                @Override public void attachSmsActions(LinearLayout actionsHost) {
                    smsActions(actionsHost, message);
                }
                @Override public void onSetSalaryOverride(Boolean salaryOrNull) {
                    saveDaily(d -> SalaryDetector.setSalaryOverride(d, message, salaryOrNull), () -> {
                        String msg = salaryOrNull == null ? "Reset Salary Classification to Automatic"
                            : Boolean.TRUE.equals(salaryOrNull) ? "Marked As Salary Credit"
                            : "Marked As Not Salary Credit";
                        toast(msg);
                        if (!isDestroyed()) {
                            screen.dismiss();
                            showRedesignedPayment(message, transaction, displayedAmount);
                        }
                    });
                }
            }
        );
        body.addView(sheetView);
        screen.show();
    }

    private void recordNotMeAlert(Ledger.Message message, BigDecimal amount) {
        if (demo) return;
        var phones = SmsNumbers.phoneNumbers(message.body);
        String detail = "Unrecognized payment of " + money(amount)
            + ". Block UPI in your bank app and call your bank."
            + (phones.isEmpty() ? "" : " Numbers in SMS: " + String.join(", ", phones));
        AlertHistory.add(this, "not_me:" + message.fingerprint(), "Smart", "Flagged as Not Me", detail, message.fingerprint());
    }

    private void applyFlowFromSheet(FinancePanel screen, LinearLayout inlineUndoSlot, Ledger.Message message,
            FinanceSms.Transaction tx, BigDecimal displayedAmount, FlowType nextFlow, String pairedFp,
            PayeeRule rule, String toastLabel) {
        applyFlowFromSheet(screen, inlineUndoSlot, message, tx, displayedAmount, nextFlow, pairedFp, rule, toastLabel, null);
    }

    private void applyFlowFromSheet(FinancePanel screen, LinearLayout inlineUndoSlot, Ledger.Message message,
            FinanceSms.Transaction tx, BigDecimal displayedAmount, FlowType nextFlow, String pairedFp,
            PayeeRule rule, String toastLabel, String explicitCategory) {
        applyFlowBatchWithUndo(List.of(message), nextFlow, pairedFp, rule, explicitCategory, toastLabel, () -> {
            if (!isDestroyed()) {
                screen.dismiss();
                showTransaction(message, tx, displayedAmount);
            }
        });
    }

    private void chooseBatchCategory(List<Ledger.Message> chosen) {
        var cats = daily.categories();
        String[] labels = new String[cats.size()];
        for (int i = 0; i < cats.size(); i++) labels[i] = daily.displayName(cats.get(i));
        PrivacyDialog.builder(this).setTitle(R.string.ui_title_choose_category_97390f)
            .setItems(labels, (d, which) -> {
                String catId = cats.get(which);
                dailySelecting = false;
                dailySelected.clear();
                applyFlowBatchWithUndo(chosen, FlowType.SPEND, null, null, catId,
                    "Updated Category for " + chosen.size() + (chosen.size() == 1 ? " Payment" : " Payments"));
            }).setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
    }

    private void applyFlowBatchWithUndo(List<Ledger.Message> targets, FlowType nextFlow, String pairedFp,
            PayeeRule rule, String explicitCategory, String undoLabel) {
        applyFlowBatchWithUndo(targets, nextFlow, pairedFp, rule, explicitCategory, undoLabel, null);
    }

    private void applyFlowBatchWithUndo(List<Ledger.Message> targets, FlowType nextFlow, String pairedFp,
            PayeeRule rule, String explicitCategory, String undoLabel, Runnable afterApply) {
        if (targets == null || targets.isEmpty() || busy) return;
        final DailyLedger prevDaily = daily;
        final List<PayeeRule> prevRules = new ArrayList<>();
        run(() -> {
            if (store != null && !demo) prevRules.addAll(store.allPayeeRules().values());
            DailyLedger updatedDaily;
            if (demo || store == null) {
                DailyLedger d = prevDaily;
                for (var m : targets) {
                    String fp = m.fingerprint();
                    d = d.with("flow:" + fp, nextFlow.name())
                        .with("flowsrc:" + fp, FlowTypeSource.USER.name())
                        .with("flowdismiss:" + fp, nextFlow == FlowType.SPEND ? "1" : "");
                    if (pairedFp != null && !pairedFp.isEmpty() && targets.size() == 1) {
                        d = d.with("flowpair:" + fp, pairedFp)
                            .with("flow:" + pairedFp, FlowType.TRANSFER.name())
                            .with("flowsrc:" + pairedFp, FlowTypeSource.USER.name())
                            .with("flowpair:" + pairedFp, fp);
                    }
                    if (explicitCategory != null && !explicitCategory.isEmpty()) {
                        d = d.with("category:" + fp, explicitCategory);
                    }
                }
                if (rule != null && nextFlow != FlowType.NOT_ME) d = PayeeRule.writeToDaily(d, rule);
                updatedDaily = d;
            } else {
                updatedDaily = store.applyFlowChange(targets, nextFlow, pairedFp, rule, explicitCategory, null, 0L, zone);
            }
            return new InboxData(updatedDaily);
        }, result -> {
            setInbox(result);
            activeUndoLabel = undoLabel;
            activeUndoAction = () -> {
                if (busy) return;
                run(() -> {
                    DailyLedger reverted = (demo || store == null)
                        ? prevDaily
                        : store.restoreDailyAndSync(prevDaily, prevRules, zone);
                    return new InboxData(reverted);
                }, restored -> {
                    activeUndoLabel = null;
                    activeUndoAction = null;
                    setInbox(restored);
                    toast("Undid Change");
                    render();
                });
            };
            toast(undoLabel);
            render();
            if (afterApply != null) afterApply.run();
        });
    }

    private void transactionActions(FinancePanel screen, View anchor, Ledger.Message message) {
        var menu = new PopupMenu(dialogContext(), anchor);
        var actions = menu.getMenu();
        var tx = message.transaction();
        if (tx != null && tx.kind != FinanceSms.Kind.BILL) {
            actions.add("Not a Spend").setOnMenuItemClickListener(item -> {
                screen.dismiss();
                applyFlowBatchWithUndo(List.of(message), FlowType.EXCLUDED, null, null, null, "Marked as Not Spending");
                return true;
            });
        }
        actions.add(message.starred ? "Unstar message" : "Star message").setOnMenuItemClickListener(item -> {
            screen.dismiss();
            star(message);
            return true;
        });
        if (Ledger.expense(message) != null) {
            actions.add("Edit category").setOnMenuItemClickListener(item -> { screen.dismiss(); editCategory(message); return true; });
            actions.add("Notes and tags").setOnMenuItemClickListener(item -> { screen.dismiss(); dailyScreen().edit(message); return true; });
            actions.add(message.hasSplit() ? "Edit category split" : "Split expense by category").setOnMenuItemClickListener(item -> {
                screen.dismiss(); editCategorySplit(message, null); return true;
            });
            actions.add(message.hasPeople() ? "People split and repayments" : "Split with people").setOnMenuItemClickListener(item -> {
                screen.dismiss(); openPeopleExpense(message, null); return true;
            });
        }
        var reminder = DueReminder.from(message, daily);
        if (reminder != null || "Reminders".equals(Ledger.label(message))) {
            actions.add("Reminder details").setOnMenuItemClickListener(item -> {
                screen.dismiss(); dailyScreen().editReminder(message, reminder); return true;
            });
        }
        if (message.type == 1) {
            actions.add("Mark unread in Workbench").setOnMenuItemClickListener(item -> {
                rules.read(message, false); screen.dismiss(); render(); return true;
            });
        }
        if (ManualCash.isManual(message) && !demo && store != null) {
            actions.add("Delete Cash Entry").setOnMenuItemClickListener(item -> {
                screen.dismiss();
                run(() -> new InboxData(store.deleteManualEntry(message.fingerprint())), updated -> {
                    setInbox(updated);
                    render();
                    toast("Deleted Cash Entry");
                });
                return true;
            });
        }
        if (!message.sender.isEmpty() && threadSender == null) {
            actions.add("Open conversation").setOnMenuItemClickListener(item -> {
                screen.dismiss(); openConversation(message.sender); return true;
            });
        }
        menu.show();
    }

    private void inboxIcon(LinearLayout parent, int drawable, String label, boolean selected, Runnable action) {
        InboxController.inboxIcon(this, parent, drawable, label, selected, action);
    }

    private void copyMessageText(String body, int count) {
        InboxController.copyMessageText(this, body, count);
    }

    private void smsActions(LinearLayout actions, Ledger.Message message) {
        inboxIcon(actions, R.drawable.trip_copy, "Copy SMS", false, () -> copyMessageText(message.body, 1));
        var numbers = SmsNumbers.find(message.body);
        if (message.type == 1 && OtpCode.isOtp(message.body)) numbers.removeAll(OtpCode.candidates(message.body));
        if (!numbers.isEmpty()) {
            inboxIcon(actions, R.drawable.finance_numbers, "Copy numbers from SMS", false, () -> {
                if (numbers.size() == 1) { copyNumber(numbers.get(0)); return; }
                PrivacyDialog.builder(this).setTitle(R.string.ui_title_choose_a_number_to_copy_b83286)
                    .setItems(numbers.toArray(new String[0]), (dialog, index) -> copyNumber(numbers.get(index)))
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
            });
        }
        var links = SmsLinks.find(message.body);
        if (!links.isEmpty()) {
            inboxIcon(actions, R.drawable.finance_link, "Copy or open SMS links", false, () -> {
                if (links.size() == 1) { showLink(links.get(0)); return; }
                String[] labels = links.stream().map(java.net.URI::toString).toArray(String[]::new);
                PrivacyDialog.builder(this).setTitle(R.string.ui_title_choose_a_link_ffc5d7)
                    .setItems(labels, (dialog, index) -> showLink(links.get(index)))
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
            });
        }
    }

    private void showLink(java.net.URI link) {
        String url = link.toASCIIString();
        PrivacyDialog.builder(this).setTitle(link.getHost())
            .setMessage(url).setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setNeutralButton(R.string.ui_button_copy_link_724e78, (dialog, which) -> {
                SensitiveClipboard.copy(this, "Link from SMS", url);
                if (android.os.Build.VERSION.SDK_INT < 33) toast("Link copied");
            })
            .setPositiveButton(R.string.ui_button_open_link_61fb67, (dialog, which) -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)); }
                catch (android.content.ActivityNotFoundException missing) { toast("No browser is available."); }
            }).show();
    }

    void numberChips(LinearLayout container, Ledger.Message item, int compactLimit) {
        var numbers = SmsNumbers.find(item.body);
        boolean otp = item.type == 1 && OtpCode.isOtp(item.body);
        if (otp) numbers.removeAll(OtpCode.candidates(item.body));
        if (numbers.isEmpty()) return;
        var scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        container.addView(scroll);
        var chips = new LinearLayout(this);
        scroll.addView(chips);
        for (int index = 0; index < Math.min(compactLimit, numbers.size()); index++) {
            String value = numbers.get(index);
            var chip = control(chips, value, false, "chip", () -> copyNumber(value));
            chip.setContentDescription("Copy " + value);
            chip.setSingleLine();
            chip.setMaxWidth(dp(184));
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        if (numbers.size() > compactLimit) {
            control(chips, "More numbers", false, "chip", () ->
                PrivacyDialog.builder(this).setTitle(R.string.ui_title_choose_a_number_to_copy_b83286)
                    .setItems(numbers.toArray(new String[0]), (dialog, index) -> copyNumber(numbers.get(index)))
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null).show());
        }
    }

    private void copyNumber(String value) {
        SensitiveClipboard.copy(this, "Number from SMS", value);
        if (android.os.Build.VERSION.SDK_INT < 33) toast("Number copied");
    }

    void copyOtpFromMessage(String body) {
        List<String> codes = OtpCode.candidates(body);
        if (codes.size() == 1) {
            copyOtp(codes.get(0));
        } else if (codes.isEmpty()) {
            selectOtpText(body);
        } else {
            PrivacyDialog.builder(this).setTitle(R.string.ui_title_choose_the_otp_to_copy_c70ba1)
                .setItems(codes.toArray(new String[0]), (dialog, choice) -> copyOtp(codes.get(choice)))
                .setNeutralButton(R.string.ui_button_select_text_21944e, (dialog, choice) -> selectOtpText(body))
                .setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
        }
    }

    private void selectOtpText(String body) {
        var scroll = new ScrollView(this);
        var content = column();
        content.setPadding(dp(20), dp(10), dp(20), dp(10));
        scroll.addView(content);
        text(content, "Press and hold the code, then adjust the selection.", 14, MUTED, false);
        var message = text(content, body, 17, INK, false);
        message.setTextIsSelectable(true);
        message.setCustomSelectionActionModeCallback(new android.view.ActionMode.Callback() {
            @Override public boolean onCreateActionMode(android.view.ActionMode mode, android.view.Menu menu) { return true; }
            @Override public boolean onPrepareActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                menu.clear();
                return true;
            }
            @Override public boolean onActionItemClicked(android.view.ActionMode mode, android.view.MenuItem item) { return false; }
            @Override public void onDestroyActionMode(android.view.ActionMode mode) {}
        });
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_select_the_otp_0f5467).setView(scroll)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_copy_selected_906b48, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int start = message.getSelectionStart();
            int end = message.getSelectionEnd();
            if (start < 0 || end < 0 || start == end) {
                toast("Select the code in the message first.");
                return;
            }
            copyOtp(body.substring(Math.min(start, end), Math.max(start, end)));
            dialog.dismiss();
        });
    }

    private void copyOtp(String code) {
        SensitiveClipboard.copy(this, "Verification code", code);
        if (android.os.Build.VERSION.SDK_INT < 33) toast("OTP copied");
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("screen", page);
        state.putBoolean("showBalance", showBalance);
        state.putString("month", month.toString());
        state.putString("activityMonth", activityMonth.toString());
        super.onSaveInstanceState(state);
    }

    boolean balanceHiddenPreview;
    boolean previewWeekly;

    private void appearanceScreen() { SettingsDialogCoordinator.appearanceScreen(this); }

    private void workbenchSettings() { SettingsDialogCoordinator.workbenchSettings(this); }

    private void enableNotificationDelivery(boolean otp) { SettingsDialogCoordinator.enableNotificationDelivery(this, otp); }

    private void finishEnablingAlerts(boolean otp) { SettingsDialogCoordinator.finishEnablingAlerts(this, otp); }

    private Button monthButton(LinearLayout controls, String label, String description, int offset) {
        Button button = control(controls, label, false, "month", () -> {
            month = month.plusMonths(offset);
            render();
        });
        button.setTextSize(27);
        button.setContentDescription(description);
        return button;
    }

    private ForecastScreenBinder forecastScreen() {
        return new ForecastScreenBinder(this, zone, messages, daily, adjustments, this::run,
            () -> busy, () -> choose(FORECAST_MODEL, false), this::expenseForecast, this::money);
    }

    void expenseForecast() { forecastScreen().show(); }

    private void installForecastModel(Task<InputStream> source) { forecastScreen().installForecastModel(source); }

    private void moneyInsights(boolean weekly) {
        if (!archiveReady && !demo) { toast("Loading Inbox… Please Try Again."); return; }
        if (!ProBilling.enabled(this)) { ProBilling.show(this); return; }
        var rows = financialInput(messages);
        var journal = daily;
        var adjusted = adjustments;
        run(() -> weekly ? MoneyInsights.weekly(rows,adjusted,journal,LocalDate.now(zone),zone) : MoneyInsights.recurring(rows,adjusted,zone), figures -> {
            var panel = PrivacyDialog.builder(this).setTitle(weekly ? "Weekly Money Recap" : "Likely Recurring Charges").setNeutralButton("Leaks, Autopays And Goals",(d,w)->startActivity(MindfulProgrammeActivity.intent(this)));
            if (figures.isEmpty()) panel.setMessage(R.string.ui_text_no_merchant_has_three_qualifying_monthly_47630d);
            else panel.setItems(figures.stream().map(f -> f.title()+" · "+money(f.amount())).toArray(String[]::new), (v,i) -> {
                var evidence = figures.get(i).evidence();
                var details = PrivacyDialog.builder(this).setTitle(figures.get(i).title());
                if (evidence.isEmpty()) details.setMessage(R.string.ui_text_no_matching_transactions_detected_6f53e3);
                else details.setItems(evidence.stream().map(m -> transactionWhen(m)+" · "+DailyLedger.vendor(m)).toArray(String[]::new),
                    (dialog,index) -> showMessage(evidence.get(index)));
                details.setNegativeButton(R.string.ui_button_close_7d9eb7,null).show();
            });
            panel.setNegativeButton(R.string.ui_button_close_7d9eb7,null).show();
        });
    }

    private void editCategory(Ledger.Message message) {
        editCategory(message, null);
    }

    void editCategory(Ledger.Message message, Runnable returnToList) {
        editCategory(message, returnToList, null);
    }

    void editCategoryInPanel(Ledger.Message message, java.util.function.Consumer<Boolean> onEdited) {
        editCategory(message, null, onEdited);
    }

    private void editCategory(Ledger.Message message, Runnable returnToList, java.util.function.Consumer<Boolean> onPanelEdited) {
        CategoryDialogCoordinator.editCategory(this, message, returnToList, onPanelEdited);
    }

    private void editCategorySplit(Ledger.Message message, Runnable returnToList) {
        CategoryDialogCoordinator.editCategorySplit(this, message, returnToList);
    }

    void openPeopleExpense(Ledger.Message item, Runnable back) {
        CategoryDialogCoordinator.openPeopleExpense(this, item, back);
    }

    private void showOwed() {
        CategoryDialogCoordinator.showOwed(this);
    }

    private double ratio(BigDecimal amount, BigDecimal whole) {
        return whole.signum() == 0 ? 0 : amount.divide(whole, 8, java.math.RoundingMode.HALF_UP).doubleValue();
    }

    private String signedMoney(BigDecimal value) {
        return MoneyFormat.signedCompact(value);
    }

    String money(BigDecimal value) {
        return MoneyFormat.compact(value);
    }

    private void backup() {
        button(content, "Back to Settings", () -> { page = "Settings"; render(); });
        var vault = card(content, DEEP);
        text(vault, "Encrypted backup", 23, Color.WHITE, true);
        text(vault, "Save a passphrase-protected file to Google Drive or local storage.", 15, ON_DEEP, false);
        control(vault, "Export encrypted backup", true, "mint", () -> {
            if (demo) { toast("Exit sample data before exporting."); return; }
            choose(BACKUP, true);
        });
        var scheduled = card(content, SURFACE);
        var settings = ScheduledBackups.preferences(this);
        boolean active = !settings.getString("tree", "").isEmpty();
        text(scheduled, "Scheduled backup", 18, INK, true);
        text(scheduled, settings.getString("status", "Scheduled backups are off."), 14, MUTED, false);
        long last = settings.getLong("verified_at", 0L);
        if (last > 0) text(scheduled, "Last verified " + DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm")
            .format(Instant.ofEpochMilli(last).atZone(zone)), 14, MUTED, false);
        if (active) button(scheduled, "Turn off scheduled backups", () -> {
            ScheduledBackups.disable(this);
            render();
        });
        else button(scheduled, "Enable daily encrypted backups", () -> {
            if (busy || !archiveReady || demo) return;
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), BACKUP_FOLDER);
        });
        var recovery = card(content, SURFACE);
        text(recovery, "Restore or import", 19, INK, true);
        text(recovery, "Bring back a Workbench backup or add messages from an SMS XML file.", 14, MUTED, false);
        button(recovery, "Restore Encrypted Backup", () -> choose(RESTORE, false));
        button(recovery, "Import SMS XML", () -> choose(IMPORT, false));
        button(recovery, "Import Statement CSV", () -> {
            if (demo) { toast("Exit Sample Data Before Importing."); return; }
            choose(STATEMENT_CSV, false);
        });
        if (demo) button(content, "Exit sample inbox", this::exitDemo);
        else if (messages.isEmpty() && !BuildConfig.FINANCE_ONLY) button(content, "Try sample data", this::openDemo);
    }

    private boolean canReadSms() { return PhoneSmsConsent.canRead(this); }

    String smsActionLabel() {
        if (!BuildConfig.PHONE_SMS) return "Import bank SMS file";
        if (canReadSms()) return "Refresh from phone";
        return BuildConfig.FINANCE_ONLY ? "Connect bank SMS" : "Connect phone SMS";
    }

    void clearBankSms() {
        if (busy || !archiveReady || demo) return;
        PrivacyDialog.builder(this).setTitle(R.string.ui_title_clear_imported_bank_sms_bdae0d)
            .setMessage(R.string.ui_text_this_removes_imported_sms_from_workbench_b12e32)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_clear_83b12c, (dialog, choice) -> {
                PhoneSmsConsent.setConnected(this, false);
                if (BuildConfig.PHONE_SMS) FinanceAlerts.setOptIn(this, false, false);
                run(() -> new InboxData(store.clearImportedSms()), result -> {
                    getSharedPreferences("expense_places", MODE_PRIVATE).edit().clear().apply();
                    AlertHistory.clear(this);
                    LiveDebitTotals.clear(this);
                    WeeklyAllowanceNotifications.clear(this);
                    setInbox(result);
                    clearSelection();
                    threadSender = null;
                    render();
                    toast("Imported bank SMS cleared.");
                });
            }).show();
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        offerPhoneImport();
    }

    private void offerPhoneImport() {
        if (!BuildConfig.PHONE_SMS || !BuildConfig.FINANCE_ONLY || (!archiveReady && !summaryReady) || !inboxForeground
                || isFinishing() || demo || canReadSms()
                || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return;
        var preferences = getSharedPreferences("phone_sms", MODE_PRIVATE);
        if (preferences.contains("connected") || preferences.getBoolean("offered_import", false)) return;
        preferences.edit().putBoolean("offered_import", true).apply();
        whenUnlocked(this::connectSms);
    }

    void startConnectSms() { connectSms(); }

    private void connectSms() {
        if (store == null) return;
        if (importingSms) { toast("SMS Import Already in Progress."); return; }
        if (migratingStorage) { toast("Local Storage Update Already in Progress."); return; }
        if (busy) { toast("Another operation is in progress."); return; }
        if (!BuildConfig.PHONE_SMS) { choose(IMPORT, false); return; }
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            toast("This device does not provide a phone SMS inbox.");
            return;
        }
        if (canReadSms()) {
            syncSms();
            return;
        }
        PrivacyDialog.builder(this).setTitle(BuildConfig.FINANCE_ONLY ? "Connect bank SMS" : "Read SMS on this phone")
            .setMessage(BuildConfig.FINANCE_ONLY
                ? "Android lets Workbench read received SMS so it can find supported bank alerts. Only those alerts are saved. Personal messages, offers and OTPs are skipped. You can decline and import a file or add trip expenses manually."
                : "Allow access to copy received and sent texts into Workbench. Copies stay on this device unless you export a backup. Expense reports use aggregated amounts and counts.")
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_continue_31fbef, (dialog, choice) -> {
                if (checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
                    PhoneSmsConsent.setConnected(this, true);
                    watchRecentSms();
                    syncSms();
                } else requestPermissions(new String[]{Manifest.permission.READ_SMS}, PHONE_SMS);
            }).show();
    }

    @Override protected void onStart() {
        super.onStart();
        YearMonth nowMonth = YearMonth.now(zone);
        if (!nowMonth.equals(currentCalendarMonth)) {
            currentCalendarMonth = nowMonth;
            month = nowMonth;
            activityMonth = nowMonth;
            preparedCache.clear();
            renderedDestination = null;
        }
        SmartAlerts.refreshIfDue(this);
        if (reloadAfterTrips && !busy && !demo) {
            reloadAfterTrips = false;
            if (beforeTrips != WorkbenchStore.revision()) {
                boolean inboxChanged = inboxBeforeTrips != WorkbenchStore.inboxRevision();
                runBackground(() -> new InboxData(store.read()), result -> {
                    setInbox(result);
                    if (!messagePage() || inboxChanged) render();
                    scheduleRecentSms();
                });
            }
        }
        inboxForeground = true;
        watchRecentSms();
    }

    private void watchRecentSms() {
        if (watchingSms || !canReadSms()) return;
        try {
            getContentResolver().registerContentObserver(android.provider.Telephony.Sms.CONTENT_URI, true, smsChanges);
            watchingSms = true;
        } catch (SecurityException ignored) { /* Permission or component access may be revoked; preserve the existing fallback. */
            // Manual refresh remains available if Android denies provider observation.
        }
        scheduleRecentSms();
    }

    @Override protected void onStop() {
        inboxForeground = false;
        super.onStop();
        mainHandler.removeCallbacks(refreshRecent);
        if (watchingSms) {
            getContentResolver().unregisterContentObserver(smsChanges);
            watchingSms = false;
        }
    }

    private boolean liveFinancePage() {
        return messagePage() || Arrays.asList("Home", "Today", "Transactions", "Activity", "Daily", "Accounts", "Plan", "Analytics", "Spending", "Insights").contains(page);
    }

    private void scheduleRecentSms() {
        mainHandler.removeCallbacks(refreshRecent);
        if (inboxForeground && (archiveReady || summaryReady) && !demo && canReadSms() && liveFinancePage()) {
            mainHandler.postDelayed(refreshRecent, 1500);
        }
    }

    private void schedulePostFrameSetup() {
        maintenanceWorker.execute(() -> {
            if (isDestroyed()) return;
            cardPrefs();
            phoneRegion = ContactNames.region(this);
            registerShortcuts();
        });
    }

    private boolean idleMaintenanceScheduled;
    private boolean idleArchiveMaintenanceScheduled;

    private void scheduleIdleMaintenance(boolean withFullArchive) {
        boolean firstIdleRun = !idleMaintenanceScheduled;
        if (withFullArchive) {
            if (idleArchiveMaintenanceScheduled) return;
            idleArchiveMaintenanceScheduled = true;
        } else {
            if (idleMaintenanceScheduled) return;
            idleMaintenanceScheduled = true;
        }
        android.os.Looper.myQueue().addIdleHandler(() -> {
            if (isDestroyed()) return false;
            mainHandler.postDelayed(() -> {
                if (isDestroyed()) return;
                var tasks = new ArrayDeque<Runnable>();
                if (withFullArchive && !demo) {
                    var snapshot = new WorkbenchData(new Archive.State(messages, deletedMessages), Collections.emptyList(), daily);
                    tasks.add(() -> maintenanceWorker.execute(() -> BillNotifier.schedule(getApplicationContext(), snapshot)));
                    tasks.add(this::ensureParsedIndexIfNeeded);
                    tasks.add(this::startPlainMigrationIfNeeded);
                    if (store != null) tasks.add(this::warmCurrentMonthTabsInBackground);
                } else if (!withFullArchive && summaryReady && !demo && store != null) {
                    tasks.add(this::warmCurrentMonthTabsInBackground);
                }
                if (firstIdleRun) {
                    tasks.add(this::refreshContacts);
                    tasks.add(this::offerPhoneImport);
                    tasks.add(this::scheduleRecentSms);
                }
                runIdleStep(tasks);
            }, withFullArchive ? 800 : 100);
            return false;
        });
    }

    private void warmCurrentMonthTabsInBackground() {
        syncExternalDirtyDelta();
        if (demo || store == null || (!summaryReady && !archiveReady)) return;
        LocalDate today = LocalDate.now(zone);
        dropStaleDateOrZoneEntries(today, zone);
        long revision = WorkbenchStore.revision();
        YearMonth targetMonth = month;
        YearMonth activityTargetMonth = activityMonth;
        boolean full = archiveReady;
        boolean preview = demo;
        ZoneId z = zone;
        long insightsScope = scopeEpoch(CACHE_INSIGHTS, targetMonth);
        long accountsScope = scopeEpoch(CACHE_ACCOUNTS, null);
        long balanceHistoryScope = scopeEpoch(CACHE_BALANCE_HISTORY, targetMonth);
        YearMonth activityCacheMonth = full ? null : activityTargetMonth;
        long activityScope = scopeEpoch(CACHE_ACTIVITY, activityCacheMonth);

        var insHit = cachedEntry(CACHE_INSIGHTS, targetMonth, InsightsScreenBinder.Prepared.class);
        boolean needInsights = !preparingInsights && (insHit == null || !insHit.isCurrent(revision, insightsScope, preview, z, today));
        var acctHit = cachedEntry(CACHE_ACCOUNTS, null, AccountsModel.AccountsPrepared.class);
        boolean wantUpgrade = acctHit != null && !acctHit.value().detailsReady()
            && (full || preview || accountsIndexProbeRevision != revision);
        boolean needAccounts = !preparingAccounts && (acctHit == null
            || !acctHit.isCurrent(revision, accountsScope, preview, z, today)
            || wantUpgrade);
        var bhHit = cachedEntry(CACHE_BALANCE_HISTORY, targetMonth, AccountsModel.BalanceHistoryPrepared.class);
        boolean needBalanceHistory = !preparingBalanceHistory && (bhHit == null || !bhHit.isCurrent(revision, balanceHistoryScope, preview, z, today));
        var actHit = cachedEntry(CACHE_ACTIVITY, activityCacheMonth, ActivityScreenBinder.Prepared.class);
        boolean needActivity = !preparingActivity && (actHit == null || !actHit.isCurrent(revision, activityScope, preview, z, today));
        if (!needInsights && !needAccounts && !needBalanceHistory && !needActivity) return;

        boolean canSlice = !dirtyAccountsAll && !dirtyCardsAll && acctHit != null
            && acctHit.demoMode() == preview && Objects.equals(acctHit.zone(), z)
            && Objects.equals(acctHit.computedDate(), today) && acctHit.value().detailsReady();
        final AccountsModel.AccountsPrepared prevAccounts = canSlice ? acctHit.value() : null;
        final Set<String> dirtyAcctSnapshot = canSlice ? Set.copyOf(dirtyAccountKeys) : null;
        final Set<String> dirtyCardSnapshot = canSlice ? Set.copyOf(dirtyCardKeys) : null;

        var totalsSnapshot = spendingByMonth;
        var cachedLedger = cachedSpendingLedger;
        var rows = financialInput(messages);
        var derivedSnapshot = derivedRows;
        var journal = daily;
        var adjusted = adjustments;
        var balances = bankBalances;
        var cards = cardAccounts;
        var prefReader = cardPrefReader();
        var contacts = contactNames;
        var knownMonths = new HashSet<YearMonth>(spendingByMonth.keySet());
        knownMonths.addAll(analytics.keySet());
        var activeStore = store;

        warmWorker.execute(() -> {
            int priorPriority = android.os.Process.myTid() > 0
                ? android.os.Process.getThreadPriority(android.os.Process.myTid()) : 0;
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            } catch (Throwable ignored) {}
            try {
                if (needAccounts && !isDestroyed() && !preparingAccounts) {
                    try {
                        var acctOut = computeAccountsPrepared(
                            prevAccounts, dirtyAcctSnapshot, dirtyCardSnapshot,
                            balances, cards, rows, journal, adjusted, prefReader, contacts, activeStore, full, preview, z, today);
                        if (acctOut != null) {
                            runOnUiThread(() -> {
                                accountsIndexProbeRevision = WorkbenchStore.revision();
                                if (!isDestroyed()) commitPreparedResult(
                                    CACHE_ACCOUNTS, null, accountsScope, preview, z, acctOut.computedAt(), acctOut,
                                    "Accounts".equals(page));
                            });
                        }
                    } catch (Exception unavailable) {
                        SafeLog.failure("MainActivity-warm-accounts", unavailable);
                    }
                }
                if (needBalanceHistory && !isDestroyed() && !preparingBalanceHistory) {
                    try {
                        var bhOut = AccountsScreenBinder.prepareBalanceHistory(targetMonth, balances, System.currentTimeMillis());
                        if (bhOut != null) {
                            runOnUiThread(() -> {
                                if (!isDestroyed()) commitPreparedResult(
                                    CACHE_BALANCE_HISTORY, targetMonth, balanceHistoryScope, preview, z, bhOut.computedAt(), bhOut,
                                    "Balance history".equals(page));
                            });
                        }
                    } catch (Exception unavailable) {
                        SafeLog.failure("MainActivity-warm-balance-history", unavailable);
                    }
                }
                if (needInsights && !isDestroyed() && !preparingInsights) {
                    try {
                        var insOut = computeInsightsPrepared(
                            targetMonth, totalsSnapshot, cachedLedger, rows, derivedSnapshot,
                            journal, adjusted, activeStore, full, preview, z);
                        if (insOut != null) {
                            runOnUiThread(() -> {
                                if (!isDestroyed()) commitPreparedResult(
                                    CACHE_INSIGHTS, targetMonth, insightsScope, preview, z, insOut.computedAt(), insOut,
                                    "Insights".equals(page) || "Analytics".equals(page) || "Spending".equals(page));
                            });
                        }
                    } catch (Exception unavailable) {
                        SafeLog.failure("MainActivity-warm-insights", unavailable);
                    }
                }
                if (needActivity && !isDestroyed() && !preparingActivity) {
                    try {
                        var actOut = computeActivityPrepared(
                            activityTargetMonth, knownMonths, rows, journal, adjusted, cachedLedger, activeStore, full, preview, z);
                        if (actOut != null) {
                            runOnUiThread(() -> {
                                if (!isDestroyed()) commitPreparedResult(
                                    CACHE_ACTIVITY, activityCacheMonth, activityScope, preview, z, actOut.computedAt(), actOut,
                                    "Activity".equals(page) || "Daily".equals(page) || "Transactions".equals(page));
                            });
                        }
                    } catch (Exception unavailable) {
                        SafeLog.failure("MainActivity-warm-activity", unavailable);
                    }
                }
            } finally {
                try {
                    android.os.Process.setThreadPriority(priorPriority);
                } catch (Throwable ignored) {}
            }
        });
    }

    private void runIdleStep(ArrayDeque<Runnable> tasks) {
        if (isDestroyed() || tasks.isEmpty()) return;
        tasks.removeFirst().run();
        if (!tasks.isEmpty()) mainHandler.postDelayed(() -> runIdleStep(tasks), 300);
    }

    private record RecentRefresh(InboxData inbox, HomeSummaryCodec.Summary summary, HomeActionSummary actions) {}

    private void refreshRecentSms() {
        if (importingSms || !inboxForeground || (!archiveReady && !summaryReady) || demo || !canReadSms() || !liveFinancePage()) return;
        final long shownRevision = appliedInboxRevision;
        final boolean full = archiveReady;
        runBackground(() -> {
            var data = store.syncNewSms();
            if (WorkbenchStore.inboxRevision() == shownRevision) return null;
            if (full) return new RecentRefresh(new InboxData(data == null ? store.read() : data), null, null);
            var summary = new HomeSummaryController().refresh(store, zone);
            return new RecentRefresh(null, summary, store.readHomeActions(summary.dataRevision()));
        }, updated -> {
            if (updated == null || demo) return;
            if (updated.inbox() != null) setInbox(updated.inbox());
            else { homeActions = updated.actions(); applyHomeSummary(updated.summary()); }
            freshnessState = "loaded";
            lastLoadedAt = System.currentTimeMillis();
            if (messagePage() && !archiveReady) loadInboxPage(true);
            render();
        });
    }

    String inboxCountText() {
        String count = java.text.NumberFormat.getIntegerInstance().format(messages.size());
        return count + (messages.size() == 1 ? " message" : " messages");
    }

    @Override protected void onRestart() {
        super.onRestart();
        if (archiveReady && !reloadAfterTrips) render();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 601) {
            if (archiveReady && !demo) {
                var snapshot = new WorkbenchData(new Archive.State(messages,deletedMessages),Collections.emptyList(),daily);
                worker.execute(() -> BillNotifier.schedule(this,snapshot));
            }
            return;
        }
        if (grants.length == 0) return;
        if (request == 901) { render(); return; }
        if (request == PHONE_CONTACTS) {
            if (canReadContacts()) refreshContacts();
            else PrivacyDialog.builder(this).setTitle(R.string.ui_title_contact_access_unavailable_5f891c)
                .setMessage(R.string.ui_text_you_can_allow_contacts_in_workbench_s_an_934820)
                .setNegativeButton(R.string.ui_button_close_7d9eb7, null)
                .setPositiveButton(R.string.ui_button_app_info_dde0d3, (dialog, choice) -> startActivity(new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)))).show();
            if (canReadContacts()) render();
            return;
        }
        if (request == ALERT_SMS || request == OTP_SMS) {
            if (FinanceAlerts.canReceive(this)) enableNotificationDelivery(request == OTP_SMS);
            else {
                render();
                showSmsPermissionUnavailable(true);
            }
            return;
        }
        if (request == ALERT_NOTIFICATIONS || request == OTP_NOTIFICATIONS) {
            finishEnablingAlerts(request == OTP_NOTIFICATIONS);
            return;
        }
        if (request != PHONE_SMS || !BuildConfig.PHONE_SMS) return;
        if (checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            PhoneSmsConsent.setConnected(this, true);
            watchRecentSms();
            syncSms();
            return;
        }
        PhoneSmsConsent.setConnected(this, false);
        if (shouldShowRequestPermissionRationale(Manifest.permission.READ_SMS)) {
            toast("SMS access was declined. You can also import an SMS backup XML.");
            return;
        }
        showSmsPermissionUnavailable(false);
    }

    private void showSmsPermissionUnavailable(boolean forAlerts) {
        PrivacyDialog.builder(this).setTitle(R.string.ui_title_sms_access_unavailable_ddc1bd)
            .setMessage(forAlerts
                ? "Check SMS permission in App info. Some installers restrict incoming SMS access, which is required for live alerts."
                : "Check SMS permission in App info. Some installers restrict access to SMS. If the permission switch is unavailable, use SMS XML import.")
            .setNegativeButton(R.string.ui_button_close_7d9eb7, null)
            .setPositiveButton(R.string.ui_button_app_info_dde0d3, (dialog, choice) ->
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)))).show();
    }

    private void syncSms() {
        if (importingSms) return;
        if (migratingStorage) { toast("Finishing local storage update. Try again shortly."); return; }
        importingSms = true;
        importCardTitle = "Reading Your SMS";
        importProcessed = 0;
        importTotal = 0;
        importPaused = false;
        render();
        smsExecutor.execute(() -> {
            boolean uiHandled = false;
            try {
                var activeStore = store != null ? store : new WorkbenchStore(this);
                var synced = activeStore.syncNewSms(new PhoneInbox.Progress() {
                    private long reported;
                    private boolean hasTotals;
                    @Override public void onStage(String stage) {
                        if (stage == null || stage.isEmpty()) return;
                        reported = 0L;
                        hasTotals = false;
                        runOnUiThread(() -> {
                            if (!importingSms || isDestroyed()) return;
                            importCardTitle = stage;
                            updateImportProgress();
                        });
                    }
                    @Override public void onProgress(int processed, int total, List<Ledger.Message> ignored) {
                        long now = android.os.SystemClock.elapsedRealtime();
                        boolean firstTotals = !hasTotals && total > 0;
                        if (!firstTotals && processed < total && now - reported < 350) return;
                        reported = now;
                        if (total > 0) hasTotals = true;
                        runOnUiThread(() -> {
                            if (!importingSms || isDestroyed()) return;
                            importProcessed = processed;
                            importTotal = total;
                            updateImportProgress();
                        });
                    }
                    @Override public boolean isPaused() { return importPaused; }
                });
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    importCardTitle = "Refreshing Spending Totals";
                    updateImportProgress();
                });
                var result = new InboxData(synced == null ? activeStore.read() : synced);
                uiHandled = true;
                runOnUiThread(() -> {
                    if (store == null) store = activeStore;
                    importingSms = false;
                    importPaused = false;
                    importCardTitle = "Reading Your SMS";
                    if (isDestroyed()) return;
                    setInbox(result);
                    archiveReady = true;
                    freshnessState = "loaded";
                    lastLoadedAt = System.currentTimeMillis();
                    saveHomeSnapshot();
                    render();
                    toast(result.items.isEmpty() ? "No Supported Bank SMS Found." : "Phone SMS Synced.");
                });
            } catch (java.io.InterruptedIOException stopped) {
                uiHandled = true;
                runOnUiThread(() -> {
                    importingSms = false;
                    importPaused = false;
                    importCardTitle = "Reading Your SMS";
                    if (!isDestroyed()) render();
                });
            } catch (Exception error) {
                uiHandled = true;
                runOnUiThread(() -> {
                    importingSms = false;
                    importPaused = false;
                    importCardTitle = "Reading Your SMS";
                    freshnessState = "failed";
                    if (isDestroyed()) return;
                    render();
                    String detail = error instanceof IOException && error.getMessage() != null && !error.getMessage().isEmpty()
                        ? error.getMessage()
                        : "Check SMS Permission in App Info or Retry Reading Your Inbox.";
                    PrivacyDialog.builder(this)
                        .setTitle(R.string.ui_title_could_not_read_phone_sms_9b3e31)
                        .setMessage(detail)
                        .setNegativeButton(R.string.ui_button_close_7d9eb7, null)
                        .setPositiveButton(R.string.ui_button_retry_942087, (d, w) -> syncSms())
                        .show();
                });
            } finally {
                if (!uiHandled) {
                    runOnUiThread(() -> {
                        if (importingSms) {
                            importingSms = false;
                            importPaused = false;
                            importCardTitle = "Reading Your SMS";
                            if (!isDestroyed()) render();
                        }
                    });
                }
            }
        });
    }

    private PaydayPlan.Today homePlan;
    private List<ParsedSmsIndex.Row> derivedRows = Collections.emptyList();

    final class InboxData {
        final List<Ledger.Message> items;
        final Map<String, Ledger.Message> byId;
        final Set<String> deleted;
        final Map<YearMonth, Map<String, BigDecimal>> totals;
        final Map<YearMonth, MonthAnalytics> analytics;
        final List<BankBalances.History> balances;
        final List<CardAccounts.Account> cards;
        final FinanceAdjustments adjusted;
        final DailyLedger finance;
        final PaydayPlan.Today plan;
        final List<ParsedSmsIndex.Row> derived;
        final List<Ledger.Message> financial;
        final SpendingLedger spending;

        InboxData(List<Ledger.Message> items) {
            this(new Archive.State(items, deletedMessages));
        }

        InboxData(Archive.State state) {
            this(state, adjustments, daily);
        }

        InboxData(WorkbenchData data) {
            this(data.inbox(), data.adjustments(), data.daily());
        }

        InboxData(DailyLedger nextDaily) {
            this.items = messages;
            this.byId = messagesById;
            this.deleted = deletedMessages;
            this.adjusted = adjustments;
            this.financial = !financialMessagesCache.isEmpty() || items.isEmpty()
                ? financialMessagesCache
                : ParsedSmsIndex.filterFinancial(items);
            var projected = JournalMutationCoordinator.projectDailyUpdate(
                store, demo, zone, MainActivity.this.daily, nextDaily, adjusted, this.financial,
                MainActivity.this.cachedSpendingLedger, MainActivity.this.spendingByMonth,
                MainActivity.this.analytics, MainActivity.this.bankBalances, MainActivity.this.cardAccounts
            );
            this.finance = projected.finance();
            this.totals = projected.totals();
            this.analytics = projected.analytics();
            this.balances = projected.balances();
            this.cards = projected.cards();
            this.plan = projected.plan();
            this.derived = MainActivity.this.derivedRows;
            this.spending = projected.spending();
        }

        InboxData(Archive.State state, FinanceAdjustments adjusted, DailyLedger finance) {
            var projection = new FinancialProjection(state, adjusted, finance, store, demo, zone);
            this.items = projection.items;
            this.byId = new HashMap<>();
            for (var item : items) byId.putIfAbsent(item.fingerprint(), item);
            this.deleted = projection.deleted;
            this.totals = projection.totals;
            this.analytics = projection.analytics;
            this.balances = projection.balances;
            this.cards = projection.cards;
            this.adjusted = projection.adjusted;
            this.finance = projection.finance;
            this.plan = projection.plan;
            this.derived = projection.derived;
            this.financial = projection.financial;
            this.spending = projection.spending;
        }
    }

    private final List<Runnable> archiveWaiters = new ArrayList<>();

    private void completeArchiveWaiters() {
        var actions = new ArrayList<>(archiveWaiters);
        archiveWaiters.clear();
        for (var action : actions) if (!isDestroyed() && !isFinishing()) action.run();
    }

    void withFullArchive(Runnable action) {
        if (archiveReady || demo || store == null) {
            action.run();
            return;
        }
        archiveWaiters.add(action);
        if (!loadingArchive) loadFullInboxAsync(android.os.SystemClock.elapsedRealtime(), summaryReady);
    }

    DailyScreen dailyScreen() { return new DailyScreen(this, zone, month, messages, adjustments, daily); }

    // UI-only preview. Never feed uncommitted edits into balance or widget calculations.
    private final Map<String, String> pendingCategories = new HashMap<>();

    String displayedCategory(Ledger.Message message) {
        return pendingCategories.getOrDefault(message.fingerprint(), daily.category(message));
    }

    void saveTransactionCategory(Ledger.Message message, String chosen, Runnable returnToList,
                                 java.util.function.Consumer<Boolean> panel) {
        String key = message.fingerprint();
        if (busy || taskQueue.hasPendingUserTask() || demo || (!archiveReady && !summaryReady)
                || pendingCategories.containsKey(key)) {
            toast("Please wait for the current save to finish.");
            return;
        }
        pendingCategories.put(key, chosen);
        if (panel != null) panel.accept(false);
        else toast("Saving category...");
        // Serialize with inbox mutations. Read the latest journal when this edit reaches
        // the head of the queue so consecutive edits build on the preceding projection.
        runBackground(() -> {
            try {
                if (demo) return null;
                if (message.categoryOverride != null || Ledger.EXCLUDED.equals(chosen)) {
                    var changed = new ArrayList<>(ensureMessagesLoadedForPanel());
                    int index = 0;
                    while (index < changed.size() && !changed.get(index).fingerprint().equals(key)) index++;
                    if (index == changed.size()) return null;
                    changed.set(index, changed.get(index).withCategory(chosen.isEmpty() ? null : chosen));
                    var data = new InboxData(changed);
                    save(changed);
                    return new DailySaveResult(data, null, data.finance, null);
                }
                var next = store.putDailyOnly(d -> d.with("category:" + key, chosen));
                if (archiveReady) return new DailySaveResult(new InboxData(next), null, next, null);
                return new DailySaveResult(null, new HomeSummaryController().refresh(store, zone), next, null);
            } catch (Exception failure) {
                return null;
            }
        }, result -> {
            pendingCategories.remove(key);
            if (demo) return;
            if (result == null) {
                toast("Could not confirm the category change. Refresh and try again.");
                if (panel != null) panel.accept(true);
                return;
            }
            if (result.inbox() != null) setInbox(result.inbox());
            else applyHomeSummary(result.summary());
            if (returnToList != null && panel == null) returnToList.run();
            if (panel != null) {
                pendingUnderlyingRefresh = true;
                panel.accept(true);
            }
            else render();
            toast("Spending category saved.");
        });
    }

    void saveDaily(java.util.function.UnaryOperator<DailyLedger> update, Runnable done) {
        saveDailyInternal(update, done, false, null);
    }

    void saveDailyDeferred(java.util.function.UnaryOperator<DailyLedger> update, Runnable done) {
        saveDailyInternal(update, done, true, null);
    }

    private record DailySaveResult(InboxData inbox, HomeSummaryCodec.Summary summary, DailyLedger journal,
                                   DeductionsModel.Prepared deductions) {}

    void saveDailyInternal(java.util.function.UnaryOperator<DailyLedger> update, Runnable done,
                                   boolean deferRender, Ledger.Message editedMessage) {
        if (busy || taskQueue.hasPendingUserTask() || (!archiveReady && !summaryReady) || demo) {
            toast("Open your Workbench inbox before saving finance details.");
            return;
        }
        boolean full = archiveReady;
        var previousJournal = daily;
        var previousAdjustments = adjustments;
        var rowsSnapshot = messages;
        var balancesSnapshot = bankBalances;
        boolean autoEnabled = new NotificationPreferences(this).feature("auto_categorize", true);
        run(() -> {
            var nextDaily = store.putDailyOnly(update);
            if (ParsedSmsIndex.rulesVersion(previousJournal, previousAdjustments, autoEnabled)
                    == ParsedSmsIndex.rulesVersion(nextDaily, previousAdjustments, autoEnabled)) {
                DeductionsModel.Prepared dedPrep = null;
                if (full && JournalMutationCoordinator.dailySaveAffectsCommitments(previousJournal, nextDaily)) {
                    var commSnap = CommitmentsRepository.recomputeIncremental(
                        this, rowsSnapshot, nextDaily, previousAdjustments,
                        store.allPayeeRules(), balancesSnapshot, zone
                    );
                    if (commSnap != null) {
                        dedPrep = DeductionsScreenBinder.prepare(commSnap, rowsSnapshot, System.currentTimeMillis());
                    }
                    WidgetUpdater.update(this, WidgetType.PLAN_4X2);
                }
                return new DailySaveResult(null, null, nextDaily, dedPrep);
            }
            if (full) return new DailySaveResult(new InboxData(nextDaily), null, nextDaily, null);
            return new DailySaveResult(null, new HomeSummaryController().refresh(store, zone), nextDaily, null);
        }, result -> {
            if (result.inbox() != null) {
                archiveReady = true;
                setInbox(result.inbox());
            } else if (result.summary() != null) {
                applyHomeSummary(result.summary());
            } else {
                syncExternalDirtyDelta();
                daily = result.journal();
                var changedKeys = new HashSet<>(previousJournal.keys());
                changedKeys.addAll(daily.keys());
                boolean onlyLimits = changedKeys.stream().allMatch(key -> key.startsWith("plan:weekly:")
                    || key.startsWith("budget:") || previousJournal.get(key).equals(daily.get(key)));
                long revNow = WorkbenchStore.revision();
                LocalDate curDay = LocalDate.now(zone);
                if (result.deductions() != null) {
                    putPrepared(CACHE_DEDUCTIONS, null, revNow, scopeEpoch(CACHE_DEDUCTIONS, null),
                        demo, zone, curDay, result.deductions().computedAt(), result.deductions());
                } else {
                    preparedCache.removeIf(k -> CACHE_DEDUCTIONS.equals(k.screen()));
                }
                var prevToday = cachedPreparedValue(CACHE_TODAY, null, TodayScreenBinder.Prepared.class);
                if (onlyLimits && prevToday != null) {
                    var updatedToday = new TodayScreenBinder.Prepared(prevToday.messages(), daily, prevToday.adjustments(),
                        prevToday.spending(), prevToday.pace(), prevToday.needs(),
                        prevToday.nextBill(), prevToday.nextCardBill(), prevToday.nextBillReady(),
                        prevToday.hasHistoryBeforeToday(), prevToday.skippedPaise(), prevToday.computedAt());
                    putPrepared(CACHE_TODAY, null, revNow, scopeEpoch(CACHE_TODAY, null),
                        demo, zone, curDay, updatedToday.computedAt(), updatedToday);
                } else {
                    preparedCache.removeIf(k -> CACHE_TODAY.equals(k.screen()));
                }
            }
            done.run();
            if (deferRender) {
                pendingUnderlyingRefresh = true;
            } else {
                render();
            }
        });
    }

    void flushPendingRefresh() {
        if (pendingUnderlyingRefresh && !isDestroyed()) {
            pendingUnderlyingRefresh = false;
            render();
        }
    }

    <T> void runOffMain(Task<T> task, java.util.function.Consumer<T> done) {
        runBackground(task, done);
    }

    List<Ledger.Message> ensureMessagesLoadedForPanel() throws Exception {
        if (archiveReady || demo) return messages;
        if (store == null) store = new WorkbenchStore(this);
        var data = store.read();
        var inboxData = new InboxData(data);
        runOnUiThread(() -> {
            if (!isDestroyed() && !archiveReady) {
                setInbox(inboxData);
                archiveReady = true;
            }
        });
        return inboxData.items;
    }

    // Indexed panel rows are decoded copies. Archive edits need the original object.
    void resolvePanelMessage(Ledger.Message item, java.util.function.Consumer<Ledger.Message> done) {
        runOffMain(() -> ensureMessagesLoadedForPanel().stream()
            .filter(m -> m.fingerprint().equals(item.fingerprint())).findFirst().orElse(null), resolved -> {
                if (resolved == null) toast("This message changed. Reopen it to edit.");
                else done.accept(resolved);
            });
    }

    <T> void readCategory(Task<T> read, java.util.function.Consumer<T> done) {
        long epoch = PreparedCache.clearEpoch();
        categoryReader.execute(() -> {
            T result;
            try {
                result = read.run();
            } catch (Exception failure) {
                SafeLog.failure("Category-read", failure);
                result = null;
            }
            T value = result;
            runOnUiThread(() -> {
                if (!isDestroyed() && !isFinishing() && epoch == PreparedCache.clearEpoch() && isUiUnlocked()) done.accept(value);
            });
        });
    }

    Task<List<WorkbenchStore.CategoryExpense>> categoryReaderFor(String category, YearMonth target) {
        var snapshot = cachedSpendingLedger;
        var source = demo ? null : store;
        var journal = daily;
        var adjusted = adjustments;
        var rows = messages;
        var z = zone;
        boolean full = archiveReady || demo;
        return () -> {
            long now = System.currentTimeMillis();
            long start = target.atDay(1).atStartOfDay(z).toInstant().toEpochMilli();
            long end = target.plusMonths(1).atDay(1).atStartOfDay(z).toInstant().toEpochMilli();
            var ledger = snapshot;
            if (!full && source != null) {
                if (source.hasFreshTransactionIndex(journal, adjusted)) {
                    var indexed = source.categoryExpenses(category, start, end, now, z);
                    if (indexed != null) return indexed;
                }
                // Use the prepared ledger directly, without posting a full InboxData to the UI.
                var state = source.readFinanceState().data();
                ledger = SpendingLedger.build(state.inbox().messages(), state.daily(), state.adjustments(),
                    source.allPayeeRules(), null, null, true, z, now);
            } else if (ledger == null || ledger.allRows().isEmpty()) {
                ledger = SpendingLedger.build(rows, journal, adjusted, null, null, null, true, z, now);
            }
            var result = new ArrayList<WorkbenchStore.CategoryExpense>();
            for (var item : ledger.messagesInMonth(target, z)) {
                var row = ledger.rowFor(item.fingerprint());
                Long amount = row.categoryPaise().get(category);
                if (amount == null || amount <= 0 || !row.countsAsSpend(now)) continue;
                if (row.merchantDisplay() != null && !row.merchantDisplay().isEmpty()) item.cacheMerchant(row.merchantDisplay());
                result.add(new WorkbenchStore.CategoryExpense(item, amount));
            }
            return result;
        };
    }

    Set<String> usedRepaymentSms() {
        var ids = PeopleSplit.linkedCredits(messages);
        ids.addAll(adjustments.repayments());
        return ids;
    }

    private void applyHomeSummary(HomeSummaryCodec.Summary s) {
        syncExternalDirtyDelta();
        spendingByMonth = s.totals();
        analytics = s.analytics();
        bankBalances = s.balances();
        cardAccounts = s.cards();
        daily = s.daily();
        adjustments = s.adjusted();
        homePlan = s.plan();
        summaryMessageCount = s.messageCount();
        summaryAutoCount = s.autoCategorizedCount();
        summaryReady = true;
        balancesAndCardsReady = true;
        appliedInboxRevision = s.inboxRevision();
        if (s.messageCount() == 0) archiveReady = true;
        // Keep the first-frame snapshot current even when no full inbox is opened.
        saveHomeSnapshot();
    }

    private void saveHomeSummaryAsync(InboxData data) {
        if (demo || store == null) return;
        final long capturedRevision = WorkbenchStore.revision();
        final long capturedInboxRevision = WorkbenchStore.inboxRevision();
        maintenanceWorker.execute(() -> {
            if (capturedRevision != WorkbenchStore.revision() || capturedInboxRevision != WorkbenchStore.inboxRevision()) return;
            int autoCount = 0;
            for (var r : data.derived) {
                if (r.categorySource() != null && !AutoCategorizer.SOURCE_USER.equals(r.categorySource())
                        && !AutoCategorizer.SOURCE_RULE.equals(r.categorySource())) {
                    autoCount++;
                }
            }
            final int finalAuto = autoCount;
            var summary = store.computeHomeSummary(
                data.items.size(), finalAuto, data.finance, data.adjusted, zone,
                data.totals, data.analytics, data.balances, data.cards, data.plan
            );
            try {
                var actions = HomeActionSummary.compute(capturedRevision, data.financial, data.finance, data.adjusted, zone);
                store.saveHomeActions(actions);
                runOnUiThread(() -> {
                    if (!isDestroyed() && capturedRevision == WorkbenchStore.revision()) homeActions = actions;
                });
            } catch (Exception failure) { SafeLog.failure("MainActivity-site-5914", failure); }
            store.saveHomeSummary(summary);
        });
    }

    void setInbox(InboxData data) {
        if (data.items.isEmpty() || demo) {
            preparedCache.clear();
            invalidateForDelta(WorkbenchStore.DirtyDelta.GLOBAL);
        } else {
            syncExternalDirtyDelta();
        }
        appliedInboxRevision = WorkbenchStore.inboxRevision();
        messages = data.items;
        messagesById = data.byId;
        deletedMessages = data.deleted;
        spendingByMonth = data.totals;
        analytics = data.analytics;
        bankBalances = data.balances;
        cardAccounts = data.cards;
        adjustments = data.adjusted;
        daily = data.finance;
        homePlan = data.plan;
        derivedRows = data.derived;
        financialMessagesCache = data.financial;
        cachedSpendingLedger = data.spending;
        summaryMessageCount = data.items.size();
        summaryReady = true;
        balancesAndCardsReady = true;
        saveHomeSummaryAsync(data);
    }

    private final BackupCoordinator.Host backupHost = new BackupCoordinator.Host() {
        @Override public MainActivity activity() { return MainActivity.this; }
        @Override public WorkbenchStore store() { return store; }
        @Override public ZoneId zone() { return zone; }
        @Override public boolean isBusy() { return busy; }
        @Override public boolean isArchiveReady() { return archiveReady; }
        @Override public boolean isDemo() { return demo; }
        @Override public List<Ledger.Message> currentMessages() { return messages; }
        @Override public Set<String> deletedMessages() { return deletedMessages; }
        @Override public <T> void runTask(Task<T> task, java.util.function.Consumer<T> done) { run(task, done); }
        @Override public InboxData importStatementEntries(List<Ledger.Message> entries) throws Exception {
            return new InboxData(store.appendStatement(entries));
        }
        @Override public void onStatementImported(InboxData result) {
            setInbox(result); render(); toast("Statement imported.");
        }
        @Override public InboxData restoreBackupData(WorkbenchData backup) throws Exception {
            return new InboxData(store.restore(backup));
        }
        @Override public void onBackupRestored(InboxData result) {
            setInbox(result);
            demo = false;
            clearSelection();
            threadSender = null;
            filter = "All";
            query = "";
            visible = RECENT_MESSAGES;
            page = "Inbox";
            render();
            toast("Encrypted backup restored.");
        }
        @Override public InboxData mergeAndSaveArchive(Archive.State merged) throws Exception {
            var data = new InboxData(merged);
            save(merged);
            return data;
        }
        @Override public void onMessagesMerged(InboxData result, String success, String destination) {
            setInbox(result);
            demo = false;
            clearSelection();
            threadSender = null;
            inboxFilter = InboxFilter.DEFAULT;
            filter = "All";
            query = "";
            visible = RECENT_MESSAGES;
            page = destination;
            render();
            toast(success);
        }
        @Override public void render() { MainActivity.this.render(); }
        @Override public void toast(String message) { MainActivity.this.toast(message); }
        @Override public String money(BigDecimal amount) { return MainActivity.this.money(amount); }
    };

    void choose(int action, boolean create) {
        BackupCoordinator.chooseDocument(backupHost, action, create);
    }

    @Override protected void onActivityResult(int action, int result, Intent data) {
        super.onActivityResult(action, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        int flags = data.getFlags();
        whenUnlocked(() -> {
            if (action == FORECAST_MODEL) {
                installForecastModel(() -> getContentResolver().openInputStream(uri));
                return;
            }
            BackupCoordinator.handleActivityResult(backupHost, action, uri, flags);
        });
    }

    private void ingest(Task<List<Ledger.Message>> reader) {
        ingest(reader, "Messages loaded.", "No supported SMS messages found.", "Inbox");
    }

    private void ingest(Task<List<Ledger.Message>> reader, String success, String empty, String destination) {
        BackupCoordinator.ingest(backupHost, reader, success, empty, destination);
    }

    private void ingestArchive(Task<Archive.State> reader, String success, String empty, String destination) {
        BackupCoordinator.ingestArchive(backupHost, reader, success, empty, destination);
    }

    private void star(Ledger.Message item) {
        if (busy) return;
        if (demo) { item.starred = !item.starred; render(); return; }
        var updated = new ArrayList<>(messages);
        int index = updated.indexOf(item);
        if (index < 0) return;
        updated.set(index, new Ledger.Message(item.sender, item.body, item.date, item.type, !item.starred, item.categoryOverride, item.split, item.people));
        run(() -> { save(updated); return updated; }, result -> {
            messages = result;
            messagesById.put(item.fingerprint(), result.get(index));
            render();
        });
    }

    void save(List<Ledger.Message> data) throws Exception {
        save(new Archive.State(data, deletedMessages));
    }

    void save(Archive.State data) throws Exception {
        store.putInbox(data);
    }

    void openDemo() {
        if (busy || !archiveReady || !messages.isEmpty()) return;
        demo = true;
        long now = System.currentTimeMillis();
        messages = new ArrayList<>(java.util.Arrays.asList(
            new Ledger.Message("BANK", "Rs. 485.50 debited from a/c XX10 via UPI to SWIGGY.", now, 1, false),
            new Ledger.Message("BANK", "INR 1200.00 spent on card XX10 at AMAZON.", now, 1, false),
            new Ledger.Message("BANK", "INR 950 paid via UPI to TANGEDCO.", now, 1, false),
            new Ledger.Message("BANK", "Your account has been credited with INR 3200.", now, 1, false),
            new Ledger.Message("BANK", "Card statement generated. Total amount due INR 2,400. Minimum amount due INR 250.", now, 1, false),
            new Ledger.Message("CLINIC", "Appointment confirmed for Monday at 10 AM.", now, 1, false),
            new Ledger.Message("SHOP", "Weekend offer: 15% discount with your coupon.", now, 1, false),
            new Ledger.Message("LOGIN", "OTP: 135790 for your login.", now, 1, false),
            new Ledger.Message("Anu", "See you at the café.", now, 1, true)
        ));
        for (int offset = 1; offset <= 5; offset++) {
            long date = LocalDate.now(zone).minusMonths(offset).atStartOfDay(zone).toInstant().toEpochMilli();
            int value = 600 + (offset * 731) % 2100;
            messages.add(new Ledger.Message("BANK", "INR " + value + " spent on card at AMAZON.", date, 1, false));
        }
        setInbox(new InboxData(messages));
        filter = "All";
        query = "";
        page = "Inbox";
        month = YearMonth.now(zone);
        activityMonth = month;
        render();
    }

    void exitDemo() {
        if (busy) return;
        setInbox(new InboxData(Collections.emptyList()));
        clearSelection();
        threadSender = null;
        inboxFilter = InboxFilter.DEFAULT;
        demo = false;
        render();
    }

    private void updateBusyBar() {
        if (busyBar == null || busyStatus == null) return;
        boolean activityTab = "Inbox".equals(page) || "Daily".equals(page) || "Offers".equals(page);
        boolean show = busy && (!"Loading Inbox...".equals(busyLabel) || activityTab);
        busyBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) busyStatus.setText(busyLabel);
    }

    interface Task<T> { T run() throws Exception; }
    private final TaskQueueRunner taskQueue = new TaskQueueRunner(new TaskQueueRunner.Host() {
        @Override public boolean isDestroyed() { return MainActivity.this.isDestroyed(); }
        @Override public void executeBackground(Runnable action) { worker.execute(action); }
        @Override public void runOnUi(Runnable action) { runOnUiThread(action); }
        @Override public void onBusyChanged(boolean active, String label) {
            busy = active;
            if (active) busyLabel = label;
            updateBusyBar();
        }
        @Override public void onTaskFailed(boolean userInitiated, Exception error) {
            loadingArchive = false;
            archiveWaiters.clear();
            freshnessState = "failed";
            updateBusyBar();
            render();
            if (userInitiated) {
                String detail = error instanceof javax.crypto.AEADBadTagException
                    ? "Wrong passphrase or damaged backup."
                    : error instanceof IOException ? error.getMessage() : "Check the file format or connection and retry.";
                PrivacyDialog.builder(MainActivity.this).setTitle(R.string.ui_title_could_not_complete_the_operation_3673c7)
                    .setMessage(detail).setPositiveButton(R.string.ui_button_close_7d9eb7, null).show();
            }
        }
    });

    <T> void run(Task<T> task, java.util.function.Consumer<T> done) {
        run("Working...", task, done);
    }

    <T> void run(String label, Task<T> task, java.util.function.Consumer<T> done) {
        enqueueTask(label, true, task, done);
    }

    private <T> void runBackground(Task<T> task, java.util.function.Consumer<T> done) {
        enqueueTask("", false, task, done);
    }

    private <T> void enqueueTask(String label, boolean userInitiated, Task<T> task, java.util.function.Consumer<T> done) {
        taskQueue.enqueue(label, userInitiated, task::run, done);
    }

    private void drainTaskQueue() {
        taskQueue.drain();
    }

    @Override protected void onDestroy() {
        taskQueue.clear();
        executors.shutdownAll();
        smsExecutor.shutdownNow();
        super.onDestroy();
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    TextView text(LinearLayout container, CharSequence value, int size, int color, boolean bold) {
        var view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, dp(5), 0, dp(5));
        container.addView(view);
        return view;
    }

    int dim(int resId) {
        return getResources().getDimensionPixelSize(resId);
    }

    LinearLayout card(LinearLayout container, int color) {
        var card = column();
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.setMargins(0, dim(R.dimen.card_gap) * 2 / 3, 0, dim(R.dimen.card_gap) / 3);
        int pad = dim(R.dimen.card_padding);
        card.setPadding(pad, dp(12), pad, dp(12));
        card.setBackground(color == SURFACE ? outlinedSurface() : shape(color, ThemeTokens.CARD_RADIUS));
        container.addView(card, layout);
        return card;
    }

    GradientDrawable outlinedSurface() {
        var surface = shape(SURFACE, ThemeTokens.CARD_RADIUS);
        surface.setStroke(dp(1), OUTLINE);
        return surface;
    }

    GradientDrawable shape(int color, int radius) {
        var surface = new GradientDrawable();
        surface.setColor(color);
        surface.setCornerRadius(dp(radius));
        return surface;
    }

    RippleDrawable touchShape(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf((PINE & 0x00FFFFFF) | 0x24000000), shape(color, radius), null);
    }

    Button button(LinearLayout container, String label, Runnable click) {
        return control(container, label, false, "normal", click);
    }

    Button control(LinearLayout container, String label, boolean selected, String style, Runnable click) {
        var button = new Button(this);
        button.setText(label);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinimumWidth(0);
        button.setMinWidth(style.equals("month") ? dp(48) : 0);
        button.setPadding(dp(12), dp(4), dp(12), dp(4));
        button.setStateListAnimator(null);
        styleControl(button, selected, style);
        int width = style.equals("chip") || style.equals("month") ? -2 : -1;
        var spacing = new LinearLayout.LayoutParams(width, -2);
        if (style.equals("chip")) spacing.setMargins(0, dp(8), dp(6), dp(2));
        else if (!style.equals("month")) spacing.topMargin = dp(5);
        container.addView(button, spacing);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    void styleControl(Button button, boolean selected, String style) {
        int background = selected ? theme.accentSurface() : theme.chip();
        int foreground = selected ? theme.textOnAccent() : theme.ink();
        if (style.equals("mint")) { background = MINT; foreground = MINT_INK; }
        if (style.equals("month")) { background = theme.surfaceRaised(); foreground = theme.ink(); }
        if (style.equals("nav")) { background = selected ? MINT : SURFACE; foreground = MINT_INK; }
        button.setBackground(touchShape(background, style.equals("chip") ? ThemeTokens.CHIP_RADIUS : 16));
        button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
            new int[]{MUTED, foreground}));
    }

    EditText secret(String hint) {
        var input = new EditText(this);
        input.setHint(hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return input;
    }

    void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
