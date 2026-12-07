package app.smsworkbench;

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
import android.util.Xml;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.*;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.math.BigDecimal;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

public final class MainActivity extends GateActivity {
    static final String TAB_EXTRA = "app.smsworkbench.tab";
    static final String[] TABS = {"Today", "Activity", "Plan", "Insights"};
    static final int[] TAB_ICONS = {R.drawable.nav_today, R.drawable.nav_activity, R.drawable.nav_plan, R.drawable.nav_spending};
    private static final DateTimeFormatter TRANSACTION_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm");
    private static final DateTimeFormatter MESSAGE_DATE = DateTimeFormatter.ofPattern("dd MMM");
    private static final DateTimeFormatter MONTH_TITLE = DateTimeFormatter.ofPattern("MMMM yyyy");
    private static final DateTimeFormatter MONTH_SHORT = DateTimeFormatter.ofPattern("MMM");
    private static final int FORECAST_MODEL = 22;
    private static final int STATEMENT_CSV = 21;
    private static final int IMPORT = 10;
    private static final int BACKUP = 11;
    private static final int RESTORE = 12;
    private static final int PHONE_SMS = 13;
    private static final int ALERT_SMS = 14;
    private static final int ALERT_NOTIFICATIONS = 15;
    private static final int PHONE_CONTACTS = 16;
    private static final int OTP_SMS = 17;
    private static final int OTP_NOTIFICATIONS = 18;
    private static final int BACKUP_FOLDER = 19;
    private int PAPER;
    private int OUTLINE;
    private int INK;
    private int MUTED;
    private int DEEP;
    private int PINE;
    private int PALE;
    private int MINT;
    private int MINT_INK;
    private int ON_DEEP;
    private static final int CHART_MUTED = 0xFF7FAF9C;
    private int EXPENSE_BAR;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService tabWorker = Executors.newFixedThreadPool(2);
    private final ExecutorService homeCardWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService warmWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService maintenanceWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService smsExecutor = Executors.newSingleThreadExecutor();
    private final ZoneId zone = ZoneId.systemDefault();
    List<Ledger.Message> messages = new ArrayList<>();
    private Map<YearMonth, Map<String, BigDecimal>> spendingByMonth = Collections.emptyMap();
    private List<CardAccounts.Account> cardAccounts = Collections.emptyList();
    private List<BankBalances.History> bankBalances = Collections.emptyList();
    private Map<YearMonth, MonthAnalytics> analytics = Collections.emptyMap();
    private WorkbenchStore store;
    FinanceAdjustments adjustments = FinanceAdjustments.EMPTY;
    private InboxRules rules;
    DailyLedger daily = DailyLedger.EMPTY;
    private int SURFACE;
    private boolean reloadAfterTrips;
    private long beforeTrips;
    private long inboxBeforeTrips;
    private String threadSender;
    private String phoneRegion;
    private boolean grouped;
    private boolean selecting;
    private final Set<String> selectedMessages = new HashSet<>();
    private Set<String> deletedMessages = Collections.emptySet();
    private InboxFilter inboxFilter = InboxFilter.DEFAULT;
    private InboxFilter parentInboxFilter = InboxFilter.DEFAULT;
    private String parentSearch = "";
    private String parentCategory = "All";
    private TextView selectionCount;
    private Button deleteSelected;
    private Button copySelected;
    private Button selectShown;
    private List<Ledger.Message> shownMessages = Collections.emptyList();
    private ContactNames contactNames;
    private boolean loadingContacts;
    private LinearLayout root;
    private LinearLayout content;
    private ScrollView currentScroll;
    private LinearLayout shellHeader;
    private LinearLayout shellUndoSlot;
    private LinearLayout shellNavigation;
    private View shellNavDivider;
    private final Map<String, Integer> tabScrollY = new HashMap<>();
    private final List<NavTabItem> navTabItems = new ArrayList<>();
    private String renderedDestination;
    private String page = "";
    private String homePageName() { return "Today"; }
    private String filter = "All";
    private String query = "";
    private YearMonth month = YearMonth.now();
    private static final int RECENT_MESSAGES = 5;
    private static final int OLDER_PAGE = 35;
    private static final int PAGE_SIZE = 40;
    private int visible = RECENT_MESSAGES;
    private final List<Ledger.Message> pagedMessages = new ArrayList<>();
    private int pagedOffset;
    private boolean pagedHasMore;
    private boolean loadingPage;
    private LinearLayout inboxRows;
    private TextView inboxCount;
    private boolean watchingSms;
    private boolean inboxForeground;
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refreshRecent = this::refreshRecentSms;
    private final android.database.ContentObserver smsChanges = new android.database.ContentObserver(mainHandler) {
        @Override public void onChange(boolean selfChange) { scheduleRecentSms(); }
    };
    private boolean busy;
    private String busyLabel = "Working...";
    private LinearLayout busyBar;
    private TextView busyStatus;
    private String freshnessState = "updating";
    private long lastLoadedAt;
    private boolean importingSms;
    private int importProcessed;
    private int importTotal;
    private volatile boolean importPaused;
    private boolean demo;
    private boolean archiveReady;
    private boolean summaryReady;
    private volatile boolean balancesAndCardsReady;
    private long appliedInboxRevision = -1;
    private boolean loadingArchive;
    private HomeActionSummary homeActions = HomeActionSummary.EMPTY;
    private int summaryMessageCount;
    private int summaryAutoCount;
    private long firstFrameMs = -1;
    private boolean homeVisibleLogged;
    private boolean pendingUnderlyingRefresh;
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
            PlanScreenBinder.Prepared planPrep = PlanScreenBinder.prepare(
                inboxData.financial, inboxData.finance, inboxData.adjusted, rules, inboxData.balances, inboxData.spending, activeMonth, z, now);
            ActivityScreenBinder.Prepared actPrep = ActivityScreenBinder.prepare(
                inboxData.financial, inboxData.finance, inboxData.adjusted, rules, inboxData.spending, z, now);
            InsightsScreenBinder.Prepared insPrep = InsightsScreenBinder.prepare(
                activeMonth, inboxData.totals, inboxData.spending, inboxData.financial, inboxData.derived,
                inboxData.finance, inboxData.adjusted, rules, WaitListStore.skippedTotalPaise(this), z, now);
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
            for (var m : messages) {
                if (fp.equals(m.fingerprint())) {
                    whenUnlocked(() -> showMessage(m));
                    break;
                }
            }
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
            for(var message:messages) if(message.fingerprint().equals(path.get(1))){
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
                    month = YearMonth.from(expandedSpendingDay);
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
            month = YearMonth.from(expandedSpendingDay);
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
            month = YearMonth.from(expandedSpendingDay);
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

    private boolean offersPage() { return "Offers".equals(page); }

    private boolean messagePage() { return offersPage() || "Inbox".equals(page); }

    private ThemeTokens theme;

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

    private void render() {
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
            : ("Spending".equals(page) || "Insights".equals(page) || "Daily".equals(page) || "Activity".equals(page)) ? month.toString() : "");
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

    private List<Ledger.Message> financialInput(List<Ledger.Message> fallback) {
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
            var rangeMsgs = activeStore.readFinancialMessagesInRange(padStart, padEnd);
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
        YearMonth targetMonth = month;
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
        knownMonths.add(targetMonth);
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

    private void editWeeklyAllowance() {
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
                if (busy || taskQueue.stream().anyMatch(QueuedTask::userInitiated)) {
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
        text(tools,"Review Small Purchases, Autopays And Savings Goals",14,MUTED,false);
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
                    if (inboxRows != null) showRows(inboxRows);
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

    private void inboxActions(View anchor) {
        var menu = new PopupMenu(this, anchor);
        if (threadSender != null) menu.getMenu().add("Workbench sender options")
            .setOnMenuItemClickListener(item -> { senderOptions(threadSender); return true; });
        menu.getMenu().add(smsActionLabel())
            .setOnMenuItemClickListener(item -> { connectSms(); return true; });
        if (!BuildConfig.FINANCE_ONLY && !canReadContacts()) menu.getMenu().add("Show contact names")
            .setOnMenuItemClickListener(item -> { connectContacts(); return true; });
        menu.getMenu().add("Import SMS XML")
            .setOnMenuItemClickListener(item -> { choose(IMPORT, false); return true; });
        if (demo) menu.getMenu().add("Exit sample inbox")
            .setOnMenuItemClickListener(item -> { exitDemo(); return true; });
        menu.show();
    }

    private ImageButton inboxIcon(LinearLayout host, int drawable, String label, boolean selected, Runnable action) {
        var icon = new ImageButton(this);
        icon.setImageResource(drawable);
        icon.setColorFilter(selected ? PINE : INK);
        icon.setBackground(touchShape(selected ? PALE : SURFACE, 12));
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setContentDescription(label);
        icon.setTooltipText(label);
        icon.setSelected(selected);
        icon.setOnClickListener(view -> action.run());
        var placed = new LinearLayout.LayoutParams(dp(48), dp(48));
        placed.setMarginStart(dp(2));
        host.addView(icon, placed);
        return icon;
    }

    private void inbox() {
        if (!archiveReady && pagedMessages.isEmpty()) {
            var loading = card(content, SURFACE);
            text(loading, "Opening your inbox…", 16, MUTED, false);
            return;
        }
        if ((archiveReady ? messages : pagedMessages).isEmpty()) {
            var welcome = card(content, DEEP);
            text(welcome, BuildConfig.FINANCE_ONLY ? "Import bank alerts" : "Organize your texts", 24, Color.WHITE, true);
            text(welcome, BuildConfig.FINANCE_ONLY ? "Import supported bank alerts for spending and balances." :
                "Import messages from your phone to sort, search and track them on this device.", 15, ON_DEEP, false);
            control(welcome, smsActionLabel(), true, "mint", this::connectSms);
            var shortcuts = new LinearLayout(this);
            content.addView(shortcuts);
            inboxIcon(shortcuts, R.drawable.nav_backup, "Import SMS XML", false, () -> choose(IMPORT, false));
            if (!BuildConfig.FINANCE_ONLY) inboxIcon(shortcuts, R.drawable.nav_spending, "Try sample data", false, this::openDemo);
            if (!BuildConfig.FINANCE_ONLY) inboxIcon(shortcuts, R.drawable.trip_edit, "New SMS", false, () -> composeSms(""));
            return;
        }
        var toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(toolbar);
        if (threadSender != null) {
            inboxIcon(toolbar, R.drawable.trip_back, "Back to inbox", false, this::closeConversation);
            var name = text(toolbar, senderName(threadSender), 17, INK, true);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (android.telephony.PhoneNumberUtils.isGlobalPhoneNumber(threadSender)) {
                inboxIcon(toolbar, R.drawable.trip_edit, "Reply in SMS app", false, () -> composeSms(threadSender));
            }
        } else {
            if (offersPage()) text(toolbar, "Promotions and offers", 15, INK, true);
            else inboxCount = text(toolbar, inboxCountText(), 13, MUTED, false);
            if (inboxCount != null) inboxCount.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (!offersPage()) inboxIcon(toolbar, grouped ? R.drawable.inbox_list : R.drawable.trip_people,
                grouped ? "Show messages" : "Show conversations", grouped, () -> changeInboxView(!grouped));
            if (!BuildConfig.FINANCE_ONLY && !offersPage()) inboxIcon(toolbar, R.drawable.trip_edit, "New SMS", false, () -> composeSms(""));
        }
        if (!selecting) {
            int filters = inboxFilter.activeCount();
            inboxIcon(toolbar, R.drawable.inbox_filter, filters == 0 ? "Advanced filters" : "Filters (" + filters + ")",
                filters > 0, this::showInboxFilters);
            if (offersPage() || !grouped || threadSender != null)
                inboxIcon(toolbar, R.drawable.inbox_select, "Select messages", false, () -> { selecting = true; render(); });
        }

        if (selecting) {
            var selection = card(content, SURFACE);
            selectionCount = text(selection, "", 17, INK, true);
            selectionCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            var actions = new LinearLayout(this);
            selection.addView(actions);
            selectShown = splitControl(actions, "Select shown", false, this::toggleShownSelection);
            splitControl(actions, "Cancel", false, () -> { clearSelection(); render(); });
            var selectedActions = new LinearLayout(this);
            selection.addView(selectedActions);
            copySelected = splitControl(selectedActions, "Copy selected", true, this::copySelectedMessages);
            deleteSelected = splitControl(selectedActions, "Delete selected", false, this::confirmDelete);
        }

        var searchRow = new LinearLayout(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setBackground(outlinedSurface());
        content.addView(searchRow);
        var search = new EditText(this);
        search.setSingleLine();
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setHint(offersPage() ? "Search offers" : "Search inbox");
        search.setText(query);
        search.setTextSize(15);
        search.setTextColor(INK);
        search.setHintTextColor(MUTED);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setPadding(dp(14), 0, dp(10), 0);
        search.setMinHeight(dp(48));
        searchRow.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        var clear = control(searchRow, "×", false, "chip", () -> search.setText(""));
        clear.setContentDescription("Clear search");
        clear.setTextSize(24);
        clear.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        clear.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);

        var chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setFillViewport(false);
        content.addView(chipScroll);
        var chips = new LinearLayout(this);
        chipScroll.addView(chips);
        var options = new ArrayList<>(Arrays.asList("All", "Unread", "Starred", "Filtered senders"));
        if (!offersPage()) {
            for (String label : Ledger.LABELS) if (!"Promotions".equals(label)) options.add(label);
        }
        var rows = column();
        var buttons = new ArrayList<Button>();
        for (String option : options) {
            var chip = control(chips, option, filter.equals(option), "chip", () -> {
                filter = option;
                selectedMessages.clear();
                visible = RECENT_MESSAGES;
                for (Button entry : buttons) {
                    boolean selected = entry.getText().toString().equals(option);
                    styleControl(entry, selected, "chip");
                    entry.setSelected(selected);
                }
                showRows(rows);
            });
            chip.setSelected(filter.equals(option));
            buttons.add(chip);
        }
        chipScroll.post(() -> {
            int selectedIndex = options.indexOf(filter);
            if (selectedIndex < 0) return;
            var selected = buttons.get(selectedIndex);
            if (selected.getRight() > chipScroll.getWidth()) chipScroll.scrollTo(selected.getLeft(), 0);
        });
        content.addView(rows);
        inboxRows = rows;
        Runnable refreshResults = () -> {
            if (rows.isAttachedToWindow()) showRows(rows);
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString();
                selectedMessages.clear();
                updateSelectionControls();
                visible = RECENT_MESSAGES;
                clear.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
                rows.removeCallbacks(refreshResults);
                rows.postDelayed(refreshResults, 120);
            }
            @Override public void afterTextChanged(Editable editable) {}
        });
        showRows(rows);
    }

    private void showRows(LinearLayout rows) {
        rows.removeAllViews();
        String term = query.trim().toLowerCase(Locale.ROOT);
        var matching = new ArrayList<Ledger.Message>();
        String thread = threadSender == null ? null : conversationKey(threadSender);
        Map<String, String> senderKeys = thread == null ? Collections.emptyMap() : new HashMap<>();
        boolean conversations = !offersPage() && grouped && thread == null;
        boolean labelFilter = Arrays.asList(Ledger.LABELS).contains(filter);
        var hiddenSenders = new HashMap<String, Boolean>();
        var source = archiveReady ? messages : pagedMessages;
        for (var item : source) {
            if (thread == null && offersPage() != "Promotions".equals(Ledger.label(item))) continue;
            if (thread != null && !thread.equals(senderKeys.computeIfAbsent(item.sender, this::conversationKey))) continue;
            if (!inboxFilter.matches(item, zone, inboxFilter.sender().isEmpty() ? "" : sender(item))) continue;
            if (!term.isEmpty() && !item.sender.toLowerCase(Locale.ROOT).contains(term)
                    && !item.body.toLowerCase(Locale.ROOT).contains(term)
                    && !sender(item).toLowerCase(Locale.ROOT).contains(term)) continue;
            if (thread == null && hiddenSenders.computeIfAbsent(item.sender,
                    sender -> rules.on("hide", InboxRules.senderId(sender))) != "Filtered senders".equals(filter)) continue;
            if ("Unread".equals(filter) && !rules.unread(item)) continue;
            if ("Starred".equals(filter) && !item.starred) continue;
            if (labelFilter && !filter.equals(Ledger.label(item))) continue;
            matching.add(item);
            if (!conversations && matching.size() > visible) break;
        }
        if (conversations) {
            showConversations(rows, matching);
            return;
        }
        if (threadSender == null && term.isEmpty() && "All".equals(filter) && inboxFilter.activeCount() == 0) {
            rowsHeading(rows, offersPage() ? "Recent offers" : "Recent messages");
        }
        shownMessages = matching.subList(0, Math.min(visible, matching.size()));
        updateSelectionControls();
        LocalDate previous = null;
        for (var item : shownMessages) {
            String label = Ledger.label(item);
            LocalDate day = Instant.ofEpochMilli(item.date).atZone(zone).toLocalDate();
            if (!day.equals(previous)) {
                LocalDate today = LocalDate.now(zone);
                var divider = text(rows, day.equals(today) ? "Today" : day.equals(today.minusDays(1)) ? "Yesterday"
                    : day.format(DateTimeFormatter.ofPattern("d MMM yyyy")), 13, MUTED, true);
                divider.setPadding(dp(4), dp(12), 0, 0);
                previous = day;
            }
            String key = selecting ? CategoryReview.fingerprint(item) : null;
            boolean checked = selecting && selectedMessages.contains(key);
            LinearLayout entry = card(rows, checked ? MINT : threadSender != null && item.type == 2 ? PALE : SURFACE);
            entry.setSelected(checked);
            var heading = new LinearLayout(this);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            entry.addView(heading);
            if (selecting) {
                var check = new CheckBox(this);
                check.setChecked(checked);
                check.setContentDescription("Select message from " + sender(item));
                check.setButtonTintList(ColorStateList.valueOf(PINE));
                heading.addView(check, new LinearLayout.LayoutParams(dp(48), dp(48)));
                check.setOnClickListener(view -> toggleMessageSelection(item));
            }
            String displayName = threadSender != null && item.type == 2 ? "You" : sender(item);
            int initial = displayName.codePointAt(0);
            var avatar = text(heading, new String(Character.toChars(Character.toUpperCase(initial))), 15, PINE, true);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(shape(PALE, 15));
            var avatarSize = new LinearLayout.LayoutParams(dp(34), dp(34));
            avatarSize.rightMargin = dp(10);
            avatar.setLayoutParams(avatarSize);
            avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            TextView name = text(heading, (item.starred ? "★  " : "") + displayName, 17, INK, true);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            name.setSingleLine();
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (!selecting && !item.sender.isEmpty() && threadSender == null) {
                name.setMinHeight(dp(48));
                name.setGravity(Gravity.CENTER_VERTICAL);
                name.setOnClickListener(view -> openConversation(item.sender));
                name.setContentDescription(sender(item) + ", open conversation");
            }
            text(heading, MESSAGE_DATE.format(Instant.ofEpochMilli(item.date).atZone(zone)), 12, MUTED, false);
            var preview = text(entry, item.body, 15, INK, false);
            preview.setMaxLines(threadSender == null ? 2 : 5);
            preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            var transaction = item.transaction();
            CharSequence tagText = transaction != null ? android.text.TextUtils.concat(transaction.kind.label + " · ", AmountStyle.amount(this, transaction.kind, money(transaction.amount)))
                : item.type == 2 ? label + " · Sent" : label;
            var footer = new LinearLayout(this);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            entry.addView(footer);
            var tag = text(footer, tagText, 12, MINT_INK, true);
            tag.setPadding(dp(9), dp(5), dp(9), dp(5));
            tag.setBackground(shape(PALE, 15));
            var tagSize = new LinearLayout.LayoutParams(-2, -2);
            tagSize.setMargins(0, dp(4), dp(8), 0);
            tag.setLayoutParams(tagSize);
            if (!selecting && item.type == 1 && "OTP".equals(label)) {
                control(footer, "Copy OTP", false, "chip", () -> copyOtpFromMessage(item.body));
            }
            if (!selecting) numberChips(entry, item, 3);
            entry.setOnClickListener(view -> {
                if (selecting) toggleMessageSelection(item);
                else showMessage(item);
            });
            entry.setOnLongClickListener(view -> {
                if (selecting) toggleMessageSelection(item);
                else {
                    selecting = true;
                    selectedMessages.add(CategoryReview.fingerprint(item));
                    renderedDestination = null;
                    render();
                }
                return true;
            });
            preview.setOnLongClickListener(view -> entry.performLongClick());
            name.setOnLongClickListener(view -> entry.performLongClick());
        }
        if (matching.size() > visible) {
            button(rows, "Load older messages", () -> {
                visible += OLDER_PAGE;
                if (!archiveReady && visible > pagedMessages.size() && pagedHasMore) loadInboxPage(false);
                else showRows(rows);
            });
        } else if (!archiveReady && pagedHasMore) {
            button(rows, "Load older messages", () -> {
                visible += OLDER_PAGE;
                loadInboxPage(false);
            });
        }
        if (matching.isEmpty()) emptyResults(rows, "No matching messages");
    }

    private Button splitControl(LinearLayout row, String label, boolean active, Runnable action) {
        var button = control(row, label, active, "chip", action);
        var size = (LinearLayout.LayoutParams) button.getLayoutParams();
        size.width = 0;
        size.weight = 1;
        button.setLayoutParams(size);
        return button;
    }

    private void rowsHeading(LinearLayout rows, String title) {
        var heading = text(rows, title, 16, INK, true);
        heading.setPadding(dp(4), dp(12), 0, 0);
    }

    private void emptyResults(LinearLayout rows, String title) {
        var empty = card(rows, SURFACE);
        text(empty, title, 17, INK, true);
        text(empty, "Try a different search or filter.", 14, MUTED, false);
    }

    private void showInboxFilters() {
        var fields = column();
        fields.setPadding(dp(20), dp(4), dp(20), dp(12));
        var scroll = new ScrollView(this);
        scroll.addView(fields);
        var directionLabel = text(fields, "Direction", 14, INK, true);
        var direction = new Spinner(this, Spinner.MODE_DROPDOWN);
        direction.setId(View.generateViewId());
        directionLabel.setLabelFor(direction.getId());
        var choices = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
            new String[]{"All messages", "Received", "Sent"});
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        direction.setAdapter(choices);
        direction.setMinimumHeight(dp(48));
        fields.addView(direction, new LinearLayout.LayoutParams(-1, dp(48)));
        direction.setSelection(inboxFilter.direction().ordinal());

        var contact = new EditText(this);
        contact.setHint(R.string.ui_text_sender_name_or_number_755e67);
        contact.setSingleLine();
        contact.setInputType(InputType.TYPE_CLASS_TEXT);
        contact.setText(inboxFilter.sender());
        fields.addView(contact, new LinearLayout.LayoutParams(-1, -2));

        var date = new FilterDates(inboxFilter.from(), inboxFilter.through());
        text(fields, "Date range", 14, INK, true);
        var buttons = new LinearLayout(this);
        fields.addView(buttons);
        var from = splitControl(buttons, dateTitle("Start date", date.from), date.from != null, () -> {});
        var through = splitControl(buttons, dateTitle("End date", date.through), date.through != null, () -> {});
        from.setOnClickListener(view -> chooseFilterDate(date.from, value -> {
            date.from = value;
            from.setText(dateTitle("Start date", value));
            styleControl(from, true, "chip");
        }));
        through.setOnClickListener(view -> chooseFilterDate(date.through, value -> {
            date.through = value;
            through.setText(dateTitle("End date", value));
            styleControl(through, true, "chip");
        }));
        control(fields, "Clear dates", false, "chip", () -> {
            date.from = null;
            date.through = null;
            from.setText(R.string.ui_text_start_date_816969);
            through.setText(R.string.ui_text_end_date_14303a);
            styleControl(from, false, "chip");
            styleControl(through, false, "chip");
        });
        var dateError = text(fields, "End date must be on or after the start date.", 13, EXPENSE_BAR, true);
        dateError.setVisibility(View.GONE);
        dateError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        var numbers = new CheckBox(this);
        numbers.setText(R.string.ui_text_contains_a_copyable_number_33e7c6);
        numbers.setChecked(inboxFilter.hasNumber());
        numbers.setMinimumHeight(dp(48));
        fields.addView(numbers);
        fields.setFocusableInTouchMode(true);

        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_advanced_filters_0ac0c7).setView(scroll)
            .setNeutralButton(R.string.ui_button_reset_daee76, (view, choice) -> applyInboxFilters(InboxFilter.DEFAULT))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_apply_31e392, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (date.from != null && date.through != null && date.through.isBefore(date.from)) {
                dateError.setVisibility(View.VISIBLE);
                scroll.smoothScrollTo(0, dateError.getBottom());
                return;
            }
            dialog.dismiss();
            applyInboxFilters(new InboxFilter(InboxFilter.Direction.values()[direction.getSelectedItemPosition()],
                date.from, date.through, contact.getText().toString(), numbers.isChecked()));
        }));
        dialog.show();
    }

    private static final class FilterDates {
        LocalDate from;
        LocalDate through;

        FilterDates(LocalDate from, LocalDate through) {
            this.from = from;
            this.through = through;
        }
    }

    private String dateTitle(String hint, LocalDate value) {
        return value == null ? hint : value.format(DateTimeFormatter.ofPattern("d MMM yyyy"));
    }

    private void chooseFilterDate(LocalDate current, java.util.function.Consumer<LocalDate> result) {
        LocalDate initial = current == null ? LocalDate.now(zone) : current;
        new DatePickerDialog(this, (view, year, month, day) -> result.accept(LocalDate.of(year, month + 1, day)),
            initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth()).show();
    }

    private void applyInboxFilters(InboxFilter filters) {
        inboxFilter = filters;
        visible = RECENT_MESSAGES;
        renderedDestination = null;
        render();
    }

    private void changeInboxView(boolean conversations) {
        if (grouped == conversations) return;
        grouped = conversations;
        visible = RECENT_MESSAGES;
        clearSelection();
        renderedDestination = null;
        render();
    }

    private String conversationKey(String address) {
        String phone = ContactNames.key(address, phoneRegion);
        return phone == null ? "sender:" + address.trim().toUpperCase(Locale.ROOT) : "phone:" + phone;
    }

    private void showConversations(LinearLayout rows, List<Ledger.Message> matching) {
        var conversations = new LinkedHashMap<String, List<Ledger.Message>>();
        var senderKeys = new HashMap<String, String>();
        for (var item : matching) {
            String key = senderKeys.computeIfAbsent(item.sender, this::conversationKey);
            conversations.computeIfAbsent(key, ignored -> new ArrayList<>()).add(item);
        }
        if (conversations.isEmpty()) {
            emptyResults(rows, "No matching conversations");
            return;
        }
        rowsHeading(rows, "Recent conversations");
        int count = 0;
        var ordered = new ArrayList<>(conversations.values());
        ordered.sort(Comparator.comparing(thread -> !rules.on("pin", InboxRules.senderId(thread.get(0).sender))));
        for (var conversation : ordered) {
            if (count++ == visible) {
                button(rows, "Load older conversations", () -> { visible += OLDER_PAGE; showRows(rows); });
                break;
            }
            var latest = conversation.get(0);
            var entry = card(rows, SURFACE);
            entry.setBackground(touchShape(SURFACE, 16));
            var heading = new LinearLayout(this);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            entry.addView(heading);
            var name = text(heading, sender(latest), 17, INK, true);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            text(heading, MESSAGE_DATE.format(Instant.ofEpochMilli(latest.date).atZone(zone)), 12, MUTED, false);
            var preview = text(entry, (latest.type == 2 ? "You: " : "") + latest.body, 15, INK, false);
            preview.setMaxLines(2);
            preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            int size = conversation.size();
            String key = InboxRules.senderId(latest.sender);
            text(entry, (rules.on("pin", key) ? "Pinned · " : "") + size + (size == 1 ? " message" : " messages")
                + (conversation.stream().anyMatch(rules::unread) ? " · Unread" : "")
                + (rules.on("mute", key) ? " · Muted" : ""), 13, PINE, true);
            entry.setOnLongClickListener(view -> { senderOptions(latest.sender); return true; });
            entry.setOnClickListener(view -> openConversation(latest.sender));
        }
    }

    private void clearSelection() {
        selecting = false;
        selectedMessages.clear();
    }

    private void updateSelectionControls() {
        if (selectionCount == null) return;
        selectionCount.setText(selectedMessages.size() + " selected");
        deleteSelected.setEnabled(!selectedMessages.isEmpty());
        copySelected.setEnabled(!selectedMessages.isEmpty());
        selectShown.setEnabled(!shownMessages.isEmpty());
        selectShown.setText(allShownSelected() ? "Clear shown" : "Select shown");
    }

    private boolean allShownSelected() {
        if (shownMessages.isEmpty() || selectedMessages.size() < shownMessages.size()) return false;
        for (var item : shownMessages) {
            if (!selectedMessages.contains(CategoryReview.fingerprint(item))) return false;
        }
        return true;
    }

    private void toggleShownSelection() {
        Set<String> shown = new HashSet<>();
        for (var item : shownMessages) shown.add(CategoryReview.fingerprint(item));
        if (allShownSelected()) selectedMessages.removeAll(shown);
        else selectedMessages.addAll(shown);
        showRows(inboxRows);
    }

    private void toggleMessageSelection(Ledger.Message item) {
        String key = CategoryReview.fingerprint(item);
        if (!selectedMessages.add(key)) selectedMessages.remove(key);
        showRows(inboxRows);
    }

    private void copySelectedMessages() {
        if (selectedMessages.isEmpty()) return;
        var bodies = new ArrayList<String>();
        // Keep the same newest-first order as the inbox, including selected rows off screen.
        for (var item : messages) {
            if (selectedMessages.contains(CategoryReview.fingerprint(item))) bodies.add(item.body);
        }
        if (bodies.isEmpty()) return;
        copyMessageText(String.join("\n\n", bodies), bodies.size());
    }

    private void copyMessageText(String body, int count) {
        SensitiveClipboard.copy(this, count == 1 ? "SMS message" : "SMS messages", body);
        toast(count == 1 ? "Message copied" : count + " messages copied");
    }

    private void confirmDelete() {
        if (busy || selectedMessages.isEmpty()) return;
        var keys = new HashSet<>(selectedMessages);
        String quantity = keys.size() + (keys.size() == 1 ? " message" : " messages");
        int payments = 0;
        for (var message : messages) {
            if (message.hasPeople() && keys.contains(CategoryReview.fingerprint(message))) {
                payments += message.people.repayments().size();
            }
        }
        String consequences = payments == 0 ? "" : "\n\nThis also removes " + payments
            + " recorded repayments on the selected expenses. Any linked credits that remain in Workbench return to their original classification.";
        PrivacyDialog.builder(this).setTitle("Delete " + quantity + "?")
            .setMessage("Workbench will remove these messages from its inbox and reports. Original texts stay in your phone’s SMS app." + consequences)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_delete_e2d0a5, (dialog, choice) -> deleteMessages(keys, quantity)).show();
    }

    private void deleteMessages(Set<String> keys, String quantity) {
        if (busy) {
            toast("A refresh is in progress. Try again in a moment.");
            return;
        }
        List<Ledger.Message> current = messages;
        boolean sample = demo;
        var deleted = new HashSet<>(deletedMessages);
        if (!sample) deleted.addAll(keys);
        run(() -> {
            var state = new Archive.State(Archive.excludeDeleted(current, keys), deleted);
            var data = new InboxData(state);
            if (!sample) save(state);
            return data;
        }, result -> {
            setInbox(result);
            clearSelection();
            if (threadSender != null) {
                String key = conversationKey(threadSender);
                if (messages.stream().noneMatch(item -> key.equals(conversationKey(item.sender)))) closeConversation();
                else render();
            } else render();
            toast("Deleted " + quantity + " from Workbench.");
        });
    }

    String sender(Ledger.Message message) { return senderName(message.sender); }

    private String senderName(String address) {
        String contact = !demo && contactNames != null ? contactNames.find(address) : null;
        return contact != null ? contact : address.isEmpty() ? "Unknown sender" : address;
    }

    private void openConversation(String address) {
        clearSelection();
        if (threadSender == null) {
            parentInboxFilter = inboxFilter;
            parentSearch = query;
            parentCategory = filter;
        }
        threadSender = address;
        String threadKey = conversationKey(address);
        for (var message : messages) if (rules.unread(message) && threadKey.equals(conversationKey(message.sender))) rules.read(message, true);
        inboxFilter = InboxFilter.DEFAULT;
        page = "Inbox";
        query = "";
        filter = "All";
        visible = RECENT_MESSAGES;
        render();
    }

    private void senderOptions(String sender) {
        String id = InboxRules.senderId(sender);
        var props = new String[]{"pin", "mute", "hide"};
        var options = new String[]{rules.on("pin", id) ? "Unpin conversation" : "Pin conversation",
            rules.on("mute", id) ? "Unmute finance alerts" : "Mute finance alerts",
            rules.on("hide", id) ? "Show sender in inbox" : "Filter sender from inbox"};
        PrivacyDialog.builder(this).setTitle(senderName(sender)).setItems(options, (dialog, which) -> {
            String property = props[which];
            rules.set(property, id, !rules.on(property, id));
            render();
        }).setMessage(null).setNegativeButton(R.string.ui_button_workbench_only_7cadd6, null).show();
    }

    private void closeConversation() {
        clearSelection();
        threadSender = null;
        inboxFilter = parentInboxFilter;
        query = parentSearch;
        filter = parentCategory;
        visible = RECENT_MESSAGES;
        render();
    }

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

    private void composeSms(String address) {
        var intent = new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", address, null));
        try { startActivity(intent); }
        catch (ActivityNotFoundException error) { toast("No SMS app is available."); }
    }

    private boolean canReadContacts() {
        return checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    private void connectContacts() {
        if (canReadContacts()) {
            refreshContacts();
            return;
        }
        PrivacyDialog.builder(this).setTitle(R.string.ui_title_show_saved_contact_names_40cfa9)
            .setMessage(R.string.ui_text_workbench_matches_sms_numbers_to_phone_c_8683cb)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_continue_31fbef, (dialog, choice) ->
                requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, PHONE_CONTACTS)).show();
    }

    private void refreshContacts() {
        if (!canReadContacts()) {
            if (contactNames != null) {
                contactNames = null;
                if (messagePage()) render();
            }
            return;
        }
        if (loadingContacts) return;
        loadingContacts = true;
        worker.execute(() -> {
            ContactNames loaded;
            try {
                loaded = ContactNames.read(this);
            } catch (RuntimeException error) {
                loaded = null;
            }
            ContactNames result = loaded;
            runOnUiThread(() -> {
                loadingContacts = false;
                if (isDestroyed()) return;
                ContactNames next = canReadContacts() ? result : null;
                boolean changed = next == null ? contactNames != null : !next.sameAs(contactNames);
                contactNames = next;
                if (changed && messagePage()) render();
            });
        });
    }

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

    private void activityScreen() {
        prepareActivityInBackground();
        var activityPrepared = cachedActivityPrepared(month);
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
            this, content, theme, month, zone, effectiveArchiveReady, messages, daily, adjustments, rules,
            dailySearch, dailyMethod, dailyFlowFilter, oldestFirst, dailySelecting, dailySelected, prepared,
            activityDate != null && YearMonth.from(activityDate).equals(month) ? activityDate : null, dailyRows,
            new ActivityScreenBinder.Callbacks() {
                @Override public void onMonthSelected(YearMonth selected) {
                    activityDate = null;
                    month = selected;
                    dailyRows = 25;
                    renderedDestination = null;
                    showPage(page);
                }
                @Override public void onDateSelected(LocalDate selected) {
                    activityDate = selected;
                    dailyRows = 25;
                    if (selected != null) month = YearMonth.from(selected);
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
                DailyLedger applied = store.applyFlowChange(items, flow, null, rule, zone);
                if ((categoryId != null && !categoryId.isEmpty()) || merchantTitle != null) {
                    applied = store.putDailyOnly(cur -> {
                        DailyLedger d = cur;
                        if (categoryId != null && !categoryId.isEmpty()) {
                            for (var m : items) d = d.with("category:" + m.fingerprint(), categoryId);
                        }
                        if (merchantTitle != null && categoryId != null) {
                            String vKey = DailyLedger.key(merchantTitle);
                            if (!vKey.isEmpty()) {
                                d = d.with("merchant:" + vKey, categoryId).with("merchantdate:" + vKey, Long.toString(merchantDateSince));
                            }
                        }
                        return d;
                    });
                }
                nextDaily = applied;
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

    private SharedPreferences supportPreferences() {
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

    private void ensureParsedIndexIfNeeded() {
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
                DailyLedger applied = store.applyFlowChange(targets, nextFlow, pairedFp, rule, zone);
                if (explicitCategory != null && !explicitCategory.isEmpty()) {
                    applied = store.putDailyOnly(cur -> {
                        DailyLedger n = cur;
                        for (var m : targets) n = n.with("category:" + m.fingerprint(), explicitCategory);
                        return n;
                    });
                }
                updatedDaily = applied;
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

    private void numberChips(LinearLayout container, Ledger.Message item, int compactLimit) {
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

    private void copyOtpFromMessage(String body) {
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
        super.onSaveInstanceState(state);
    }

    private void updateAppearance(Runnable change) {
        change.run();
        renderedDestination = null;
        recreate();
    }

    private void appearanceScreen() {
        var prefs = appearance();
        var preview = card(content, SURFACE);
        text(preview, "Dashboard Preview", 14, MUTED, true);
        var previewBal = text(preview, balanceHiddenPreview ? "₹ ••••••" : "₹72,324.11", 28, INK, true);
        previewBal.setFontFeatureSettings("tnum");
        var example = new LinearLayout(this);
        preview.addView(example);
        splitControl(example, balanceHiddenPreview ? "Show Balance" : "Hide Balance", false,
            () -> { balanceHiddenPreview = !balanceHiddenPreview; render(); });
        splitControl(example, previewWeekly ? "7 Days" : "30 Days", false,
            () -> { previewWeekly = !previewWeekly; render(); });
        var track = new View(this);
        track.setBackground(shape(theme.accentSurface(), 5));
        preview.addView(track, new LinearLayout.LayoutParams(dp(previewWeekly ? 112 : 196), dp(5)));

        var display = card(content, SURFACE);
        text(display, "Display Mode", ThemeTokens.HEADING, INK, true);
        String mode = prefs.mode();
        String modeLabel = switch (mode) { case "light" -> "Light"; case "dark" -> "Dark";
            case "amoled" -> "AMOLED"; default -> "System"; };
        button(display, modeLabel + "  ▾", () -> {
            String[] keys = {"system", "light", "dark", "amoled"};
            PrivacyDialog.builder(this).setTitle(R.string.ui_title_display_mode_8ce318)
                .setSingleChoiceItems(new String[]{"System", "Light", "Dark", "AMOLED"}, Arrays.asList(keys).indexOf(mode),
                    (dialog, which) -> { dialog.dismiss(); updateAppearance(() -> prefs.setMode(keys[which])); })
                .setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
        });
        rowsHeading(content, "Color Themes");
        var palettes = ThemePalette.values();
        for (int i = 0; i < palettes.length; i += 2) {
            var row = new LinearLayout(this);
            content.addView(row);
            for (int j = i; j < Math.min(i + 2, palettes.length); j++) {
                var palette = palettes[j];
                boolean selected = "preset".equals(prefs.source()) && prefs.palette() == palette;
                var tile = column();
                tile.setPadding(dp(14), dp(14), dp(14), dp(14));
                tile.setMinimumHeight(dp(92));
                var tileBg = shape(selected ? theme.surfaceRaised() : SURFACE, ThemeTokens.CARD_RADIUS);
                tileBg.setStroke(dp(selected ? 2 : 1), selected ? theme.accentSurface() : OUTLINE);
                tile.setBackground(new RippleDrawable(ColorStateList.valueOf((PINE & 0x00FFFFFF) | 0x24000000), tileBg, null));
                var dimensions = new LinearLayout.LayoutParams(0, -2, 1);
                dimensions.setMargins(dp(4), dp(4), dp(4), dp(4));
                row.addView(tile, dimensions);
                var swatches = new LinearLayout(this);
                tile.addView(swatches);
                for (int color : new int[]{palette.primary, palette.secondary, palette.lightBackground}) {
                    var swatch = new View(this);
                    swatch.setBackground(shape(color, 8));
                    var size = new LinearLayout.LayoutParams(dp(20), dp(20));
                    size.setMarginEnd(dp(5));
                    swatches.addView(swatch, size);
                }
                text(tile, palette.label, 14, INK, true);
                if (selected) text(tile, "Selected", 12, theme.accentSurface(), true);
                tile.setSelected(selected);
                tile.setFocusable(true);
                tile.setContentDescription(palette.label + (selected ? ", selected" : ""));
                tile.setOnClickListener(view -> {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                    updateAppearance(() -> prefs.setPalette(palette));
                });
            }
        }
        var extra = card(content, SURFACE);
        var wallpaper = new Switch(dialogContext());
        wallpaper.setText(R.string.ui_text_material_you_wallpaper_colors_d0525d);
        wallpaper.setTextColor(INK);
        wallpaper.setMinHeight(dp(ThemeTokens.TOUCH));
        wallpaper.setEnabled(android.os.Build.VERSION.SDK_INT >= 31);
        wallpaper.setChecked("dynamic".equals(prefs.source()) && wallpaper.isEnabled());
        extra.addView(wallpaper);
        if (!wallpaper.isEnabled()) text(extra, "Available on Android 12 and later", 12, MUTED, false);
        wallpaper.setOnCheckedChangeListener((view, checked) -> updateAppearance(() -> prefs.setDynamic(checked)));
        button(extra, "Custom Accent" + ("custom".equals(prefs.source()) ? " · Selected" : ""), () -> customAccent(prefs));
        button(extra, "Reset Appearance", () -> updateAppearance(prefs::reset));
    }

    private boolean balanceHiddenPreview;
    private boolean previewWeekly;

    private void customAccent(ThemePreferences prefs) {
        var form = column();
        form.setPadding(dp(18), 0, dp(18), 0);
        var input = new EditText(dialogContext());
        input.setSingleLine(true);
        input.setHint(R.string.ui_text_rrggbb_7c13bc);
        input.setText(String.format(Locale.ROOT, "#%06X", prefs.custom() & 0xFFFFFF));
        form.addView(input);
        var swatches = new LinearLayout(this);
        form.addView(swatches);
        for (var palette : ThemePalette.values()) {
            var swatch = new View(this);
            swatch.setBackground(shape(palette.primary, 10));
            swatch.setContentDescription(palette.label);
            var params = new LinearLayout.LayoutParams(0, dp(ThemeTokens.TOUCH), 1);
            params.setMarginEnd(dp(2));
            swatches.addView(swatch, params);
            swatch.setOnClickListener(view -> input.setText(String.format(Locale.ROOT, "#%06X", palette.primary & 0xFFFFFF)));
        }
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_custom_accent_15b676).setView(form)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_apply_31e392, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String hex = input.getText().toString().trim();
            if (!hex.matches("#[0-9a-fA-F]{6}")) { input.setError("Enter a color like #2563EB"); return; }
            dialog.dismiss();
            updateAppearance(() -> prefs.setCustom(Color.parseColor(hex)));
        });
    }

    private void addSpendingWidget(Class<? extends android.appwidget.AppWidgetProvider> provider, int title) {
        var manager = android.appwidget.AppWidgetManager.getInstance(this);
        boolean pinned = manager != null && manager.isRequestPinAppWidgetSupported()
            && manager.requestPinAppWidget(new android.content.ComponentName(this, provider), null, null);
        if (!pinned) {
            PrivacyDialog.builder(this).setTitle(title)
                .setMessage(R.string.widget_add_instructions).setPositiveButton(android.R.string.ok, null).show();
        } else if (WidgetPrivacy.shouldShowFirstRunTip(this)) {
            toast("Tip: You Can Hide Widget Amounts Anytime in Settings > Widgets");
            WidgetPrivacy.dismissFirstRunTip(this);
        }
    }

    private void editCashChipAmounts() {
        int[] current = WidgetPrivacy.cashChips(this);
        var panel = column();
        panel.setPadding(dp(20), dp(12), dp(20), dp(8));
        var inputs = new EditText[3];
        for (int i = 0; i < 3; i++) {
            var field = new EditText(dialogContext());
            field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            field.setSingleLine(true);
            field.setHint("Preset " + (i + 1) + " (₹)");
            field.setText(Integer.toString(current[i]));
            field.setTextColor(INK);
            panel.addView(field);
            inputs[i] = field;
        }
        var dialog = PrivacyDialog.builder(this)
            .setTitle(R.string.ui_title_cash_quick_tap_amounts_1a980b)
            .setView(panel)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_save_1509f5, null)
            .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                int a = Integer.parseInt(inputs[0].getText().toString().trim());
                int b = Integer.parseInt(inputs[1].getText().toString().trim());
                int c = Integer.parseInt(inputs[2].getText().toString().trim());
                if (a <= 0 || b <= 0 || c <= 0) throw new IllegalArgumentException();
                WidgetPrivacy.setCashChips(this, a, b, c);
                toast("Saved Cash Quick-Tap Amounts");
                dialog.dismiss();
            } catch (Exception invalid) {
                toast("Enter Positive Rupee Amounts");
            }
        });
    }

    private void settingsRow(LinearLayout group, int iconRes, String title, String description, Runnable action) {
        var row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dim(R.dimen.settings_row_height));
        row.setPadding(0, dp(8), 0, dp(8));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> action.run());

        var icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(theme.accentSurface());
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var iconParams = new LinearLayout.LayoutParams(dp(22), dp(22));
        iconParams.setMarginEnd(dp(12));
        row.addView(icon, iconParams);

        var texts = column();
        text(texts, title, 15, INK, true);
        if (description != null && !description.isEmpty()) {
            var sub = text(texts, description, 12, MUTED, false);
            sub.setMaxLines(2);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        var chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(MUTED);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var chevLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        chevLp.setMarginStart(dp(8));
        row.addView(chevron, chevLp);
        group.addView(row);
    }

    private void settingsSwitchRow(LinearLayout group, int iconRes, String title, String description, boolean checked,
                                   CompoundButton.OnCheckedChangeListener onChange) {
        var row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dim(R.dimen.settings_row_height));
        row.setPadding(0, dp(8), 0, dp(8));

        var icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(theme.accentSurface());
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var iconParams = new LinearLayout.LayoutParams(dp(22), dp(22));
        iconParams.setMarginEnd(dp(12));
        row.addView(icon, iconParams);

        var texts = column();
        text(texts, title, 15, INK, true);
        if (description != null && !description.isEmpty()) {
            var sub = text(texts, description, 12, MUTED, false);
            sub.setMaxLines(2);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        var toggle = new Switch(dialogContext());
        toggle.setChecked(checked);
        toggle.setContentDescription(title);
        toggle.setOnCheckedChangeListener(onChange);
        row.addView(toggle);
        group.addView(row);
    }

    private void workbenchSettings() {
        var accountGroup = card(content, SURFACE);
        text(accountGroup, "Data & Accounts", 16, theme.accentSurface(), true);
        if (BuildConfig.FINANCE_ONLY) {
            settingsRow(accountGroup, R.drawable.nav_accounts, "Workbench Pro",
                "Manage subscription and unlocked features.", () -> ProBilling.show(this));
        }
        settingsRow(accountGroup, R.drawable.nav_backup, "Backup & Restore",
            "Export or restore encrypted .swb archives.", () -> { page = "Backup"; render(); });
        settingsRow(accountGroup, R.drawable.nav_spending, "Manage Categories",
            "Create, rename, reassign, or merge spending categories.", () -> withFullArchive(() -> dailyScreen().manageCategories()));
        settingsRow(accountGroup, R.drawable.nav_inbox, "Source Messages (SMS Inbox)",
            BuildConfig.FINANCE_ONLY ? "Inspect imported bank SMS messages." : "Inspect raw imported SMS messages.",
            () -> navigate("Inbox"));
        if (!BuildConfig.FINANCE_ONLY) {
            settingsRow(accountGroup, R.drawable.nav_inbox, "Promotional Offers SMS",
                "Browse offers and coupon messages separately from spending.",
                () -> navigate("Offers"));
        }
        settingsRow(accountGroup, R.drawable.finance_search, "Search All Expenses",
            "Filter expenses across months, tags, amounts, and payment methods.",
            () -> withFullArchive(() -> dailyScreen().search()));
        settingsRow(accountGroup, R.drawable.nav_inbox, "Original Expense SMS",
            "Inspect source bank messages grouped by detected expense.",
            () -> withFullArchive(() -> dailyScreen().originalMessages()));
        if (BuildConfig.FINANCE_ONLY) {
            settingsRow(accountGroup, R.drawable.nav_inbox, "Clear Imported Bank SMS",
                "Remove imported bank alerts and alert history.", this::clearBankSms);
        }

        var appearanceGroup = card(content, SURFACE);
        text(appearanceGroup, "Appearance", 16, theme.accentSurface(), true);
        settingsRow(appearanceGroup, R.drawable.nav_settings, "Theme & Palette",
            "Choose System, Light, Dark, or AMOLED colors.", () -> { page = "Appearance"; render(); });
        settingsSwitchRow(appearanceGroup, R.drawable.balance_show, "Allow Screenshots",
            "Allow screenshots and screen sharing of visible content.", screenshotsAllowed(),
            (view, enabled) -> setScreenshotsAllowed(enabled));

        var mindfulGroup = card(content, SURFACE);
        text(mindfulGroup, "Mindful Spending", 16, theme.accentSurface(), true);
        if(BuildConfig.PHONE_SMS)settingsRow(mindfulGroup,R.drawable.nav_spending,"Parsing Coverage","Review masked bank SMS templates and teach future matches locally.",()->startActivity(ParsingCoverageActivity.intent(this)));
        settingsRow(mindfulGroup, R.drawable.nav_spending, "Price In Goal Terms", "Confirm work hours, income and review waiting purchases.", () -> startActivity(MindfulProgrammeActivity.intent(this)));
        var mindfulness = new NotificationPreferences(this);
        settingsRow(mindfulGroup, R.drawable.nav_spending, "Weekly Allowance",
            "Set a weekly limit and choose which spending categories count.", this::editWeeklyAllowance);
        settingsSwitchRow(mindfulGroup, R.drawable.nav_spending, "Weekly Amount Left on Debits",
            "Include the remaining weekly allowance on spending notifications.", mindfulness.feature("weekly_allowance", true),
            (v, enabled) -> mindfulness.featureSet("weekly_allowance", enabled));
        String[] levels = {"Gentle", "Balanced", "Strict"};
        settingsRow(mindfulGroup, R.drawable.nav_home, "Mindful Spending Level · " + levels[mindfulness.level()],
            "Gentle allows 1 smart prompt/day; Balanced and Strict allow up to 3.", () ->
                PrivacyDialog.builder(this).setTitle(R.string.ui_title_mindful_spending_level_daabd5)
                    .setSingleChoiceItems(levels, mindfulness.level(), (dialog, which) -> {
                        mindfulness.level(which); dialog.dismiss(); render();
                    }).setNegativeButton(R.string.ui_button_close_7d9eb7, null).show());
        int[] thresholds = {75, 80, 85, 90};
        String[] thresholdLabels = {"75%", "80%", "85%", "90%"};
        settingsRow(mindfulGroup, R.drawable.nav_spending, "Budget Alert Threshold · " + mindfulness.budgetThreshold() + "%",
            "Notify and offer a weekly pledge when category spending hits this mark.", () ->
                PrivacyDialog.builder(this).setTitle(R.string.ui_title_budget_alert_threshold_bb56ff)
                    .setItems(thresholdLabels, (dialog, which) -> {
                        mindfulness.budgetThreshold(thresholds[which]); render();
                    }).setNegativeButton(R.string.ui_button_close_7d9eb7, null).show());
        long pausePaise = mindfulness.bigSpendPausePaise();
        settingsRow(mindfulGroup, R.drawable.nav_trips, "Big-Spend Pause · " + (pausePaise > 0 ? Trip.money(pausePaise) : "Off"),
            "Show a brief pause before large purchases in Check Before You Buy.", () -> {
                var input = new EditText(dialogContext());
                input.setInputType(InputType.TYPE_CLASS_NUMBER);
                if (pausePaise > 0) input.setText(Long.toString(pausePaise / 100));
                PrivacyDialog.builder(this).setTitle(R.string.ui_title_pause_before_a_big_spend_03b301)
                    .setMessage(R.string.ui_text_show_a_brief_pause_inside_check_before_y_c7c74b)
                    .setView(input).setNegativeButton(R.string.ui_button_cancel_19766e, null)
                    .setPositiveButton(R.string.ui_button_save_1509f5, (d, w) -> {
                        BigDecimal val = PaydayPlan.amount(input.getText().toString().trim());
                        mindfulness.bigSpendPausePaise(val.signum() > 0 ? CategorySplit.paise(val) : 0L);
                        render();
                    }).show();
            });
        settingsSwitchRow(mindfulGroup, R.drawable.nav_spending, "Days & Work Hours on Alerts",
            "Show spending in days of daily pace and work hours.", mindfulness.feature("comparison", true),
            (v, enabled) -> mindfulness.feature("comparison", enabled));
        settingsSwitchRow(mindfulGroup, R.drawable.nav_accounts, "Bill Reminders",
            "Remind ahead of upcoming credit card and EMI due dates.", mindfulness.feature("reminders", FinanceAlerts.optedIn(this, false)),
            (v, enabled) -> mindfulness.feature("reminders", enabled));
        settingsSwitchRow(mindfulGroup, R.drawable.nav_accounts, "Bill & EMI Shortfall Alerts",
            "Warn when bank balance is below upcoming bills or EMIs.", mindfulness.feature("shortfall", true),
            (v, enabled) -> mindfulness.feature("shortfall", enabled));
        settingsSwitchRow(mindfulGroup, R.drawable.nav_inbox, "Bulk Category Review",
            "Show label prompts for unlabelled spending on Today and Insights.", mindfulness.feature("review", true),
            (v, enabled) -> { mindfulness.feature("review", enabled); render(); });
        settingsSwitchRow(mindfulGroup, R.drawable.nav_inbox, "Auto-Categorize",
            "Automatically categorize common Indian merchants and UPI debits on-device.",
            mindfulness.feature("auto_categorize", true),
            (v, enabled) -> {
                mindfulness.feature("auto_categorize", enabled);
                ensureParsedIndexIfNeeded();
                render();
            });
        settingsRow(mindfulGroup, R.drawable.nav_inbox, "Reset Auto Categories",
            "Clear automatic categories while preserving your manual edits.", () -> {
                if (busy || store == null) return;
                worker.execute(() -> {
                    store.clearAutoCategories();
                    runOnUiThread(() -> {
                        toast("Cleared automatic categories.");
                        ensureParsedIndexIfNeeded();
                        render();
                    });
                });
            });
        settingsSwitchRow(mindfulGroup, R.drawable.nav_inbox, "Learn Repeated Categories",
            "Offer to remember merchant category rules automatically.", mindfulness.feature("learn", true),
            (v, enabled) -> mindfulness.feature("learn", enabled));
        settingsRow(mindfulGroup, R.drawable.nav_settings, "My Names and UPI IDs",
            daily.get("self_ids").trim().isEmpty()
                ? "Exclude transfers to your own accounts or UPI IDs."
                : "Configured · " + daily.get("self_ids").trim(),
            this::configureSelfIds);
        settingsSwitchRow(mindfulGroup, R.drawable.nav_home, "Pace Card on Today",
            "Show today's daily pace card at the top of Today.", mindfulness.feature("home", true),
            (v, enabled) -> { mindfulness.feature("home", enabled); render(); });
        settingsSwitchRow(mindfulGroup, R.drawable.nav_spending, "Monthly Category Total on Debits",
            "Include adjusted category totals on debit notifications.", mindfulness.feature("totals", true),
            (v, enabled) -> mindfulness.feature("totals", enabled));
        settingsRow(mindfulGroup, R.drawable.nav_inbox, "Notification Settings",
            "Configure transaction, OTP, trip, and quiet-hours channels.", () ->
                startActivity(new Intent(this, AlertsActivity.class).putExtra(AlertsActivity.SETTINGS, true)));
        settingsRow(mindfulGroup, R.drawable.nav_inbox, "Alert Center",
            "View 30-day device-local alert history.", () -> startActivity(new Intent(this, AlertsActivity.class)));

        var privacyGroup = card(content, SURFACE);
        text(privacyGroup, "Privacy & Security", 16, theme.accentSurface(), true);
        settingsRow(privacyGroup, R.drawable.balance_hide, "Workbench PIN Lock",
            GateActivity.pinEnabled(this) ? "6-digit PIN enabled; widgets and OTPs protected." : "Protect app launch, widgets, and OTP copy with a PIN.",
            this::configureLock);
        settingsSwitchRow(privacyGroup, R.drawable.nav_inbox, "Styled Transaction & OTP Cards",
            "Off follows your phone's notification style. On uses Workbench cards.", mindfulness.feature("cards", false),
            (v, enabled) -> mindfulness.featureSet("cards", enabled));
        if (!BuildConfig.PRIVACY_POLICY_URL.isEmpty()) {
            settingsRow(privacyGroup, R.drawable.nav_settings, "Privacy Policy",
                "Read how Workbench keeps data on your device.", () -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.PRIVACY_POLICY_URL))); }
                    catch (android.content.ActivityNotFoundException missing) { toast("No browser is available."); }
                });
        }
        if (!BuildConfig.FINANCE_ONLY) locationSettings();

        var widgetGroup = card(content, SURFACE);
        text(widgetGroup, "Widgets", 16, theme.accentSurface(), true);
        if (WidgetPrivacy.shouldShowFirstRunTip(this)) {
            var tipRow = card(widgetGroup, theme.surfaceRaised());
            text(tipRow, "Privacy Tip", 13, theme.attention(), true);
            text(tipRow, "Widgets show today's pace and amounts by default. Turn on Hide Amounts Below If Others See Your Home Screen.", 13, MUTED, false);
            var tipBtn = button(tipRow, "Got It", () -> {
                WidgetPrivacy.dismissFirstRunTip(this);
                render();
            });
            tipBtn.setTextSize(13);
        }
        settingsSwitchRow(widgetGroup, R.drawable.nav_spending, getString(R.string.widget_hide_amounts),
            getString(R.string.widget_hide_amounts_summary), WidgetPrivacy.hideAmountsSetting(this),
            (view, enabled) -> {
                WidgetPrivacy.setHideAmounts(this, enabled);
                toast(enabled ? "Amounts Hidden" : "Amounts Shown");
                render();
            });
        settingsRow(widgetGroup, R.drawable.nav_home, getString(R.string.payday_label),
            "Add Daily Pace 4x2 widget.", () -> addSpendingWidget(PaydayWidget.class, R.string.payday_label));
        settingsRow(widgetGroup, R.drawable.nav_home, getString(R.string.widget_pace_ring_label),
            getString(R.string.widget_pace_ring_description), () -> addSpendingWidget(PaceRingWidget.class, R.string.widget_pace_ring_label));
        settingsRow(widgetGroup, R.drawable.nav_home, getString(R.string.widget_quick_pace_label),
            getString(R.string.widget_quick_pace_description), () -> addSpendingWidget(QuickPaceWidget.class, R.string.widget_quick_pace_label));
        settingsRow(widgetGroup, R.drawable.nav_inbox, getString(R.string.widget_needs_you_label),
            getString(R.string.widget_needs_you_description), () -> addSpendingWidget(NeedsYouWidget.class, R.string.widget_needs_you_label));
        settingsRow(widgetGroup, R.drawable.nav_home, getString(R.string.widget_pause_label),
            getString(R.string.widget_pause_description), () -> addSpendingWidget(PauseWidget.class, R.string.widget_pause_label));
        settingsRow(widgetGroup, R.drawable.nav_plan, getString(R.string.widget_waiting_label),
            getString(R.string.widget_waiting_description), () -> addSpendingWidget(WaitingListWidget.class, R.string.widget_waiting_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, getString(R.string.widget_saved_label),
            getString(R.string.widget_saved_description), () -> addSpendingWidget(SavedByWaitingWidget.class, R.string.widget_saved_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, getString(R.string.widget_add),
            getString(R.string.widget_description), () -> addSpendingWidget(SpendingWidget.class, R.string.widget_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, getString(R.string.widget_daily_add),
            getString(R.string.widget_daily_description), () -> addSpendingWidget(DailySpendingWidget.class, R.string.widget_daily_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, "Add Category Limit Widget",
            getString(R.string.widget_category_description), () -> addSpendingWidget(CategoryBudgetWidget.class, R.string.widget_category_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, getString(R.string.widget_label_spending_label),
            getString(R.string.widget_label_spending_description), () -> addSpendingWidget(LabelSpendingWidget.class, R.string.widget_label_spending_label));
        settingsRow(widgetGroup, R.drawable.nav_activity, getString(R.string.widget_week_streak_label),
            getString(R.string.widget_week_streak_description), () -> addSpendingWidget(WeekStreakWidget.class, R.string.widget_week_streak_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, getString(R.string.widget_log_cash_label),
            getString(R.string.widget_log_cash_description), () -> addSpendingWidget(LogCashWidget.class, R.string.widget_log_cash_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, "Cash Quick-Tap Amounts",
            "Customize ₹50, ₹100, ₹200 preset chips on the Log Cash widget.", this::editCashChipAmounts);
        settingsRow(widgetGroup, R.drawable.nav_spending, "Add Balance After Commitments Widget",
            getString(R.string.widget_outlook_description), () -> addSpendingWidget(MonthlyOutlookWidget.class, R.string.widget_outlook_label));
        settingsRow(widgetGroup, R.drawable.nav_plan, getString(R.string.widget_coming_up_label),
            getString(R.string.widget_coming_up_description), () -> addSpendingWidget(ComingUpWidget.class, R.string.widget_coming_up_label));
        settingsRow(widgetGroup, R.drawable.nav_plan, getString(R.string.widget_countdown_label),
            getString(R.string.widget_countdown_description), () -> addSpendingWidget(PaydayCountdownWidget.class, R.string.widget_countdown_label));
        settingsRow(widgetGroup, R.drawable.nav_accounts, getString(R.string.widget_cc_add),
            getString(R.string.widget_cc_description), () -> addSpendingWidget(CreditCardWidget.class, R.string.widget_cc_label));

        var advancedGroup = card(content, SURFACE);
        text(advancedGroup, "Advanced", 16, theme.accentSurface(), true);
        if (!BuildConfig.FINANCE_ONLY) {
            settingsRow(advancedGroup, R.drawable.nav_home, "Buy Me a Coffee",
                "Support independent SMS Workbench development.", this::openCoffee);
            settingsRow(advancedGroup, R.drawable.nav_accounts, "UPI Support",
                "Support via UPI.", this::openUpiSupport);
            var preferences = supportPreferences();
            settingsSwitchRow(advancedGroup, R.drawable.nav_inbox, "Occasional Support Reminders",
                "Show an occasional support prompt on Home.", preferences.getBoolean("enabled", true),
                (view, enabled) -> preferences.edit().putBoolean("enabled", enabled).remove("visible_until").apply());
        }
        if (BuildConfig.DEBUG) {
            settingsRow(advancedGroup, R.drawable.nav_settings, "Widget Gallery (Debug)",
                "Preview all 15 Home Widgets across states, sizes, and 130% text scale.", () -> {
                    startActivity(new Intent().setClassName(this, "app.smsworkbench.WidgetGalleryActivity"));
                });
            settingsRow(advancedGroup, R.drawable.nav_settings, "Rebuild Derived Index",
                "Recompute indexed transactions table from stored SMS.", () -> {
                    if (busy || !archiveReady || store == null) return;
                    run("Rebuilding Derived Index...", () -> {
                        long start = System.nanoTime();
                        int count = store.rebuildParsedIndex(messages, daily, adjustments, zone);
                        long ms = Math.round((System.nanoTime() - start) / 1e6);
                        return "Indexed " + count + " messages in " + ms + " ms";
                    }, msg -> toast(msg));
                });
        }

        var about = card(content, SURFACE);
        text(about, "About", 16, MINT_INK, true);
        text(about, getString(R.string.app_name), 15, INK, true);
        text(about, installedVersion(), 13, MUTED, false);
    }

    private void featureSwitch(LinearLayout panel, String label, String key, boolean initial) {
        var prefs = new NotificationPreferences(this);
        var toggle = new Switch(this);
        toggle.setText(label);
        toggle.setMinHeight(dp(48));
        toggle.setTextColor(INK);
        toggle.setChecked(prefs.feature(key, initial));
        panel.addView(toggle);
        toggle.setOnCheckedChangeListener((view, checked) -> {
            prefs.featureSet(key, checked);
            if ("reminders".equals(key) && checked && android.os.Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 601);
            if ("reminders".equals(key) && archiveReady && !demo) {
                var snapshot = new WorkbenchData(new Archive.State(messages,deletedMessages),Collections.emptyList(),daily);
                worker.execute(() -> BillNotifier.schedule(this,snapshot));
            }
        });
    }

    private void locationSettings() {
        var location = card(content, SURFACE);
        text(location, "Expense location", 19, INK, true);
        text(location, "Save an approximate phone location when a new expense SMS arrives. View it in the message details.", 14, MUTED, false);
        boolean enabled = ExpenseLocation.enabled(this);
        text(location, ExpenseLocation.status(this), 14, MUTED, true);
        button(location, enabled ? "Turn off expense location" : "Enable expense location", () -> {
            ExpenseLocation.enable(this, !enabled);
            if (!enabled && !ExpenseLocation.allowed(this)) requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, 901);
            render();
        });
        if (enabled && (!ExpenseLocation.allowed(this) || !FinanceAlerts.canReceive(this) || android.os.Build.VERSION.SDK_INT >= 29
                && checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED)) {
            text(location, "Allow SMS and Location in Android settings. Choose Allow all the time for background capture.", 14, MUTED, false);
            button(location, "Open app permissions", () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null))));
        }
    }

    private String installedVersion() {
        try {
            var info = getPackageManager().getPackageInfo(getPackageName(), 0);
            long build = android.os.Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            return "Version " + info.versionName + "  ·  Build " + build;
        } catch (PackageManager.NameNotFoundException error) {
            return "Version unavailable";
        }
    }

    private void configureSelfIds() {
        var fields = column();
        fields.setPadding(dp(20), dp(8), dp(20), 0);
        var input = new EditText(this);
        input.setHint(R.string.ui_text_comma_or_line_separated_names_and_upi_id_379cbc);
        input.setText(daily.get("self_ids"));
        input.setMinLines(3);
        input.setMaxLines(6);
        input.setGravity(Gravity.TOP | Gravity.START);
        fields.addView(input);
        text(fields, "Transfers matching your own names or UPI IDs are treated as own transfers and excluded from spending.",
            13, MUTED, false);
        PrivacyDialog.builder(this)
            .setTitle(R.string.ui_title_my_names_and_upi_ids_f999af)
            .setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_save_1509f5, (d, w) -> {
                String cleaned = input.getText().toString().trim();
                saveDaily(s -> s.with("self_ids", cleaned), () -> {
                    toast(cleaned.isEmpty() ? "Cleared own names and UPI IDs." : "Saved own names and UPI IDs.");
                    render();
                });
            })
            .show();
    }

    private void notificationControls(boolean otp) {
        var settings = card(content, SURFACE);
        text(settings, otp ? "OTP notifications" : "Financial SMS notifications", 19, INK, true);
        text(settings, otp ? "Show Copy OTP on recognized verification SMS notifications."
            : "Get private alerts for recognized transactions and bill notices.", 14, MUTED, false);
        boolean optedIn = FinanceAlerts.optedIn(this, otp);
        boolean receive = FinanceAlerts.canReceive(this);
        boolean appNotifications = FinanceAlerts.appNotificationsEnabled(this);
        boolean channel = FinanceAlerts.channelEnabled(this, otp);
        if (!optedIn) {
            text(settings, "Off", 14, MUTED, true);
            button(settings, otp ? "Enable OTP alerts" : "Enable financial SMS alerts", () -> configureAlerts(otp));
            return;
        }
        if (!receive) {
            text(settings, "Incoming SMS access needed", 14, MUTED, true);
            button(settings, "Allow incoming SMS", () -> configureAlerts(otp));
        } else if (!appNotifications) {
            text(settings, "Android notifications are off for Workbench", 14, MUTED, true);
            button(settings, "Allow notifications", () -> enableNotificationDelivery(otp));
        } else if (!channel) {
            text(settings, "This notification category is off in Android", 14, MUTED, true);
            button(settings, "Open notification category", () -> openNotificationSettings(otp));
        } else {
            text(settings, "On", 14, MINT_INK, true);
            if (otp) button(settings, "Send test notification", () -> {
                if (!FinanceAlerts.testOtp(this)) {
                    render();
                    toast("Android could not post the test notification.");
                }
            });
        }
        button(settings, "Turn off alerts", () -> disableAlerts(otp));
    }

    private void configureAlerts(boolean otp) {
        PrivacyDialog.builder(this).setTitle(otp ? "Enable OTP alerts" : "Enable financial SMS alerts")
            .setMessage(BuildConfig.FINANCE_ONLY
                ? "Allow Workbench to examine incoming SMS on this device and show notifications for supported bank alerts. Personal messages, offers and OTPs are skipped."
                : "Allow Workbench to recognize these alerts in new texts. SMS analysis stays on this device.")
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_continue_31fbef, (dialog, choice) -> {
                if (FinanceAlerts.canReceive(this)) { enableNotificationDelivery(otp); return; }
                requestPermissions(new String[]{Manifest.permission.RECEIVE_SMS}, otp ? OTP_SMS : ALERT_SMS);
            }).show();
    }

    private void disableAlerts(boolean otp) {
        FinanceAlerts.setOptIn(this, otp, false);
        render();
    }

    private void enableNotificationDelivery(boolean otp) {
        FinanceAlerts.setOptIn(this, otp, true);
        FinanceAlerts.createChannel(this, otp);
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, otp ? OTP_NOTIFICATIONS : ALERT_NOTIFICATIONS);
        } else {
            finishEnablingAlerts(otp);
        }
    }

    private void finishEnablingAlerts(boolean otp) {
        render();
        if (FinanceAlerts.canNotify(this, otp)) return;
        PrivacyDialog.builder(this).setTitle(R.string.ui_title_notification_permission_unavailable_c9f061)
            .setMessage(R.string.ui_text_enable_notifications_in_android_settings_465ef0)
            .setNegativeButton(R.string.ui_button_close_7d9eb7, null)
            .setPositiveButton(R.string.ui_button_settings_74a883, (dialog, choice) -> openNotificationSettings(otp))
            .show();
    }

    private void openNotificationSettings(boolean otp) {
        FinanceAlerts.createChannel(this, otp);
        boolean appNotifications = FinanceAlerts.appNotificationsEnabled(this);
        var intent = new Intent(appNotifications ? Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS : Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        if (appNotifications) intent.putExtra(Settings.EXTRA_CHANNEL_ID, FinanceAlerts.channel(otp));
        startActivity(intent);
    }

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
        var tx = message.transaction();
        if (tx != null && tx.kind == FinanceSms.Kind.TRANSFER && FinanceSms.cardPayment(message.body)) {
            var scroll = new ScrollView(this);
            var box = column();
            box.setPadding(dp(20), dp(12), dp(20), dp(12));
            scroll.addView(box);
            String suffix = TransactionParties.cardSuffix(message.body);
            text(box, suffix.isEmpty() ? "Card Bill Payment" : "Card Bill Payment · •••• " + suffix, 16, INK, true);
            text(box, money(tx.amount) + "  ·  " + MESSAGE_DATE.format(Instant.ofEpochMilli(message.date).atZone(zone)), 14, MUTED, false);
            var avlLimit = CardAccounts.availableLimit(message.body);
            if (avlLimit != null) text(box, "Available Limit · " + money(avlLimit), 14, MUTED, false);
            text(box, "This is a payment to your credit card, so it is not counted as spending.", 14, INK, false);
            var rawSms = text(box, message.body, 14, MUTED, false);
            rawSms.setTextIsSelectable(true);
            rawSms.setVisibility(View.GONE);
            var showSms = button(box, "Show Original SMS", () -> {});
            showSms.setOnClickListener(clicked -> {
                boolean shown = rawSms.getVisibility() == View.VISIBLE;
                rawSms.setVisibility(shown ? View.GONE : View.VISIBLE);
                showSms.setText(shown ? "Show Original SMS" : "Hide Original SMS");
            });
            PrivacyDialog.builder(this)
                .setTitle(R.string.ui_title_card_bill_payment_52238a)
                .setView(scroll)
                .setNegativeButton(returnToList == null ? "Close" : "Back", (dialog, choice) -> {
                    if (returnToList != null) returnToList.run();
                })
                .show();
            return;
        }
        if (message.hasSplit()) {
            Runnable splitDone = onPanelEdited != null ? () -> onPanelEdited.accept(true) : returnToList;
            PrivacyDialog.builder(this).setTitle(R.string.ui_title_edit_split_expense_b76a9f)
                .setItems(new String[]{"Category split", "People split and repayments", "View spend location on map"}, (view, which) -> {
                    if (which == 0) editCategorySplit(message, splitDone);
                    else if (which == 1) openPeopleExpense(message, splitDone);
                    else ExpenseLocation.openMap(this, message);
                })
                .setNegativeButton(R.string.ui_button_back_76900f, (view, choice) -> { if (returnToList != null) returnToList.run(); }).show();
            return;
        }
        var scroll = new ScrollView(this);
        var view = column();
        view.setPadding(dp(20), dp(8), dp(20), dp(12));
        scroll.addView(view);
        String hint = CategoryReview.merchant(message);
        String merchant = hint.isEmpty() ? sender(message) : hint;
        text(view, merchant, 17, INK, true);
        var transaction = message.transaction();
        if (transaction != null) text(view, android.text.TextUtils.concat(AmountStyle.amount(this, transaction.kind, money(transaction.amount)), "  ·  "
            + MESSAGE_DATE.format(Instant.ofEpochMilli(message.date).atZone(zone))), 15, MUTED, false);
        button(view, "View spend location on map", () -> ExpenseLocation.openMap(this, message));
        String currentCategory = Ledger.category(message);
        text(view, "Current category  ·  " + daily.displayName(currentCategory), 14, MINT_INK, true);
        var sms = text(view, message.body, 14, MUTED, false);
        sms.setTextIsSelectable(true);
        sms.setVisibility(View.GONE);
        var toggle = button(view, "Show original SMS", () -> {});
        toggle.setOnClickListener(clicked -> {
            boolean expanded = sms.getVisibility() == View.VISIBLE;
            sms.setVisibility(expanded ? View.GONE : View.VISIBLE);
            toggle.setText(expanded ? "Show original SMS" : "Hide original SMS");
        });

        Button splitAction = Ledger.expense(message) != null ? button(view, "Split expense", () -> {}) : null;
        Button peopleAction = Ledger.expense(message) != null
            ? button(view, message.hasPeople() ? "People split and repayments" : "Split with people", () -> {}) : null;

        var original = new Ledger.Message(message.sender, message.body, message.date, message.type, message.starred);
        var options = new ArrayList<String>();
        options.add(null);
        options.addAll(daily.categories());
        if (message.categoryOverride != null && !options.contains(message.categoryOverride))
            options.add(message.categoryOverride);
        if (!message.hasPeople() && !options.contains(Ledger.EXCLUDED)) options.add(Ledger.EXCLUDED);
        int current = options.indexOf(message.categoryOverride);
        String[] labels = options.stream().map(id -> id == null ? "Automatic · " + daily.displayName(Ledger.category(original))
            : daily.displayName(id)).toArray(String[]::new);
        var picker = new OptionPicker(this, "Spending category", labels, current);
        view.addView(picker);
        if (!hint.trim().isEmpty()) button(view, "Remember for this merchant", () -> {
            int position = picker.getSelectedItemPosition();
            if (position <= 0 || position >= options.size() || Ledger.EXCLUDED.equals(options.get(position))) { toast("Choose a spending category first"); return; }
            String category = options.get(position), vendor = DailyLedger.key(hint);
            var snapshotMessages = messages;
            var snapshotDaily = daily;
            run("Finding Similar Transactions...", () -> {
                if (store != null && !demo) store.warmAllMerchants(snapshotMessages);
                var matches = new ArrayList<Ledger.Message>();
                for (var m : snapshotMessages) if (!m.hasSplit() && m.categoryOverride == null && Ledger.expense(m) != null
                    && snapshotDaily.category(m).isEmpty() && vendor.equals(DailyLedger.key(CategoryReview.merchant(m)))) matches.add(m);
                return matches.stream().map(m -> MESSAGE_DATE.format(Instant.ofEpochMilli(m.date).atZone(zone)) + " · " + money(Ledger.expense(m))).toArray(String[]::new);
            }, rows -> {
                var previousDaily = daily;
                Runnable afterChange = () -> {
                    if (onPanelEdited != null) onPanelEdited.accept(true);
                    else render();
                };
                Runnable future = () -> saveDailyInternal(d -> d.with("merchant:" + vendor, category)
                    .with("merchantdate:" + vendor, Long.toString(System.currentTimeMillis()))
                    .with("category:" + message.fingerprint(), category), afterChange, onPanelEdited != null, null);
                PrivacyDialog.builder(this).setTitle("Apply to " + rows.length + " Similar Transactions?")
                    .setItems(rows, null).setNegativeButton(R.string.ui_button_cancel_19766e, null).setNeutralButton(R.string.ui_button_future_only_8e9b32, (v, w) -> future.run())
                    .setPositiveButton(R.string.ui_button_apply_to_all_4e511c, (v, w) -> saveDailyInternal(d -> d.with("merchant:" + vendor, category)
                        .with("merchantdate:" + vendor, "0").with("category:" + message.fingerprint(), category), () -> {
                            afterChange.run();
                            PrivacyDialog.builder(this)
                                .setTitle("Applied to " + rows.length + " Similar Transactions")
                                .setMessage("Saved " + hint + " → " + category + ".")
                                .setPositiveButton(R.string.ui_button_ok_565339, null)
                                .setNeutralButton(R.string.ui_button_undo_a8283a, (ud, uw) -> saveDailyInternal(d -> previousDaily, afterChange, onPanelEdited != null, null))
                                .show();
                        }, onPanelEdited != null, null)).show();
            });
        });
        var builder = PrivacyDialog.builder(this).setTitle(R.string.ui_title_change_spending_category_1535dd).setView(scroll)
            .setNegativeButton(returnToList == null ? "Cancel" : "Back", (dialog, choice) -> {
                if (returnToList != null) returnToList.run();
            }).setPositiveButton(R.string.ui_button_save_category_6fc49b, null);
        if (returnToList != null) builder.setOnCancelListener(dialog -> returnToList.run());
        var dialog = builder.show();
        Runnable subEditDone = onPanelEdited != null ? () -> onPanelEdited.accept(true) : returnToList;
        if (splitAction != null) splitAction.setOnClickListener(clicked -> {
            dialog.dismiss();
            editCategorySplit(message, subEditDone);
        });
        if (peopleAction != null) peopleAction.setOnClickListener(clicked -> {
            dialog.dismiss();
            openPeopleExpense(message, subEditDone);
        });
        var saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        saveButton.setEnabled(false);
        picker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View row, int position, long id) { saveButton.setEnabled(position != current); }
            public void onNothingSelected(AdapterView<?> parent) { saveButton.setEnabled(false); }
        });
        saveButton.setOnClickListener(clicked -> {
            if (busy) { toast("Another operation is in progress."); return; }
            int selected = picker.getSelectedItemPosition();
            if (selected == current || selected < 0) return;
            String chosen = options.get(selected);
            dialog.dismiss();
            if (!demo && message.categoryOverride == null && chosen != null && !Ledger.EXCLUDED.equals(chosen)) {
                saveDailyInternal(d -> d.with("category:" + message.fingerprint(), chosen), () -> {
                    toast("Spending category saved.");
                    if (onPanelEdited != null) onPanelEdited.accept(false);
                    else if (returnToList != null) returnToList.run();
                }, onPanelEdited != null, message);
                return;
            }
            int index = messages.indexOf(message);
            if (index < 0) { toast("This message changed. Reopen it to edit the category."); return; }
            var changed = new ArrayList<>(messages);
            changed.set(index, message.withCategory(chosen));
            if (demo) {
                finishCategoryEdit(new InboxData(changed), onPanelEdited != null ? () -> onPanelEdited.accept(true) : returnToList, onPanelEdited != null, null);
            } else {
                run(() -> {
                    var data = new InboxData(changed);
                    save(changed);
                    return data;
                }, data -> finishCategoryEdit(data, onPanelEdited != null ? () -> onPanelEdited.accept(true) : returnToList, onPanelEdited != null, null));
            }
        });
    }

    private void editCategorySplit(Ledger.Message message, Runnable returnToList) {
        long total;
        try {
            total = CategorySplit.paise(Ledger.expense(message));
        } catch (ArithmeticException error) {
            toast("This debit is outside the supported split range.");
            return;
        }
        if (total < 2) {
            toast("A category split needs at least two paise.");
            return;
        }
        var scroll = new ScrollView(this);
        var panel = column();
        panel.setPadding(dp(20), dp(4), dp(20), dp(12));
        panel.setFocusableInTouchMode(true);
        scroll.addView(panel);
        text(panel, "Original debit  ·  " + money(CategorySplit.rupees(total)), 17, INK, true);
        if (message.hasPeople()) {
            text(panel, "Only your share appears in spending charts. Changes here keep existing repayment links.", 14, MUTED, false);
        }
        var status = text(panel, "", 15, PINE, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        var rows = column();
        panel.addView(rows);
        var items = new ArrayList<SplitRow>();
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_split_expense_by_category_db9e45).setView(scroll)
            .setNegativeButton(R.string.ui_button_cancel_19766e, (view, choice) -> { if (returnToList != null) returnToList.run(); })
            .setPositiveButton(R.string.ui_button_save_split_3c2a6a, null).create();
        var add = button(panel, "Add category", () -> {});
        if (message.hasSplit()) button(panel, "Remove category split", () -> confirmRemoveCategorySplit(message, dialog, returnToList));
        if (returnToList != null) dialog.setOnCancelListener(view -> returnToList.run());
        dialog.show();
        var save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable refresh = () -> {
            add.setEnabled(items.size() < Math.min(127, daily.categories().size()));
            save.setEnabled(false);
            try {
                long left = Math.subtractExact(total, CategorySplit.allocated(categoryParts(items)));
                status.setText(left == 0 ? "Fully allocated" : money(CategorySplit.rupees(Math.abs(left)))
                    + (left > 0 ? " left to allocate" : " over the debit amount"));
                save.setEnabled(left == 0 && items.size() >= 2);
            } catch (ArithmeticException | IllegalArgumentException error) {
                status.setText(error instanceof ArithmeticException ? "Check the amounts in each row." : error.getMessage());
            }
        };
        if (message.hasSplit()) {
            for (var part : message.split) appendSplitRow(rows, items, part.category(), part.paise(), refresh);
        } else {
            String category = Ledger.category(message);
            appendSplitRow(rows, items, category, 0, refresh);
            appendSplitRow(rows, items, "Groceries".equals(category) ? "Household" : "Groceries", 0, refresh);
        }
        panel.requestFocus();
        add.setOnClickListener(view -> {
            for (String category : daily.categories()) {
                int index = daily.categories().indexOf(category);
                if (items.stream().noneMatch(row -> row.category().getSelectedItemPosition() == index)) {
                    appendSplitRow(rows, items, category, 0, refresh);
                    break;
                }
            }
        });
        save.setOnClickListener(view -> {
            try {
                var parts = categoryParts(items);
                CategorySplit.validate(parts, Ledger.expense(message));
                updateCategorySplit(message, parts, dialog, returnToList);
            } catch (ArithmeticException | IllegalArgumentException error) {
                status.setText(R.string.ui_text_check_the_split_amounts_3ff195);
            }
        });
        refresh.run();
    }

    private record SplitRow(Spinner category, EditText amount) {}

    private List<CategorySplit.Part> categoryParts(List<SplitRow> rows) {
        var parts = new ArrayList<CategorySplit.Part>();
        for (var row : rows) {
            String value = row.amount().getText().toString().trim();
            long amount = value.isEmpty() ? 0 : enteredPaise(value);
            int category = row.category().getSelectedItemPosition();
            if (category < 0) throw new IllegalArgumentException("Choose a category for each row.");
            parts.add(new CategorySplit.Part(((List<String>) row.category().getTag()).get(category), amount));
        }
        return parts;
    }

    private long enteredPaise(String value) {
        if (!value.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) {
            throw new IllegalArgumentException("Enter an amount in rupees with up to two decimal places.");
        }
        return CategorySplit.paise(new BigDecimal(value));
    }

    private EditText splitInput(String hint, String value, int inputType, int limit) {
        var input = new EditText(this);
        input.setSingleLine();
        input.setHint(hint);
        input.setInputType(inputType);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(limit)});
        input.setText(value);
        return input;
    }

    private Spinner splitSpinner(String label, String[] values) {
        return new OptionPicker(this, label, values, 0);
    }

    private void appendSplitRow(LinearLayout container, List<SplitRow> rows, String category, long paise, Runnable refresh) {
        var block = card(container, SURFACE);
        var ids = new ArrayList<>(daily.categories());
        if (!ids.contains(category)) ids.add(category);
        var spinner = splitSpinner("Spending category", ids.stream().map(daily::displayName).toArray(String[]::new));
        spinner.setTag(ids);
        block.addView(spinner);
        spinner.setSelection(ids.indexOf(category));
        var controls = new LinearLayout(this);
        block.addView(controls);
        var amount = splitInput("Amount in ₹", paise == 0 ? "" : CategorySplit.rupees(paise).toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        controls.addView(amount, new LinearLayout.LayoutParams(0, -2, 1));
        var row = new SplitRow(spinner, amount);
        rows.add(row);
        control(controls, "Remove", false, "chip", () -> {
            rows.remove(row);
            container.removeView(block);
            refresh.run();
        }).setContentDescription("Remove category row");
        watchSplitInput(amount, refresh);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) { refresh.run(); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        refresh.run();
    }

    private void watchSplitInput(EditText input, Runnable changed) {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { changed.run(); }
            @Override public void afterTextChanged(Editable text) {}
        });
    }

    private void confirmRemoveCategorySplit(Ledger.Message item, AlertDialog editor, Runnable after) {
        PrivacyDialog.builder(this).setTitle(R.string.ui_title_remove_category_split_587619)
            .setMessage("The full expense will return to " + Ledger.category(item) + ".")
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_remove_c3812f, (dialog, choice) -> updateCategorySplit(
                item, Collections.emptyList(), editor, after)).show();
    }

    private void updateCategorySplit(Ledger.Message item, List<CategorySplit.Part> parts, AlertDialog editor, Runnable after) {
        var replacement = new Ledger.Message(item.sender, item.body, item.date, item.type,
            item.starred, item.categoryOverride, parts, item.people);
        saveExpenseEdit(item, replacement, editor, after, parts.isEmpty() ? "Category split removed." : "Category split saved.");
    }

    private void saveExpenseEdit(Ledger.Message item, Ledger.Message replacement, AlertDialog editor,
            Runnable after, String notice) {
        if (busy) { toast("Another operation is in progress."); return; }
        int index = messages.indexOf(item);
        if (index < 0) { toast("This expense changed. Reopen it to edit."); return; }
        var changed = new ArrayList<>(messages);
        changed.set(index, replacement);
        boolean sample = demo;
        run(() -> {
            var data = new InboxData(changed);
            if (!sample) save(changed);
            return data;
        }, data -> {
            editor.dismiss();
            setInbox(data);
            render();
            toast(notice);
            if (after != null) after.run();
        });
    }

    void openPeopleExpense(Ledger.Message item, Runnable back) {
        if (!item.hasPeople()) {
            editPeople(item, back);
            return;
        }
        var panel = column();
        panel.setPadding(dp(20), 0, dp(20), dp(12));
        var scroll = new ScrollView(this);
        scroll.addView(panel);
        text(panel, expenseTitle(item), 17, INK, true);
        text(panel, "You paid " + money(Ledger.expense(item)) + " · Your share "
            + money(CategorySplit.rupees(item.people.personal())), 14, MUTED, false);
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_people_split_10b886).setView(scroll)
            .setNegativeButton(back == null ? "Close" : "Back", (view, choice) -> { if (back != null) back.run(); })
            .create();
        for (var share : item.people.shares().subList(1, item.people.shares().size())) {
            var person = card(panel, SURFACE);
            text(person, share.name(), 16, INK, true);
            long due = item.people.due(share);
            text(person, due == 0 ? "Settled" : money(CategorySplit.rupees(due)) + " outstanding", 14, MUTED, false);
            button(person, due == 0 ? "Repayment history" : "Manage repayments", () -> {
                dialog.dismiss();
                showRepayments(item, share, () -> reopenPeople(item, back));
            });
        }
        button(panel, "Edit shares", () -> { dialog.dismiss(); editPeople(item, back); });
        button(panel, "Remove people split", () -> PrivacyDialog.builder(this).setTitle(R.string.ui_title_remove_people_split_d4f409)
            .setMessage("The full debit will count as your spending. This clears the balances and "
                + item.people.repayments().size() + " recorded repayments. Any linked SMS credits return to their original classification.")
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_remove_c3812f, (view, choice) ->
                savePeople(item, PeopleSplit.REMOVED, dialog, back, "People split removed.")).show());
        if (back != null) dialog.setOnCancelListener(view -> back.run());
        dialog.show();
    }

    private void reopenPeople(Ledger.Message old, Runnable back) {
        String id = CategoryReview.fingerprint(old);
        for (var item : messages) {
            if (item == old || (item.date == old.date && CategoryReview.fingerprint(item).equals(id))) {
                openPeopleExpense(item, back);
                return;
            }
        }
        if (back != null) back.run();
    }

    private String expenseTitle(Ledger.Message item) {
        String merchant = CategoryReview.merchant(item);
        return (merchant.isEmpty() ? sender(item) : merchant) + " · "
            + MESSAGE_DATE.format(Instant.ofEpochMilli(item.date).atZone(zone));
    }

    private record PersonRow(EditText name, EditText amount, EditText percent, TextView preview) {}

    private void editPeople(Ledger.Message item, Runnable back) {
        long total;
        try {
            total = CategorySplit.paise(Ledger.expense(item));
        } catch (ArithmeticException error) {
            toast("This debit is outside the supported split range.");
            return;
        }
        var panel = column();
        panel.setPadding(dp(20), 0, dp(20), dp(12));
        panel.setFocusableInTouchMode(true);
        var scroll = new ScrollView(this);
        scroll.addView(panel);
        text(panel, "You paid " + money(CategorySplit.rupees(total)), 17, INK, true);
        if (item.hasPeople() && !item.people.repayments().isEmpty()) {
            text(panel, "Existing repayments stay linked. Keep each paid person's name and give them at least the amount already repaid.",
                14, MUTED, false);
        }
        var mode = splitSpinner("Split method", new String[]{"Equal shares", "Custom amounts", "Percentages"});
        panel.addView(mode);
        mode.setSelection(item.hasPeople() ? 1 : 0);
        var status = text(panel, "", 14, PINE, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        var container = column();
        panel.addView(container);
        var rows = new ArrayList<PersonRow>();
        var add = button(panel, "Add person", () -> {});
        var payments = item.hasPeople() ? item.people.repayments() : Collections.<PeopleSplit.Repayment>emptyList();
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_split_with_people_5513de).setView(scroll)
            .setNegativeButton(R.string.ui_button_cancel_19766e, (view, choice) -> {
                if (item.hasPeople()) reopenPeople(item, back);
                else if (back != null) back.run();
            }).setPositiveButton(R.string.ui_button_save_split_3c2a6a, null).create();
        dialog.setOnCancelListener(view -> {
            if (item.hasPeople()) reopenPeople(item, back);
            else if (back != null) back.run();
        });
        dialog.show();
        var save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable refresh = () -> {
            int method = mode.getSelectedItemPosition();
            add.setEnabled(rows.size() < PeopleSplit.MAX_PEOPLE);
            save.setEnabled(false);
            for (var row : rows) {
                row.amount().setVisibility(method == 1 ? View.VISIBLE : View.GONE);
                row.percent().setVisibility(method == 2 ? View.VISIBLE : View.GONE);
                row.preview().setText("");
            }
            try {
                var draft = peopleDraft(rows, method, total, item, payments);
                for (int i = 0; i < rows.size(); i++) {
                    rows.get(i).preview().setText(money(CategorySplit.rupees(draft.shares().get(i).paise())));
                }
                status.setText("Your spending  " + money(CategorySplit.rupees(draft.personal())) + " · Owed  "
                    + money(CategorySplit.rupees(total - draft.personal() - paidTotal(payments))));
                save.setEnabled(true);
            } catch (ArithmeticException | IllegalArgumentException error) {
                status.setText(error instanceof ArithmeticException ? "Check the entered amounts." : error.getMessage());
            }
        };
        if (item.hasPeople()) {
            for (var share : item.people.shares()) appendPerson(container, rows, share.name(), share.paise(), refresh);
        } else {
            appendPerson(container, rows, "Me", 0, refresh);
            appendPerson(container, rows, "", 0, refresh);
        }
        panel.requestFocus();
        add.setOnClickListener(view -> appendPerson(container, rows, "", 0, refresh));
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) { refresh.run(); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        save.setOnClickListener(view -> {
            try {
                var draft = peopleDraft(rows, mode.getSelectedItemPosition(), total, item, payments);
                savePeople(item, draft, dialog, () -> reopenPeople(item, back), "People split saved.");
            } catch (ArithmeticException | IllegalArgumentException error) {
                refresh.run();
            }
        });
        refresh.run();
    }

    private long paidTotal(List<PeopleSplit.Repayment> repayments) {
        long total = 0;
        for (var payment : repayments) total += payment.paise();
        return total;
    }

    private PeopleSplit.Plan peopleDraft(List<PersonRow> rows, int method, long total, Ledger.Message item,
            List<PeopleSplit.Repayment> payments) {
        if (rows.size() < 2) throw new IllegalArgumentException("Add at least one other person.");
        var units = new long[rows.size()];
        long sum = 0;
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            EditText input = method == 1 ? row.amount() : row.percent();
            String raw = input.getText().toString().trim();
            units[i] = method <= 0 ? 1 : raw.isEmpty() ? 0 : enteredPaise(raw);
            sum = Math.addExact(sum, units[i]);
        }
        if (method == 1 && sum != total) {
            throw new IllegalArgumentException(money(CategorySplit.rupees(Math.abs(total - sum)))
                + (sum < total ? " left to allocate." : " over the debit amount."));
        }
        if (method == 2 && sum != 10_000) throw new IllegalArgumentException("Percentages must total 100%.");
        var amounts = method == 1 ? units : PeopleSplit.apportioned(total, units);
        var shares = new ArrayList<PeopleSplit.Share>();
        for (int i = 0; i < rows.size(); i++) {
            String name = i == 0 ? "Me" : PeopleSplit.name(rows.get(i).name().getText().toString());
            shares.add(new PeopleSplit.Share(name, amounts[i]));
        }
        var plan = new PeopleSplit.Plan(shares, payments);
        PeopleSplit.validate(plan, Ledger.expense(item), item.date);
        return plan;
    }

    private void appendPerson(LinearLayout container, List<PersonRow> rows, String name, long paise, Runnable refresh) {
        boolean self = rows.isEmpty();
        var block = card(container, SURFACE);
        var nameInput = splitInput("Person’s name", name,
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 64);
        if (self) text(block, "Me", 16, INK, true);
        else block.addView(nameInput);
        int numeric = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
        var amount = splitInput("Share in ₹", name.isEmpty() ? "" : CategorySplit.rupees(paise).toPlainString(), numeric, 20);
        var percent = splitInput("Share in %", "", numeric, 6);
        block.addView(amount);
        block.addView(percent);
        var preview = text(block, "", 14, MINT_INK, true);
        var row = new PersonRow(nameInput, amount, percent, preview);
        rows.add(row);
        if (!self) control(block, "Remove person", false, "chip", () -> {
            rows.remove(row);
            container.removeView(block);
            refresh.run();
        });
        watchSplitInput(nameInput, refresh);
        watchSplitInput(amount, refresh);
        watchSplitInput(percent, refresh);
        refresh.run();
    }

    private void savePeople(Ledger.Message item, PeopleSplit.Plan plan, AlertDialog editor, Runnable after, String notice) {
        var updated = new Ledger.Message(item.sender, item.body, item.date, item.type, item.starred,
            item.categoryOverride, item.split, plan);
        saveExpenseEdit(item, updated, editor, after, notice);
    }

    private record OwedLine(Ledger.Message expense, PeopleSplit.Share share) {}

    private void showOwed() {
        if (!archiveReady && !demo) { toast("Loading Inbox… Please Try Again."); return; }
        var people = new TreeMap<String, List<OwedLine>>();
        for (var item : financialInput(messages)) {
            if (!item.hasPeople()) continue;
            for (var share : item.people.shares().subList(1, item.people.shares().size())) {
                people.computeIfAbsent(PeopleSplit.key(share.name()), key -> new ArrayList<>()).add(new OwedLine(item, share));
            }
        }
        var panel = column();
        panel.setPadding(dp(20), 0, dp(20), dp(12));
        var scroll = new ScrollView(this);
        scroll.addView(panel);
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_owed_to_me_6af3b6).setView(scroll).setPositiveButton(R.string.ui_button_close_7d9eb7, null).create();
        if (people.isEmpty()) {
            text(panel, "Open an expense and tap Split with people to track what others owe.", 15, MUTED, false);
        } else {
            var outstanding = BigDecimal.ZERO;
            for (var lines : people.values()) {
                for (var line : lines) outstanding = outstanding.add(CategorySplit.rupees(line.expense().people.due(line.share())));
            }
            text(panel, "Total outstanding  " + money(outstanding), 17, INK, true);
        }
        people.values().forEach(lines -> {
            var balance = BigDecimal.ZERO;
            for (var line : lines) balance = balance.add(CategorySplit.rupees(line.expense().people.due(line.share())));
            String name = lines.get(0).share().name();
            button(panel, name + "  ·  " + (balance.signum() == 0 ? "Settled" : money(balance)), () -> {
                dialog.dismiss();
                showPersonDebits(name, lines);
            });
        });
        dialog.show();
    }

    private void showPersonDebits(String person, List<OwedLine> lines) {
        var labels = new String[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            long due = line.expense().people.due(line.share());
            labels[i] = expenseTitle(line.expense()) + "\n" + (due == 0 ? "Settled" : money(CategorySplit.rupees(due)) + " outstanding");
        }
        PrivacyDialog.builder(this).setTitle(person).setItems(labels, (view, choice) -> {
            var line = lines.get(choice);
            showRepayments(line.expense(), line.share(), this::showOwed);
        }).setNegativeButton(R.string.ui_button_back_76900f, (view, choice) -> showOwed()).setOnCancelListener(view -> showOwed()).show();
    }

    private void showRepayments(Ledger.Message item, PeopleSplit.Share share, Runnable back) {
        var panel = column();
        panel.setPadding(dp(20), 0, dp(20), dp(12));
        var scroll = new ScrollView(this);
        scroll.addView(panel);
        text(panel, expenseTitle(item), 15, INK, true);
        long due = item.people.due(share);
        text(panel, money(CategorySplit.rupees(due)) + " outstanding", 17, PINE, true);
        var editor = PrivacyDialog.builder(this).setTitle(share.name() + " · Repayments").setView(scroll)
            .setNegativeButton(R.string.ui_button_back_76900f, (view, choice) -> back.run()).setOnCancelListener(view -> back.run()).create();
        if (due > 0 && item.people.repayments().size() < PeopleSplit.MAX_PAYMENTS) {
            button(panel, "Record manual repayment", () -> manualRepayment(item, share, due, editor, back));
            var matches = PeopleSplit.suggestions(messages, item, share, usedRepaymentSms(), 5);
            if (!matches.isEmpty()) {
                text(panel, "Possible repayment SMS", 15, INK, true);
                for (var sms : matches) {
                    button(panel, money(sms.transaction().amount) + "  ·  " + expenseTitle(sms), () ->
                        confirmRepaymentSms(item, share, sms, editor, back));
                }
            }
        }
        for (var saved : item.people.repayments()) {
            if (!saved.person().equals(PeopleSplit.key(share.name()))) continue;
            var row = card(panel, SURFACE);
            text(row, money(CategorySplit.rupees(saved.paise())) + " · " + (saved.smsKey() == null ? "Manual" : "Matched SMS")
                + " · " + MESSAGE_DATE.format(Instant.ofEpochMilli(saved.date()).atZone(zone)), 14, INK, true);
            control(row, "Remove repayment", false, "chip", () ->
                PrivacyDialog.builder(this).setTitle(R.string.ui_title_remove_repayment_bd0353)
                    .setMessage("The amount will be owed again." + (saved.smsKey() == null ? ""
                        : " The linked credit returns to its original classification."))
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_remove_c3812f, (view, choice) -> {
                        var next = new ArrayList<>(item.people.repayments());
                        next.remove(saved);
                        savePeople(item, new PeopleSplit.Plan(item.people.shares(), next), editor, back, "Repayment removed.");
                    }).show());
        }
        editor.show();
    }

    private void manualRepayment(Ledger.Message item, PeopleSplit.Share share, long due, AlertDialog editor, Runnable back) {
        var fields = column();
        fields.setPadding(dp(20), 0, dp(20), dp(12));
        var amount = splitInput("Amount in ₹", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        fields.addView(amount);
        var dialog = PrivacyDialog.builder(this).setTitle("Record repayment from " + share.name()).setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_record_bfdd51, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                long paise = enteredPaise(amount.getText().toString().trim());
                if (paise <= 0 || paise > due) {
                    amount.setError("Enter more than zero, up to " + money(CategorySplit.rupees(due)) + ".");
                    return;
                }
                dialog.dismiss();
                recordRepayment(item, new PeopleSplit.Repayment(PeopleSplit.key(share.name()), paise,
                    Math.max(item.date, System.currentTimeMillis()), null), editor, back);
            } catch (ArithmeticException | IllegalArgumentException error) {
                amount.setError("Enter a valid amount in rupees.");
            }
        });
    }

    private void confirmRepaymentSms(Ledger.Message item, PeopleSplit.Share share, Ledger.Message credit,
            AlertDialog editor, Runnable back) {
        PrivacyDialog.builder(this).setTitle("Confirm repayment from " + share.name() + "?")
            .setMessage(money(credit.transaction().amount) + " will reduce the amount owed and be classified as a repayment.\n\n"
                + credit.body)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_confirm_eebdd2, (view, choice) -> {
                String smsKey = CategoryReview.fingerprint(credit);
                if (!messages.contains(credit) || usedRepaymentSms().contains(smsKey)) {
                    toast("This SMS is already linked or unavailable.");
                    return;
                }
                recordRepayment(item, new PeopleSplit.Repayment(PeopleSplit.key(share.name()),
                    CategorySplit.paise(credit.transaction().amount), credit.date, smsKey), editor, back);
            }).show();
    }

    private void recordRepayment(Ledger.Message item, PeopleSplit.Repayment payment, AlertDialog editor, Runnable back) {
        var repayments = new ArrayList<>(item.people.repayments());
        repayments.add(payment);
        savePeople(item, new PeopleSplit.Plan(item.people.shares(), repayments), editor, back, "Repayment recorded.");
    }

    private void finishCategoryEdit(InboxData data, Runnable returnToList) {
        finishCategoryEdit(data, returnToList, false, null);
    }

    private void finishCategoryEdit(InboxData data, Runnable returnToList, boolean deferRender, Ledger.Message editedMessage) {
        setInbox(data);
        if (deferRender) {
            pendingUnderlyingRefresh = true;
        } else {
            render();
        }
        toast("Spending category saved.");
        if (returnToList != null) returnToList.run();
    }

    private double ratio(BigDecimal amount, BigDecimal whole) {
        return whole.signum() == 0 ? 0 : amount.divide(whole, 8, java.math.RoundingMode.HALF_UP).doubleValue();
    }

    private String signedMoney(BigDecimal value) {
        return MoneyFormat.signedCompact(value);
    }

    private String money(BigDecimal value) {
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

    private String smsActionLabel() {
        if (!BuildConfig.PHONE_SMS) return "Import bank SMS file";
        if (canReadSms()) return "Refresh from phone";
        return BuildConfig.FINANCE_ONLY ? "Connect bank SMS" : "Connect phone SMS";
    }

    private void clearBankSms() {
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
        boolean full = archiveReady;
        boolean preview = demo;
        ZoneId z = zone;
        long insightsScope = scopeEpoch(CACHE_INSIGHTS, targetMonth);
        long accountsScope = scopeEpoch(CACHE_ACCOUNTS, null);
        long balanceHistoryScope = scopeEpoch(CACHE_BALANCE_HISTORY, targetMonth);
        YearMonth activityCacheMonth = full ? null : targetMonth;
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
        knownMonths.add(targetMonth);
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
                            targetMonth, knownMonths, rows, journal, adjusted, cachedLedger, activeStore, full, preview, z);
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

    private String inboxCountText() {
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

    private final class InboxData {
        final List<Ledger.Message> items;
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
            this.deleted = deletedMessages;
            this.adjusted = adjustments;
            this.finance = nextDaily;
            var financialItems = !financialMessagesCache.isEmpty() || items.isEmpty()
                ? financialMessagesCache
                : ParsedSmsIndex.filterFinancial(items);
            this.financial = financialItems;
            long nowMs = System.currentTimeMillis();
            var rules = store != null && !demo ? store.allPayeeRules() : PayeeRule.fromDaily(nextDaily);
            var spending = SpendingLedger.build(financialItems, nextDaily, adjusted, rules, null, null, true, zone, nowMs);
            this.totals = new TreeMap<>();
            for (var r : spending.allRows()) {
                if (!r.countsAsSpend(nowMs)) continue;
                var period = YearMonth.from(Instant.ofEpochMilli(r.message().date).atZone(zone));
                var buckets = totals.computeIfAbsent(period, k -> new HashMap<>());
                r.categoryPaise().forEach((k, paise) -> buckets.merge(k, CategorySplit.rupees(paise), BigDecimal::add));
            }
            this.analytics = MonthAnalytics.index(financialItems, zone, adjusted, nextDaily);
            this.balances = cardPayLinksChanged(MainActivity.this.daily, nextDaily)
                ? BankBalances.history(financialItems, zone, nextDaily)
                : MainActivity.this.bankBalances;
            this.cards = MainActivity.this.cardAccounts;
            this.plan = PaydayPlan.today(nextDaily, financialItems, adjusted, LocalDate.now(zone), zone, balances);
            this.derived = MainActivity.this.derivedRows;
            this.spending = spending;
        }

        InboxData(Archive.State state, FinanceAdjustments adjusted, DailyLedger finance) {
            var projection = new FinancialProjection(state, adjusted, finance, store, demo, zone);
            this.items = projection.items;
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

    private static boolean cardPayLinksChanged(DailyLedger prev, DailyLedger next) {
        if (prev == next) return false;
        var keys = new HashSet<String>();
        if (prev != null) for (String k : prev.keys()) if (k.startsWith("cardpayacct:")) keys.add(k);
        if (next != null) for (String k : next.keys()) if (k.startsWith("cardpayacct:")) keys.add(k);
        for (String k : keys) {
            String a = prev == null ? "" : prev.get(k);
            String b = next == null ? "" : next.get(k);
            if (!a.equals(b)) return true;
        }
        return false;
    }


    private void withFullArchive(Runnable action) {
        if (archiveReady || demo || store == null) {
            action.run();
            return;
        }
        var activeStore = store;
        runBackground(() -> new InboxData(activeStore.read()), data -> {
            setInbox(data);
            archiveReady = true;
            action.run();
        });
    }

    DailyScreen dailyScreen() { return new DailyScreen(this, zone, month, messages, adjustments, daily); }

    void saveDaily(java.util.function.UnaryOperator<DailyLedger> update, Runnable done) {
        saveDailyInternal(update, done, false, null);
    }

    void saveDailyDeferred(java.util.function.UnaryOperator<DailyLedger> update, Runnable done) {
        saveDailyInternal(update, done, true, null);
    }

    private record DailySaveResult(InboxData inbox, HomeSummaryCodec.Summary summary, DailyLedger journal,
                                   DeductionsModel.Prepared deductions) {}

    private void saveDailyInternal(java.util.function.UnaryOperator<DailyLedger> update, Runnable done,
                                   boolean deferRender, Ledger.Message editedMessage) {
        if (busy || taskQueue.stream().anyMatch(QueuedTask::userInitiated) || (!archiveReady && !summaryReady) || demo) {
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
                if (full && dailySaveAffectsCommitments(previousJournal, nextDaily)) {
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

    private static boolean dailySaveAffectsCommitments(DailyLedger prev, DailyLedger next) {
        var keys = new HashSet<>(prev.keys());
        keys.addAll(next.keys());
        for (String key : keys) {
            if (!Objects.equals(prev.get(key), next.get(key))) {
                if (key.startsWith("commit") || key.startsWith("expectedemi:") || key.startsWith("emipaid:")
                        || key.startsWith("manualbill:") || key.startsWith("paid:") || key.startsWith("billmatch:")
                        || key.startsWith("due") || key.startsWith("payday:") || key.startsWith("cardpayacct:")
                        || key.startsWith("salaryov:")) {
                    return true;
                }
            }
        }
        return false;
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

    void warmMonthMerchantsOffMain(List<Ledger.Message> msgs, long startMs, long endMs) {
        if (store != null && !demo) store.warmMonthMerchants(msgs, startMs, endMs);
    }

    private Set<String> usedRepaymentSms() {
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
        int autoCount = 0;
        for (var r : data.derived) {
            if (r.categorySource() != null && !AutoCategorizer.SOURCE_USER.equals(r.categorySource())
                    && !AutoCategorizer.SOURCE_RULE.equals(r.categorySource())) {
                autoCount++;
            }
        }
        final int finalAuto = autoCount;
        final long capturedRevision = WorkbenchStore.revision();
        final long capturedInboxRevision = WorkbenchStore.inboxRevision();
        maintenanceWorker.execute(() -> {
            if (capturedRevision != WorkbenchStore.revision() || capturedInboxRevision != WorkbenchStore.inboxRevision()) return;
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

    private void setInbox(InboxData data) {
        if (data.items.isEmpty() || demo) {
            preparedCache.clear();
            invalidateForDelta(WorkbenchStore.DirtyDelta.GLOBAL);
        } else {
            syncExternalDirtyDelta();
        }
        appliedInboxRevision = WorkbenchStore.inboxRevision();
        messages = data.items;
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

    private void choose(int action, boolean create) {
        if (busy) { toast("Please Wait Until the Current Task Finishes."); return; }
        if (!archiveReady) { toast("Loading Inbox… Please Try Again."); return; }
        Intent intent = new Intent(create ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(create ? "application/octet-stream" : "*/*");
        if (create) intent.putExtra(Intent.EXTRA_TITLE, "sms-workbench-" + LocalDate.now() + ".swb");
        startActivityForResult(intent, action);
    }

    @Override protected void onActivityResult(int action, int result, Intent data) {
        super.onActivityResult(action, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        whenUnlocked(() -> {
            if (action == FORECAST_MODEL) {
                installForecastModel(() -> getContentResolver().openInputStream(uri));
                return;
            }
            if (action == STATEMENT_CSV) { previewStatement(uri); return; }
            if (action == BACKUP_FOLDER) {
                scheduleBackups(uri, data.getFlags());
            } else if (action == IMPORT) {
                ingest(() -> readXml(uri));
            } else if (action == RESTORE || action == BACKUP) {
                passphrase(action, uri);
            }
        });
    }

    private void previewStatement(Uri uri) {
        var existing=messages;
        run(() -> {
            try(var stream=getContentResolver().openInputStream(uri)) {
                if(stream==null) throw new IOException("Cannot read statement.");
                return StatementCsv.preview(new InputStreamReader(new ByteArrayInputStream(Archive.readBounded(stream)),StandardCharsets.UTF_8),existing,zone);
            }
        }, rows -> {
            boolean[] chosen=new boolean[rows.size()];
            String[] labels=new String[rows.size()];
            for(int i=0;i<rows.size();i++) {
                var r=rows.get(i); var m=r.entry();
                labels[i]=r.status()+" · "+DailyLedger.vendor(m)+" · "+money(m.transaction().amount)+" · "+Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
            }
            PrivacyDialog.builder(this).setTitle(R.string.ui_title_statement_preview_select_missing_entries_33edfe)
                .setMultiChoiceItems(labels,chosen,(dialog,index,checked)->{
                    if(checked && !rows.get(index).status().equals("Missing")) {
                        ((AlertDialog)dialog).getListView().setItemChecked(index,false); chosen[index]=false;
                    }
                }).setNegativeButton(R.string.ui_button_cancel_19766e,null).setPositiveButton(R.string.ui_button_import_selected_c1a5a5,(dialog,w)->{
                    var entries=new ArrayList<Ledger.Message>();
                    for(int i=0;i<chosen.length;i++) if(chosen[i] && rows.get(i).status().equals("Missing")) entries.add(rows.get(i).entry());
                    if(!entries.isEmpty()) run(()->new InboxData(store.appendStatement(entries)), result->{setInbox(result);render();toast("Statement imported.");});
                }).show();
        });
    }

    private void scheduleBackups(Uri folder, int granted) {
        var fields = column();
        var key = secret("Backup passphrase (12+ characters)");
        var again = secret("Repeat passphrase");
        fields.addView(key);
        fields.addView(again);
        text(fields, "Workbench uses this passphrase to create and verify a new encrypted file in the chosen folder.", 14, MUTED, false);
        var dialog = PrivacyDialog.builder(this).setTitle(R.string.ui_title_enable_scheduled_backups_adcf06).setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_enable_5342e0, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String passphrase = key.getText().toString();
            if (passphrase.length() < 12 || !passphrase.contentEquals(again.getText())) {
                again.setError("Enter the same passphrase twice, with at least 12 characters.");
                return;
            }
            dialog.dismiss();
            run(() -> {
                int mode = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                if ((granted & mode) != mode) throw new IOException("Choose a folder that allows reading and writing.");
                getContentResolver().takePersistableUriPermission(folder, mode);
                try { ScheduledBackups.configure(this, folder, passphrase); }
                catch (Exception error) {
                    getContentResolver().releasePersistableUriPermission(folder, mode);
                    throw error;
                }
                return true;
            }, ignored -> { toast("Daily encrypted backups enabled."); render(); });
        });
    }

    private void passphrase(int action, Uri uri) {
        boolean exporting = action == BACKUP;
        var fields = column();
        EditText first = secret(exporting ? "New passphrase (12+ characters)" : "Backup passphrase");
        fields.addView(first);
        EditText confirm = secret("Repeat passphrase");
        if (exporting) fields.addView(confirm);
        var dialog = PrivacyDialog.builder(this).setTitle(exporting ? "Encrypt backup" : "Unlock backup")
            .setView(fields).setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_continue_31fbef, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String password = first.getText().toString();
            if (password.isEmpty() || (exporting && password.length() < 12)) {
                first.setError("Enter a passphrase of at least 12 characters for a new backup."); return;
            }
            if (exporting && !password.contentEquals(confirm.getText())) {
                confirm.setError("Passphrases differ."); return;
            }
            char[] key = password.toCharArray();
            dialog.dismiss();
            if (exporting) {
                run(() -> {
                    try {
                        byte[] file = Vault.encrypt(store.readForBackup().encode(), key);
                        try (var output = getContentResolver().openOutputStream(uri, "wt")) {
                            if (output == null) throw new IOException("Could not open the destination.");
                            output.write(file);
                        }
                        return true;
                    } finally {
                        Arrays.fill(key, '\0');
                    }
                }, success -> toast("Encrypted backup saved."));
            } else {
                run(() -> {
                    try (var input = getContentResolver().openInputStream(uri)) {
                        var backup = WorkbenchData.decode(Vault.decrypt(Archive.readBounded(input), key));
                        return new InboxData(store.restore(backup));
                    } finally {
                        Arrays.fill(key, '\0');
                    }
                }, result -> {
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
                });
            }
        }));
        dialog.show();
    }

    private void ingest(Task<List<Ledger.Message>> reader) {
        ingest(reader, "Messages loaded.", "No supported SMS messages found.", "Inbox");
    }

    private void ingest(Task<List<Ledger.Message>> reader, String success, String empty, String destination) {
        ingestArchive(() -> new Archive.State(reader.run(), Collections.emptySet()), success, empty, destination);
    }

    private void ingestArchive(Task<Archive.State> reader, String success, String empty, String destination) {
        if (busy || !archiveReady) return;
        var source = new Archive.State(demo ? Collections.emptyList() : messages, deletedMessages);
        run(() -> {
            var incoming = reader.run();
            if (BuildConfig.FINANCE_ONLY) incoming = BankSmsScope.filter(incoming);
            if (incoming.messages().isEmpty() && incoming.deleted().isEmpty()) throw new IOException(empty);
            var merged = Archive.merge(source, incoming);
            var data = new InboxData(merged);
            save(merged);
            return data;
        }, result -> {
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
        });
    }

    private List<Ledger.Message> readXml(Uri uri) throws Exception {
        byte[] bytes;
        try (var input = getContentResolver().openInputStream(uri)) { bytes = Archive.readBounded(input); }
        var parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        parser.setInput(new ByteArrayInputStream(bytes), null);
        var result = new ArrayList<Ledger.Message>();
        boolean rootFound = false;
        for (int event = parser.nextToken(); event != XmlPullParser.END_DOCUMENT; event = parser.nextToken()) {
            if (event == XmlPullParser.DOCDECL) throw new IOException("XML document declarations are unsupported.");
            if (event != XmlPullParser.START_TAG) continue;
            if (parser.getDepth() == 1) {
                if (!"smses".equals(parser.getName())) throw new IOException("Expected an SMS backup XML file.");
                rootFound = true;
            }
            if (parser.getDepth() != 2 || !"sms".equals(parser.getName())) continue;
            String sender = parser.getAttributeValue(null, "address");
            String body = parser.getAttributeValue(null, "body");
            if (sender == null || body == null) continue;
            int type = Integer.parseInt(parser.getAttributeValue(null, "type"));
            if (type != 1 && type != 2) continue;
            long date = Long.parseLong(parser.getAttributeValue(null, "date"));
            if (body.length() > 256 * 1024 || result.size() >= Archive.MAX_MESSAGES) {
                throw new IOException("SMS XML exceeds the archive limits.");
            }
            var message = new Ledger.Message(sender, body, date, type, false);
            if (!BuildConfig.FINANCE_ONLY || BankSmsScope.includes(message)) result.add(message);
        }
        if (!rootFound) throw new IOException("Expected an SMS backup XML file.");
        return result;
    }

    private void star(Ledger.Message item) {
        if (busy) return;
        if (demo) { item.starred = !item.starred; render(); return; }
        var updated = new ArrayList<>(messages);
        int index = updated.indexOf(item);
        if (index < 0) return;
        updated.set(index, new Ledger.Message(item.sender, item.body, item.date, item.type, !item.starred, item.categoryOverride, item.split, item.people));
        run(() -> { save(updated); return updated; }, result -> { messages = result; render(); });
    }

    private void save(List<Ledger.Message> data) throws Exception {
        save(new Archive.State(data, deletedMessages));
    }

    private void save(Archive.State data) throws Exception {
        store.putInbox(data);
    }

    private void openDemo() {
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
        render();
    }

    private void exitDemo() {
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
    private record QueuedTask(String label, boolean userInitiated, Runnable execute) {}
    private final ArrayDeque<QueuedTask> taskQueue = new ArrayDeque<>();
    private boolean taskRunning;

    private <T> void run(Task<T> task, java.util.function.Consumer<T> done) {
        run("Working...", task, done);
    }

    private <T> void run(String label, Task<T> task, java.util.function.Consumer<T> done) {
        enqueueTask(label, true, task, done);
    }

    private <T> void runBackground(Task<T> task, java.util.function.Consumer<T> done) {
        enqueueTask("", false, task, done);
    }

    private <T> void enqueueTask(String label, boolean userInitiated, Task<T> task, java.util.function.Consumer<T> done) {
        taskQueue.addLast(new QueuedTask(label, userInitiated, () -> {
            worker.execute(() -> {
                try {
                    T value = task.run();
                    runOnUiThread(() -> {
                        taskRunning = false;
                        busy = false;
                        updateBusyBar();
                        if (!isDestroyed()) done.accept(value);
                        drainTaskQueue();
                    });
                } catch (Exception error) {
                    runOnUiThread(() -> {
                        taskRunning = false;
                        busy = false;
                        loadingArchive = false;
                        freshnessState = "failed";
                        updateBusyBar();
                        if (!isDestroyed()) {
                            render();
                            if (userInitiated) {
                                String detail = error instanceof javax.crypto.AEADBadTagException
                                    ? "Wrong passphrase or damaged backup."
                                    : error instanceof IOException ? error.getMessage() : "Check the file format or connection and retry.";
                                PrivacyDialog.builder(this).setTitle(R.string.ui_title_could_not_complete_the_operation_3673c7)
                                    .setMessage(detail).setPositiveButton(R.string.ui_button_close_7d9eb7, null).show();
                            }
                        }
                        drainTaskQueue();
                    });
                }
            });
        }));
        drainTaskQueue();
    }

    private void drainTaskQueue() {
        if (taskRunning || taskQueue.isEmpty() || isDestroyed()) return;
        var next = taskQueue.removeFirst();
        taskRunning = true;
        busy = next.userInitiated();
        if (next.userInitiated()) busyLabel = next.label();
        updateBusyBar();
        next.execute().run();
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        tabWorker.shutdown();
        homeCardWorker.shutdown();
        warmWorker.shutdown();
        maintenanceWorker.shutdown();
        smsExecutor.shutdownNow();
        super.onDestroy();
    }

    private LinearLayout column() {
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
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setPadding(0, dp(5), 0, dp(5));
        container.addView(view);
        return view;
    }

    private int dim(int resId) {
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

    private GradientDrawable outlinedSurface() {
        var surface = shape(SURFACE, ThemeTokens.CARD_RADIUS);
        surface.setStroke(dp(1), OUTLINE);
        return surface;
    }

    private GradientDrawable shape(int color, int radius) {
        var surface = new GradientDrawable();
        surface.setColor(color);
        surface.setCornerRadius(dp(radius));
        return surface;
    }

    private RippleDrawable touchShape(int color, int radius) {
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

    private void styleControl(Button button, boolean selected, String style) {
        int background = selected ? theme.accentSurface() : theme.chip();
        int foreground = selected ? theme.textOnAccent() : theme.ink();
        if (style.equals("mint")) { background = MINT; foreground = MINT_INK; }
        if (style.equals("month")) { background = theme.surfaceRaised(); foreground = theme.ink(); }
        if (style.equals("nav")) { background = selected ? MINT : SURFACE; foreground = MINT_INK; }
        button.setBackground(touchShape(background, style.equals("chip") ? ThemeTokens.CHIP_RADIUS : 16));
        button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
            new int[]{MUTED, foreground}));
    }

    private EditText secret(String hint) {
        var input = new EditText(this);
        input.setHint(hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return input;
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
