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
    static final String[] TABS = {"Home", "Transactions", "Analytics", "Trips", "Accounts", "Settings"};
    static final int[] TAB_ICONS = {R.drawable.nav_home, R.drawable.nav_inbox, R.drawable.nav_spending,
        R.drawable.nav_trips, R.drawable.nav_accounts, R.drawable.nav_settings};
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
    private static final String CHATGPT_PACKAGE = "com.openai.chatgpt";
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
    private ModelSettings models;
    DirectModelSettings directModels;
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
    private String renderedDestination;
    private String page = "Home";
    private String filter = "All";
    private String query = "";
    private YearMonth month = YearMonth.now();
    private static final int RECENT_MESSAGES = 5;
    private static final int OLDER_PAGE = 35;
    private int visible = RECENT_MESSAGES;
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

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        selectIntentTab(getIntent());
        if (state != null) {
            page = state.getString("screen", page);
            showBalance = state.getBoolean("showBalance", true);
            month = YearMonth.parse(state.getString("month", month.toString()));
        }
        rules = new InboxRules(this);
        applyScreenshotPreference();
        models = new ModelSettings(this);
        directModels = new DirectModelSettings(this);
        phoneRegion = ContactNames.region(this);
        registerShortcuts();
        render();
        freshnessState = "updating";
        run("Loading Inbox...", () -> {
            long t0 = System.nanoTime();
            store = new WorkbenchStore(this);
            var data = store.read();
            long t1 = System.nanoTime();
            var inboxData = new InboxData(data);
            long t2 = System.nanoTime();
            android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                "startup_read=%.1fms inbox_data=%.1fms messages=%d",
                (t1 - t0) / 1e6, (t2 - t1) / 1e6, inboxData.items.size()));
            return inboxData;
        }, result -> {
            setInbox(result);
            archiveReady = true;
            freshnessState = "loaded";
            lastLoadedAt = System.currentTimeMillis();
            saveHomeSnapshot();
            render();
            openNoticeIfReady();
            runPendingWidgetAction();
            scheduleRecentSms();
            offerPhoneImport();
            startPlainMigrationIfNeeded();
            ensureParsedIndexIfNeeded();
        });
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
        if (!archiveReady || pendingWidgetAction == null) return;
        String action = pendingWidgetAction;
        pendingWidgetAction = null;
        if (PaydayWidgetRenderer.ACTION_SETUP_PAYDAY.equals(action)) whenUnlocked(this::paydayPlan);
        else if (PaydayWidgetRenderer.ACTION_CHECK_BEFORE_BUY.equals(action)) whenUnlocked(this::checkBeforeYouBuy);
    }

    private void openNoticeIfReady() {
        var intent=getIntent();
        var uri=intent.getData();
        if (!archiveReady || !FinanceAlerts.OPEN_SPENDING.equals(intent.getAction()) || uri==null
                || !"notice".equals(uri.getHost()) || uri.getPathSegments().size()!=2) return;
        intent.setData(null);
        var path=uri.getPathSegments();
        if ("pledge".equals(path.get(0))) {
            whenUnlocked(() -> openPledgeDialog(path.get(1)));
            return;
        }
        String suggestedCategory=uri.getQueryParameter("category");
        whenUnlocked(() -> run(() -> new InboxData(canReadSms()?store.syncNewSms():store.read()), data -> {
            setInbox(data);
            for(var message:messages) if(message.fingerprint().equals(path.get(1))){
                if ("paid".equals(path.get(0)) || "snooze".equals(path.get(0))) {
                    var bill = DueReminder.from(message,daily);
                    if (bill == null || bill.closed(daily)) return;
                    boolean paid = "paid".equals(path.get(0));
                    String label = paid ? (bill.paise() > 0 ? "Mark paid" : "Mark done") : "Snooze one day";
                    new AlertDialog.Builder(dialogContext()).setTitle(label + "?").setMessage(bill.label())
                        .setNegativeButton("Cancel",null).setPositiveButton(label,(dialog,which) ->
                            saveDaily(state -> paid ? state.with("paid:"+bill.id(),"1") :
                                state.with("snooze:"+bill.id(),Long.toString(java.time.ZonedDateTime.now(zone).plusDays(1).toInstant().toEpochMilli()))
                                    .with("notified:"+bill.id(),""), () -> getSystemService(android.app.NotificationManager.class).cancel("bill:"+bill.id(),717))).show();
                    return;
                }
                if("category".equals(path.get(0))) notificationCategory(message,suggestedCategory); else showMessage(message);
                return;
            }
            toast("Connect SMS or import this message to open the transaction.");
        }));
    }

    private void notificationCategory(Ledger.Message message, String suggested) {
        if (message.hasSplit() || message.hasPeople()) { editCategory(message); return; }
        var dialog = new android.app.Dialog(dialogContext());
        var panel = column();
        panel.setPadding(dp(20),dp(12),dp(20),dp(24));
        panel.setBackground(shape(SURFACE,20));
        text(panel,"Categorize",20,INK,true);
        String merchant = CategoryReview.merchant(message.body);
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
        if (PaydayWidget.OPEN.equals(intent.getAction())) { page = "Home"; return true; }
        if (PaydayWidgetRenderer.ACTION_SETUP_PAYDAY.equals(intent.getAction())) {
            page = "Home";
            pendingWidgetAction = PaydayWidgetRenderer.ACTION_SETUP_PAYDAY;
            return true;
        }
        if (PaydayWidgetRenderer.ACTION_CHECK_BEFORE_BUY.equals(intent.getAction())) {
            page = "Home";
            pendingWidgetAction = PaydayWidgetRenderer.ACTION_CHECK_BEFORE_BUY;
            return true;
        }
        if (UpiPaydayWidget.OPEN.equals(intent.getAction())) {
            page = "Daily";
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
            page = "Daily";
            expandedSpendingDay = LocalDate.now(zone);
            month = YearMonth.from(expandedSpendingDay);
            dailySearch = "";
            dailyMethod = "All methods";
            oldestFirst = false;
            dailyRows = 25;
            return true;
        }
        if (SpendingWidget.OPEN.equals(intent.getAction())) {
            page = "Analytics";
            month = YearMonth.now(zone);
            return true;
        }
        if (FinanceAlerts.OPEN_SPENDING.equals(intent.getAction())) {
            page = "Spending";
            month = YearMonth.now(zone);
            return true;
        }
        String tab = intent.getStringExtra(TAB_EXTRA);
        if ("Backup".equals(tab)) { page = "Backup"; return true; }
        if (tab == null || (!Arrays.asList(TABS).contains(tab) && !Arrays.asList("Inbox", "Offers", "Daily", "Spending").contains(tab))) return false;
        if ("Trips".equals(tab)) { whenUnlocked(this::openTrips); return true; }
        page = tab;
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

    private void render() {
        resolveTheme();
        String destination = page + (messagePage() ? Objects.toString(threadSender, "")
            : ("Spending".equals(page) || "Daily".equals(page)) ? month.toString() : "");
        int previousY = currentScroll != null && destination.equals(renderedDestination) ? currentScroll.getScrollY() : 0;
        renderedDestination = destination;
        inboxRows = null;
        inboxCount = null;
        selectionCount = null;
        deleteSelected = null;
        selectShown = null;
        busyBar = null;
        busyStatus = null;
        root = column();
        root.setFocusableInTouchMode(true);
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

        var header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(8), dp(16), dp(8));
        root.addView(header);
        var title = column();
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (demo) text(title, "Sample data", 12, MINT_INK, true);
        String heading = !offersPage() && messagePage() && threadSender != null ? "Conversation" : page;
        var screenTitle = text(title, heading, 29, INK, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) screenTitle.setAccessibilityHeading(true);
        if ("Home".equals(page)) {
            var alerts = control(header, "Alerts", false, "chip", () -> whenUnlocked(() -> startActivity(new Intent(this, AlertsActivity.class))));
            alerts.setContentDescription("Open alert center");
        }
        if (messagePage() && archiveReady) {
            var overflow = control(header, "⋮", false, "chip", () -> {});
            overflow.setTextSize(23);
            overflow.setContentDescription("More inbox actions");
            overflow.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
            overflow.setOnClickListener(view -> inboxActions(overflow));
        }

        busyBar = new LinearLayout(this);
        busyBar.setOrientation(LinearLayout.VERTICAL);
        busyBar.setPadding(dp(20), 0, dp(20), dp(6));
        busyStatus = new TextView(this);
        busyStatus.setTextSize(12);
        busyStatus.setTextColor(MUTED);
        busyStatus.setPadding(0, 0, 0, dp(4));
        busyBar.addView(busyStatus);
        var progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(PINE));
        busyBar.addView(progress, new LinearLayout.LayoutParams(-1, dp(4)));
        root.addView(busyBar);
        updateBusyBar();

        var scroll = new ScrollView(this);
        currentScroll = scroll;
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        var wrapper = new FrameLayout(this);
        scroll.addView(wrapper);
        content = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = Math.min(View.MeasureSpec.getSize(widthSpec), dp(680));
                super.onMeasure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), heightSpec);
            }
        };
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dim(R.dimen.page_padding_h), 0, dim(R.dimen.page_padding_h), dim(R.dimen.page_padding_v) + dp(8));
        wrapper.addView(content, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        switch (page) {
            case "Home": homeScreen(); break;
            case "Accounts": accountsScreen(); break;
            case "Balance history":
                button(content, "Back to Daily", () -> navigate("Daily"));
                balanceTrend();
                break;
            case "Analytics":
            case "Spending": spending(); break;
            case "Transactions": transactionsNavigation(); dailyMonitor(); break;
            case "Daily": transactionsNavigation(); dailyMonitor(); break;
            case "Settings": workbenchSettings(); break;
            case "Appearance": appearanceScreen(); break;
            case "Backup": backup(); break;
            default: if (threadSender == null) transactionsNavigation(); inbox();
        }
        if (previousY != 0) scroll.post(() -> scroll.scrollTo(0, previousY));

        var divider = new View(this);
        divider.setBackgroundColor(OUTLINE);
        root.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        var navigation = new LinearLayout(this);
        navigation.setBackgroundColor(SURFACE);
        navigation.setPadding(dp(2), dp(4), dp(2), dp(5));
        root.addView(navigation);
        for (int i = 0; i < TABS.length; i++) navigationTab(navigation, TABS[i], TAB_ICONS[i]);
    }

    private void navigationTab(LinearLayout navigation, String destination, int iconResource) {
        boolean selected = page.equals(destination)
            || ("Transactions".equals(destination) && (messagePage() || "Daily".equals(page)))
            || ("Analytics".equals(destination) && "Spending".equals(page))
            || ("Settings".equals(destination) && ("Appearance".equals(page) || "Backup".equals(page)));
        var tab = column();
        tab.setGravity(Gravity.CENTER);
        tab.setMinimumHeight(dp(60));
        tab.setPadding(dp(4), dp(3), dp(4), 0);
        tab.setBackground(touchShape(selected ? PALE : SURFACE, 16));
        var layout = new LinearLayout.LayoutParams(0, -1, 1);
        layout.setMargins(dp(1), 0, dp(1), 0);
        navigation.addView(tab, layout);
        var icon = new ImageView(this);
        icon.setImageResource(iconResource);
        icon.setColorFilter(selected ? PINE : MUTED);
        tab.addView(icon, new LinearLayout.LayoutParams(dp(21), dp(21)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var label = text(tab, "Transactions".equals(destination) ? "Activity" : destination,
            11, selected ? PINE : MUTED, selected);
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
        render();
        scheduleRecentSms();
    }

    private void openTrips() {
        if (busy) { toast("Please wait for the current change to finish."); return; }
        beforeTrips = WorkbenchStore.revision();
        inboxBeforeTrips = WorkbenchStore.inboxRevision();
        reloadAfterTrips = true;
        startActivity(new Intent(this, TripActivity.class));
    }

    private void transactionsNavigation() {
        var row = new LinearLayout(this);
        content.addView(row);
        splitControl(row, "Daily", "Daily".equals(page) || "Transactions".equals(page), () -> navigate("Daily"));
        splitControl(row, BuildConfig.FINANCE_ONLY ? "Bank SMS" : "SMS", "Inbox".equals(page), () -> navigate("Inbox"));
        if (!BuildConfig.FINANCE_ONLY) splitControl(row, "Offers", offersPage(), () -> navigate("Offers"));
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
        if (!archiveReady) {
            var loading = card(content, SURFACE);
            text(loading, "Opening your inbox…", 16, MUTED, false);
            return;
        }
        if (messages.isEmpty()) {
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
        for (var item : messages) {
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
            button(rows, "Load older messages", () -> { visible += OLDER_PAGE; showRows(rows); });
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
        contact.setHint("Sender name or number");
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
            from.setText("Start date");
            through.setText("End date");
            styleControl(from, false, "chip");
            styleControl(through, false, "chip");
        });
        var dateError = text(fields, "End date must be on or after the start date.", 13, EXPENSE_BAR, true);
        dateError.setVisibility(View.GONE);
        dateError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        var numbers = new CheckBox(this);
        numbers.setText("Contains a copyable number");
        numbers.setChecked(inboxFilter.hasNumber());
        numbers.setMinimumHeight(dp(48));
        fields.addView(numbers);
        fields.setFocusableInTouchMode(true);

        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Advanced filters").setView(scroll)
            .setNeutralButton("Reset", (view, choice) -> applyInboxFilters(InboxFilter.DEFAULT))
            .setNegativeButton("Cancel", null).setPositiveButton("Apply", null).create();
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
        new AlertDialog.Builder(dialogContext()).setTitle("Delete " + quantity + "?")
            .setMessage("Workbench will remove these messages from its inbox and reports. Original texts stay in your phone’s SMS app." + consequences)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete", (dialog, choice) -> deleteMessages(keys, quantity)).show();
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

    private String sender(Ledger.Message message) { return senderName(message.sender); }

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
        new AlertDialog.Builder(dialogContext()).setTitle(senderName(sender)).setItems(options, (dialog, which) -> {
            String property = props[which];
            rules.set(property, id, !rules.on(property, id));
            render();
        }).setMessage(null).setNegativeButton("Workbench only", null).show();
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
        if ("Balance history".equals(page)) { navigate("Daily"); }
        else if ("Backup".equals(page) || "Appearance".equals(page)) { page = "Settings"; render(); }
        else if (messagePage() && selecting) {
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
        new AlertDialog.Builder(dialogContext()).setTitle("Show saved contact names")
            .setMessage("Workbench matches SMS numbers to phone contacts on this device. Contact names stay out of spending reports and backups.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue", (dialog, choice) ->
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
    private String dailyMethod = "All methods";
    private boolean oldestFirst;
    private int dailyRows = 25;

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
        search.setHint("Merchant, category or SMS");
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
        order.setText("Oldest dates first");
        fields.addView(order);
        new AlertDialog.Builder(dialogContext()).setTitle("Search and filter transactions").setView(fields)
            .setNegativeButton("Cancel", null).setNeutralButton("Clear", (dialog, which) -> {
                dailySearch = ""; dailyMethod = options[0]; oldestFirst = false; dailyRows = 25; render();
            }).setPositiveButton("Apply", (dialog, which) -> {
                dailySearch = search.getText().toString().trim();
                dailyMethod = options[picker.getSelectedItemPosition()];
                oldestFirst = order.isChecked();
                dailyRows = 25;
                render();
            }).show();
    }

    private String movementCategory(MonthAnalytics.Movement movement) {
        if (movement.creditCategory() != null) return movement.creditCategory();
        var message = movement.message();
        var names = daily.allocations(adjustments, message).keySet();
        return names.isEmpty() ? daily.displayName(Ledger.category(message))
            : names.stream().map(daily::displayName).collect(java.util.stream.Collectors.joining(" · "));
    }

    private record DayTotals(BigDecimal income, BigDecimal other, BigDecimal expenses) {
        static DayTotals from(List<MonthAnalytics.Movement> rows) {
            var income = BigDecimal.ZERO;
            var other = BigDecimal.ZERO;
            var expenses = BigDecimal.ZERO;
            for (var row : rows) {
                String credit = row.creditCategory();
                if (credit == null) expenses = expenses.add(row.amount());
                else if ("Unclassified credits".equals(credit) || "Repayments".equals(credit)) other = other.add(row.amount());
                else income = income.add(row.amount());
            }
            return new DayTotals(income, other, expenses);
        }
        BigDecimal net() { return income.add(other).subtract(expenses); }
    }

    private void reportedDayBalances(LinearLayout host, LocalDate day) {
        var account = selectedHistory();
        if (!showBalance || account == null) return;
        BigDecimal opening = null;
        BigDecimal closing = null;
        for (var point : account.points()) {
            if (point.day().isAfter(day)) break;
            if (!point.snapshot().dailyReport()) continue;
            if (point.day().equals(day.minusDays(1))) opening = point.snapshot().amount();
            if (point.day().equals(day)) closing = point.snapshot().amount();
        }
        var balances = new StringJoiner(" · ");
        if (opening != null) balances.add("Opening " + money(opening));
        if (closing != null) balances.add("Closing " + money(closing));
        if (balances.length() > 0) text(host, balanceAccountLabel(account) + " · " + balances, 12, MUTED, false);
    }

    private void dailyMonitor() {
        if (!archiveReady) {
            moneyLoadingPlaceholders();
            return;
        }
        var summary = card(content, DEEP);
        monthNavigation(summary);
        var data = analytics.getOrDefault(month, new MonthAnalytics());
        text(summary, money(data.total.expenses), 32, Color.WHITE, true);
        text(summary, "SMS-detected spending · " + data.expenseByDay.size() + " days with spending", 13, ON_DEEP, false);

        var tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(tools);
        text(tools, "Day by day", 19, INK, true).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (!bankBalances.isEmpty() && showBalance)
            inboxIcon(tools, R.drawable.nav_spending, "Daily balance trend", false, this::selectBalanceTrend);
        boolean activeFilter = !dailySearch.isEmpty() || !"All methods".equals(dailyMethod) || oldestFirst;
        inboxIcon(tools, R.drawable.inbox_filter, "Search, filter and sort", activeFilter, this::editDailyFilters);
        if (activeFilter) {
            var filters = new StringJoiner(" · ");
            if (!dailySearch.isEmpty()) filters.add(dailySearch);
            if (!"All methods".equals(dailyMethod)) filters.add(dailyMethod);
            if (oldestFirst) filters.add("Oldest first");
            text(content, filters.toString(), 13, MUTED, false);
        }
        var today = LocalDate.now(zone);
        int latest = month.equals(YearMonth.from(today)) ? today.getDayOfMonth() : month.lengthOfMonth();
        boolean filtered = !dailySearch.isEmpty() || !"All methods".equals(dailyMethod);
        String query = dailySearch.toLowerCase(Locale.ROOT);
        var repayments = new java.util.HashMap<LocalDate, List<CardAccounts.Charge>>();
        for (var account : cardAccounts) {
            for (var payment : account.payments()) {
                var message = payment.message();
                var date = Trip.time(message, zone).instant().atZone(zone).toLocalDate();
                if (!YearMonth.from(date).equals(month)) continue;
                if (!"All methods".equals(dailyMethod) && !dailyMethod.equals(paymentMethod(message))) continue;
                String label = "Credit card repayment " + account.id().issuer() + " " + message.body;
                if (!label.toLowerCase(Locale.ROOT).contains(query)) continue;
                repayments.computeIfAbsent(date, ignored -> new ArrayList<>()).add(payment);
            }
        }
        boolean found = false;
        for (int offset = 0; offset < latest; offset++) {
            int number = oldestFirst ? offset + 1 : latest - offset;
            var day = month.atDay(number);
            var movements = data.movementsByDay.getOrDefault(number, Collections.emptyList());
            var dayPayments = repayments.getOrDefault(day, Collections.emptyList());
            if (filtered) {
                var matches = new ArrayList<MonthAnalytics.Movement>();
                for (var movement : movements) {
                    var message = movement.message();
                    if (!"All methods".equals(dailyMethod) && !dailyMethod.equals(paymentMethod(message))) continue;
                    String searchable = message.body + " " + sender(message) + " " + movementCategory(movement);
                    if (searchable.toLowerCase(Locale.ROOT).contains(query)) matches.add(movement);
                }
                movements = matches;
                if (movements.isEmpty() && dayPayments.isEmpty()) continue;
            }
            found = true;
            var totals = DayTotals.from(movements);
            boolean expanded = day.equals(expandedSpendingDay);
            var dayCard = card(content, SURFACE);
            dayCard.setPadding(dp(12), dp(6), dp(12), dp(8));
            var row = financeRow(dayCard, day.format(DateTimeFormatter.ofPattern("EEE, d MMM")) + (expanded ? " ▴" : " ▾"),
                "Net cash flow", signedMoney(totals.net()));
            row.setPadding(0, dp(2), 0, dp(2));
            ((TextView) row.getChildAt(1)).setTextColor(totals.net().signum() == 0 ? MUTED
                : totals.net().signum() > 0 ? theme.income() : theme.expense());
            row.setFocusable(true);
            row.setOnClickListener(view -> {
                expandedSpendingDay = expanded ? null : day;
                dailyRows = 25;
                render();
            });
            var figures = new StringJoiner(" · ").add("Income " + money(totals.income()))
                .add("Expenses " + money(totals.expenses()));
            if (totals.other().signum() > 0) figures.add("Other credits " + money(totals.other()));
            text(dayCard, figures.toString(), 12, MUTED, false);
            reportedDayBalances(dayCard, day);
            if (!dayPayments.isEmpty()) {
                var paid = dayPayments.stream().map(CardAccounts.Charge::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                text(dayCard, "Credit card repayments  −" + money(paid), 13, MUTED, false);
            }
            if (expanded) {
                if (!movements.isEmpty() || dayPayments.isEmpty()) dailyTransactions(dayCard, movements);
                for (var payment : dayPayments) {
                    var message = payment.message();
                    var rowPayment = financeRow(dayCard, "Credit card repayment",
                        "Card ••" + TransactionParties.cardSuffix(message.body) + " · " + transactionWhen(message),
                        "−" + money(payment.amount()));
                    rowPayment.setOnClickListener(view -> showMessage(message));
                }
            }
        }
        if (!found) text(content, "No matching transactions", 14, MUTED, false);
    }

    private void selectBalanceTrend() { navigate("Balance history"); }

    private boolean showBalance = true;
    private int balanceRange = 30;
    private final Set<String> expandedAccounts = new HashSet<>();
    private boolean donutView;

    private void homeScreen() {
        var snapshot = GateActivity.pinEnabled(this) ? null : HomeSnapshot.read(this);
        if (importingSms) importProgressCard();
        freshnessBanner(snapshot);
        if (!archiveReady) {
            if (snapshot != null) renderHomeSnapshot(snapshot);
            else loadingCards();
            return;
        }
        if (new NotificationPreferences(this).feature("home",true) && homePlan != null) {
            var payday = card(content, DEEP);
            AwarenessCards.home(payday,theme,homePlan);
            button(payday, "Edit Payday Plan", this::paydayPlan);
        }
        var stats = analytics.getOrDefault(month, new MonthAnalytics());
        var period = card(content, SURFACE);
        text(period, month.format(MONTH_TITLE) + " · SMS Detected", 16, INK, true);
        var metrics = new LinearLayout(this);
        period.addView(metrics);
        summaryMetric(metrics, "Income", stats.total.income, stats.incomeCount, theme.income());
        summaryMetric(metrics, "Expenses", stats.total.expenses, stats.expenseCount, theme.expense());
        var previous = analytics.get(month.minusMonths(1));
        if (previous != null && month.isBefore(YearMonth.now(zone))
                && hasPeriodBounds(stats, month) && hasPeriodBounds(previous, month.minusMonths(1))) {
            text(period, "Previous month · Income " + money(previous.total.income)
                + " · Expenses " + money(previous.total.expenses), 12, MUTED, false);
        }
        if (!demo && new NotificationPreferences(this).feature("review",true))
            button(content, "Review Uncategorized Spending", this::bulkReview);
        if (!demo) {
            int autoCount = 0;
            for (var r : derivedRows) {
                if (r.categorySource() != null && !AutoCategorizer.SOURCE_USER.equals(r.categorySource())
                        && !AutoCategorizer.SOURCE_RULE.equals(r.categorySource())) {
                    autoCount++;
                }
            }
            if (autoCount > 0) {
                button(content, "Categorized Automatically · " + autoCount + (autoCount == 1 ? " Item" : " Items"),
                    this::bulkReview);
            }
        }
        if (!demo) mindfulGoalsCard();
        if (messages.isEmpty() && !demo && !BuildConfig.FINANCE_ONLY) button(content, "Try Sample Data", this::openDemo);
        var actions = new LinearLayout(this);
        content.addView(actions);
        splitControl(actions, "Payments", false, () -> dailyScreen().reminders());
        splitControl(actions, "Reports", false, this::openMonthlyReport);
        var hero = card(content, SURFACE);
        var heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(heading);
        var history = selectedHistory();
        boolean estimated = history != null && history.estimate().movements() > 0;
        text(heading, estimated ? "Estimated Balance" : "Available Balance", 16, INK, true)
            .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (history == null) {
            text(hero, "No balance SMS detected", 18, MUTED, true);
            control(hero, smsActionLabel(), true, "mint", this::connectSms);
        } else {
            inboxIcon(heading, showBalance ? R.drawable.balance_hide : R.drawable.balance_show,
                showBalance ? "Hide balance" : "Show balance", false, () -> { showBalance = !showBalance; render(); });
            text(hero, showBalance ? money(history.estimate().amount()) : "₹ ••••••", 22, INK, true);
            if (bankBalances.size() > 1) control(hero, balanceAccountLabel(history) + "  ▾", false, "chip", this::chooseBalanceAccount);
            else text(hero, balanceAccountLabel(history), 14, INK, false);
            text(hero, currentBalanceTimestamp(history), 12, INK, false);
        }
        if (!BuildConfig.FINANCE_ONLY && !demo) supportReminder();
        if (history != null && showBalance) {
            var trend = card(content, SURFACE);
            text(trend, "Daily balance trend", 17, INK, true);
            var filters = new LinearLayout(this);
            trend.addView(filters);
            for (int range : new int[]{7, 30, 90}) {
                var chip = splitControl(filters, range + "D", balanceRange == range,
                    () -> { balanceRange = range; render(); });
                chip.setContentDescription(range + " days");
                chip.setSelected(balanceRange == range);
            }
            var until = history.points().get(history.points().size() - 1).day();
            var from = until.minusDays(balanceRange - 1L);
            var points = new ArrayList<BankBalances.Point>();
            for (var point : history.points()) if (!point.day().isBefore(from)) points.add(point);
            drawBalanceChart(trend, points, from, until, PINE, OUTLINE);
            text(trend, "SMS-reported snapshots · " + from.format(MESSAGE_DATE) + " to " + until.format(MESSAGE_DATE),
                12, MUTED, false);
        }
        var totals = spendingByMonth.getOrDefault(month, Collections.emptyMap());
        if (!totals.isEmpty()) categoryChart(new SpendingReport(month, totals, null, messages, zone, adjustments));
        derivedInsightsCard();
    }

    private void derivedInsightsCard() {
        var rows = derivedRows;
        if (rows == null || rows.isEmpty()) return;
        var cardView = card(content, SURFACE);
        text(cardView, "Derived insights", 18, INK, true);
        var cmp = DerivedInsights.compareMonths(rows, month, zone);
        if (cmp.previousPaise() > 0) {
            String dir = cmp.deltaPercent() >= 0 ? "+" + cmp.deltaPercent() + "%" : cmp.deltaPercent() + "%";
            financeRow(cardView, "Month comparison", "vs " + month.minusMonths(1).format(MONTH_SHORT) + " (" + Trip.money(cmp.previousPaise()) + ")", dir);
        }
        var nw = DerivedInsights.netWorth(bankBalances, cardAccounts);
        financeRow(cardView, "Net worth estimate", "Bank " + Trip.money(nw.bankPaise()) + " · Card " + Trip.money(nw.cardOutstandingPaise()), Trip.money(nw.netPaise()));
        var inc = DerivedInsights.detectIncome(rows, zone);
        if (inc.medianMonthlyPaise() > 0) {
            financeRow(cardView, "Detected income", "Typical payday: day " + inc.typicalDay(), Trip.money(inc.medianMonthlyPaise()));
        }
        var top = DerivedInsights.topMerchants(rows, month, zone, 5);
        if (!top.isEmpty()) {
            text(cardView, "Top merchants", 15, INK, true);
            for (var tm : top) {
                financeRow(cardView, tm.merchant(), tm.count() + (tm.count() == 1 ? " purchase" : " purchases"), Trip.money(tm.totalPaise()));
            }
        }
        for (var cap : DerivedInsights.merchantCaps(rows, daily, month, zone)) {
            financeRow(cardView, "Cap · " + cap.merchant(), Trip.money(cap.spentPaise()) + " of " + Trip.money(cap.capPaise()),
                cap.over() ? "Over cap" : "On track");
        }
        String habit = DerivedInsights.habitTimeInsight(rows, LocalDate.now(zone), zone);
        if (!habit.isEmpty()) {
            text(cardView, habit, 13, MUTED, false);
        }
        button(cardView, "Set merchant cap", () -> {
            var panel = column();
            var mInput = planInput(panel, "Merchant name", "", InputType.TYPE_CLASS_TEXT);
            var cInput = planInput(panel, "Monthly cap ₹", "", InputType.TYPE_CLASS_NUMBER);
            new AlertDialog.Builder(dialogContext()).setTitle("Merchant group cap").setView(panel)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    String key = DailyLedger.key(mInput.getText().toString().trim());
                    BigDecimal cap = PaydayPlan.amount(cInput.getText().toString().trim());
                    if (key.isEmpty()) return;
                    saveDaily(state -> state.with("merchantcap:" + key, cap.signum() > 0 ? cap.toPlainString() : ""),
                        () -> toast("Merchant cap updated."));
                }).show();
        });
    }

    private void mindfulGoalsCard() {
        var today = LocalDate.now(zone);
        var financial = ParsedSmsIndex.filterFinancial(messages);
        int streak = MindfulGoals.noSpendStreak(financial, today, zone);
        long goalPaise = CategorySplit.paise(PaydayPlan.amount(daily.get("payday:goal")));
        long skippedPaise = WaitListStore.skippedTotalPaise(this);
        var challenge = MindfulGoalStore.activeChallenge(this);
        var cardView = card(content, SURFACE);
        text(cardView, "Goals & challenges", 17, INK, true);
        if (goalPaise > 0) {
            text(cardView, "Savings to protect: " + Trip.money(goalPaise), 14, INK, false);
        }
        if (skippedPaise > 0) {
            text(cardView, "Skipped purchases saved: " + Trip.money(skippedPaise), 14, theme.income(), true);
        }
        if (challenge != null) {
            int done = MindfulGoals.challengeCompletedDays(challenge, financial, today, zone);
            text(cardView, challenge.label() + " · Day " + done + " of " + challenge.targetDays(), 14, PINE, true);
        }
        if (streak > 0) {
            text(cardView, "No-spend streak: " + streak + (streak == 1 ? " day" : " days"), 13, MUTED, false);
        }
        String milestone = MindfulGoals.milestoneLabel(goalPaise, skippedPaise, streak);
        if (!milestone.isEmpty()) {
            text(cardView, "★ " + milestone, 14, theme.income(), true);
        }
        var row = new LinearLayout(this);
        cardView.addView(row);
        splitControl(row, challenge == null ? "Start no-spend challenge" : "Change challenge", false, () -> {
            String[] names = {"1 day", "Weekend (2 days)", "1 week (7 days)", "Clear challenge"};
            String[] kinds = {"day", "weekend", "week", ""};
            int[] days = {1, 2, 7, 0};
            new AlertDialog.Builder(dialogContext()).setTitle("No-spend challenge")
                .setItems(names, (d, which) -> {
                    if (days[which] == 0) MindfulGoalStore.clearChallenge(this);
                    else MindfulGoalStore.startChallenge(this, kinds[which], today, days[which]);
                    render();
                }).setNegativeButton("Close", null).show();
        });
    }

    private void bulkReview() {
        var rows = messages;
        var journal = daily;
        var adjusted = adjustments;
        run(() -> new ReviewBatch(rows,journal,adjusted), batch -> new BulkReview(this,batch,journal).open());
    }

    private SharedPreferences supportPreferences() {
        return getSharedPreferences("support_reminders", MODE_PRIVATE);
    }

    private void supportReminder() {
        var preferences = supportPreferences();
        if (!preferences.getBoolean("enabled", true)) return;
        long now = System.currentTimeMillis();
        long next = preferences.getLong("eligible_at", 0);
        long visibleUntil = preferences.getLong("visible_until", 0);
        if (next == 0) {
            preferences.edit().putLong("eligible_at", now + java.time.Duration.ofDays(7).toMillis()).apply();
            return;
        }
        if (now >= next) {
            visibleUntil = now + java.time.Duration.ofDays(1).toMillis();
            preferences.edit().putLong("visible_until", visibleUntil)
                .putLong("eligible_at", now + java.time.Duration.ofDays(30).toMillis()).apply();
        }
        if (now >= visibleUntil) return;

        var reminder = card(content, SURFACE);
        text(reminder, "Support SMS Workbench", 17, INK, true);
        text(reminder, "If Workbench helps you make sense of your spending, an optional contribution helps fund Android compatibility updates and fixes.",
            14, MUTED, false);
        var actions = new LinearLayout(this);
        reminder.addView(actions);
        splitControl(actions, "Support", false, () -> {
            dismissSupportReminder(preferences, reminder);
            new AlertDialog.Builder(dialogContext())
                .setTitle("Support SMS Workbench")
                .setItems(new String[]{"Buy me a coffee", "UPI"}, (dialog, option) -> {
                    if (option == 0) openCoffee();
                    else openUpiSupport();
                })
                .setNegativeButton("Close", null)
                .show();
        });
        splitControl(actions, "Maybe later", false, () -> dismissSupportReminder(preferences, reminder));
    }

    private void dismissSupportReminder(SharedPreferences preferences, View reminder) {
        preferences.edit().remove("visible_until").apply();
        reminder.setVisibility(View.GONE);
    }

    private boolean hasPeriodBounds(MonthAnalytics report, YearMonth period) {
        return report.movementsByDay.containsKey(1) && report.movementsByDay.containsKey(period.lengthOfMonth());
    }

    private void placeholderBlock(LinearLayout parent, int widthDp, int heightDp, int bottomDp) {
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
        if ("loaded".equals(freshnessState)) {
            var chip = text(content, "✓ Updated Just Now", 12, theme.income(), true);
            chip.setBackground(shape(SURFACE, 999));
            chip.setPadding(dp(10), dp(4), dp(10), dp(4));
            chip.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
            return;
        }
        if (snapshot != null || archiveReady) {
            var chip = text(content, "Updating · Showing Numbers From " + timeLabel, 12, MUTED, true);
            chip.setBackground(shape(SURFACE, 999));
            chip.setPadding(dp(10), dp(4), dp(10), dp(4));
            chip.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        }
    }

    private void retryRefresh() {
        freshnessState = "updating";
        render();
        run("Refreshing...", () -> {
            if (store == null) store = new WorkbenchStore(this);
            return new InboxData(canReadSms() ? store.syncNewSms() : store.read());
        }, result -> {
            setInbox(result);
            archiveReady = true;
            freshnessState = "loaded";
            lastLoadedAt = System.currentTimeMillis();
            saveHomeSnapshot();
            render();
        });
    }

    private String importCardTitle = "Reading your SMS";

    private void ensureParsedIndexIfNeeded() {
        if (demo || store == null) return;
        worker.execute(() -> {
            if (store.parsedIndexNeedsRebuild(daily, adjustments, messages.size())) {
                store.rebuildParsedIndex(messages, daily, adjustments, zone);
            }
        });
    }

    private void startPlainMigrationIfNeeded() {
        if (demo || store == null || !store.needsPlainMigration() || importingSms) return;
        worker.execute(() -> {
            try {
                store.migrateLegacyEncryptedToPlain(new WorkbenchStore.MigrationProgress() {
                    @Override public void onProgress(int processed, int total) {
                        runOnUiThread(() -> {
                            importingSms = true;
                            importCardTitle = "Optimizing local storage";
                            importProcessed = processed;
                            importTotal = total;
                            if (!isDestroyed() && "Home".equals(page)) render();
                        });
                    }
                    @Override public boolean isPaused() { return importPaused; }
                });
            } catch (Exception ignored) {
                // Legacy decode fallback remains active; migration resumes next launch.
            } finally {
                runOnUiThread(() -> {
                    importingSms = false;
                    importPaused = false;
                    importCardTitle = "Reading your SMS";
                    if (!isDestroyed() && "Home".equals(page)) render();
                });
            }
        });
    }

    private void importProgressCard() {
        var cardView = card(content, SURFACE);
        var head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        cardView.addView(head);
        text(head, importCardTitle, 16, INK, true).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        int pct = importTotal > 0 ? Math.min(100, Math.round(importProcessed * 100f / importTotal)) : 0;
        text(head, pct + "%", 15, PINE, true);
        var bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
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
            ? fmt.format(importProcessed) + " of " + fmt.format(importTotal) + " messages"
            : fmt.format(importProcessed) + " messages read";
        var row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        cardView.addView(row);
        var info = column();
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        text(info, countText, 13, INK, true);
        text(info, "You can keep using the app", 12, MUTED, false);
        control(row, importPaused ? "Resume" : "Pause", false, "chip", () -> {
            importPaused = !importPaused;
            render();
        });
    }

    private void renderHomeSnapshot(HomeSnapshot snap) {
        var hero = card(content, SURFACE);
        text(hero, (snap.estimated() ? "Estimated balance · " : "Available balance · ") + snap.accountLabel(), 14, MUTED, true);
        text(hero, snap.balanceText(), 28, INK, true);
        String subtitle = importingSms
            ? "Partial results · Based on " + java.text.NumberFormat.getIntegerInstance().format(importProcessed) + " SMS"
            : (snap.estimated() ? "Estimated · " : "") + "Updated " + snap.formattedTime(zone);
        text(hero, subtitle, 12, MUTED, false);

        var stats = card(content, SURFACE);
        var row = new LinearLayout(this);
        stats.addView(row);
        var sCol = column();
        sCol.setPadding(dp(6), dp(4), dp(6), dp(4));
        row.addView(sCol, new LinearLayout.LayoutParams(0, -2, 1));
        text(sCol, "Spent", 12, MUTED, false);
        shrinkSingleLine(text(sCol, snap.spentText(), 16, theme.expense(), true), 16, 10);
        var iCol = column();
        iCol.setPadding(dp(6), dp(4), dp(6), dp(4));
        row.addView(iCol, new LinearLayout.LayoutParams(0, -2, 1));
        text(iCol, "Income", 12, MUTED, false);
        shrinkSingleLine(text(iCol, snap.incomeText(), 16, theme.income(), true), 16, 10);
        var tCol = column();
        tCol.setPadding(dp(6), dp(4), dp(6), dp(4));
        row.addView(tCol, new LinearLayout.LayoutParams(0, -2, 1));
        text(tCol, "Transactions", 12, MUTED, false);
        shrinkSingleLine(text(tCol, Integer.toString(snap.transactionCount()), 16, INK, true), 16, 10);

        if (snap.uncategorizedCount() > 0 && !snap.uncategorizedText().isEmpty()) {
            var uncat = card(content, 0xFF3A2D18);
            text(uncat, snap.uncategorizedText() + " to categorize", 15, 0xFFF5C451, true);
            text(uncat, snap.uncategorizedCount() + " items waiting", 12, MUTED, false);
        }

        var actions = new LinearLayout(this);
        content.addView(actions);
        splitControl(actions, "Payments", false, () -> dailyScreen().reminders());
        splitControl(actions, "Reports", false, this::openMonthlyReport);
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
        HomeSnapshot.save(this, acct, bal, est, stats.total.expenses, stats.total.income, txCount, BigDecimal.ZERO, 0);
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

    private void loadingCards() {
        text(content, "Getting your numbers...", 13, MUTED, false);
        var hero = card(content, SURFACE);
        hero.setContentDescription("Loading financial data");
        placeholderBlock(hero, 150, 14, 10);
        placeholderBlock(hero, 190, 28, 10);
        placeholderBlock(hero, 120, 12, 4);

        var stats = card(content, SURFACE);
        var statRow = new LinearLayout(this);
        stats.addView(statRow);
        for (int i = 0; i < 3; i++) {
            var col = column();
            statRow.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
            placeholderBlock(col, 56, 12, 6);
            placeholderBlock(col, 74, 18, 2);
        }

        var actionRow = new LinearLayout(this);
        actionRow.setPadding(0, dp(10), 0, dp(10));
        content.addView(actionRow);
        for (int i = 0; i < 4; i++) {
            var wrap = column();
            wrap.setGravity(Gravity.CENTER_HORIZONTAL);
            actionRow.addView(wrap, new LinearLayout.LayoutParams(0, -2, 1));
            var circle = new View(this);
            circle.setBackground(shape(PALE, 22));
            wrap.addView(circle, new LinearLayout.LayoutParams(dp(44), dp(44)));
        }

        var cats = card(content, SURFACE);
        for (int i = 0; i < 3; i++) placeholderBlock(cats, i == 0 ? 180 : i == 1 ? 230 : 150, 14, 10);
    }

    private void moneyLoadingPlaceholders() {
        var summary = card(content, DEEP);
        placeholderBlock(summary, 140, 14, 8);
        placeholderBlock(summary, 170, 24, 4);
        var chips = new LinearLayout(this);
        chips.setPadding(0, dp(8), 0, dp(8));
        content.addView(chips);
        for (String label : new String[]{"All", "UPI", "Card", "Cash", "Bank"}) {
            splitControl(chips, label, "All".equals(label), () -> {});
        }
        for (int i = 0; i < 4; i++) {
            var rowCard = card(content, SURFACE);
            placeholderBlock(rowCard, 160, 14, 8);
            placeholderBlock(rowCard, 210, 12, 2);
        }
    }

    private void insightsLoadingPlaceholders() {
        var chart = card(content, SURFACE);
        placeholderBlock(chart, 160, 16, 12);
        placeholderBlock(chart, -1, 110, 8);
        for (int r = 0; r < 2; r++) {
            var row = new LinearLayout(this);
            content.addView(row);
            for (int c = 0; c < 2; c++) {
                var tile = card(row, SURFACE);
                tile.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                placeholderBlock(tile, 80, 12, 8);
                placeholderBlock(tile, 100, 20, 4);
            }
        }
    }

    private void summaryMetric(LinearLayout row, String label, BigDecimal amount, int count, int color) {
        var metric = column();
        metric.setPadding(dp(6), dp(4), dp(6), dp(4));
        row.addView(metric, new LinearLayout.LayoutParams(0, -2, 1));
        var heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        metric.addView(heading);
        var direction = new ImageView(this);
        direction.setImageResource("Income".equals(label) ? R.drawable.trip_down : R.drawable.trip_up);
        direction.setColorFilter(color);
        direction.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        heading.addView(direction, new LinearLayout.LayoutParams(dp(16), dp(16)));
        text(heading, label, 13, MUTED, true).setPadding(dp(4), 0, 0, 0);
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            direction.setTranslationY(dp("Income".equals(label) ? -3 : 3));
            direction.animate().translationY(0).setDuration(190).start();
        }
        shrinkSingleLine(text(metric, money(amount), 19, color, true), 19, 11);
        text(metric, count + (count == 1 ? " transaction" : " transactions"), 12, MUTED, false);
    }

    private void shrinkSingleLine(TextView view, int maxSp, int minSp) {
        view.setMaxLines(1);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setAutoSizeTextTypeUniformWithConfiguration(minSp, maxSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    }

    private void openMonthlyReport() {
        var totals = spendingByMonth.getOrDefault(month, Collections.emptyMap());
        var previous = spendingByMonth.get(month.minusMonths(1));
        monthlyStatistics(new SpendingReport(month, totals, previous == null ? null : Ledger.total(previous),
            messages, zone, adjustments));
    }

    private BankBalances.History selectedHistory() {
        if (bankBalances.isEmpty()) return null;
        for (var history : bankBalances) if (balanceAccountLabel(history).equals(selectedBalanceAccount)) return history;
        return bankBalances.get(0);
    }

    private void chooseBalanceAccount() {
        var labels = new String[bankBalances.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = balanceAccountLabel(bankBalances.get(i));
        new AlertDialog.Builder(dialogContext()).setTitle("Choose bank account")
            .setSingleChoiceItems(labels, Arrays.asList(labels).indexOf(balanceAccountLabel(selectedHistory())), (dialog, which) -> {
                selectedBalanceAccount = labels[which];
                dialog.dismiss();
                render();
            }).setNegativeButton("Cancel", null).show();
    }

    private String balanceTimestamp(BankBalances.Snapshot balance) {
        return balance.asOf() != null ? "Balance as of " + balance.asOf().format(DateTimeFormatter.ofPattern("d MMM yyyy"))
            : "SMS received " + DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").format(Instant.ofEpochMilli(balance.received()).atZone(zone));
    }

    private String currentBalanceTimestamp(BankBalances.History history) {
        var estimate = history.estimate();
        if (estimate.movements() == 0) return balanceTimestamp(history.latest());
        return "From " + estimate.movements() + (estimate.movements() == 1 ? " transaction SMS" : " transaction SMS messages")
            + " after the bank balance · "
            + TRANSACTION_TIME.format(Instant.ofEpochMilli(estimate.updated()).atZone(zone));
    }

    private void accountsScreen() {
        if (!archiveReady) { loadingCards(); return; }
        if (bankBalances.isEmpty() && cardAccounts.isEmpty()) {
            var empty = card(content, SURFACE);
            text(empty, "No supported account or card SMS found", 18, INK, true);
            button(empty, smsActionLabel(), this::connectSms);
            return;
        }
        button(content, showBalance ? "Hide balances" : "Show balances", () -> { showBalance = !showBalance; render(); });
        for (var history : bankBalances) {
            var balance = history.latest();
            String title = balanceAccountLabel(history);
            var account = card(content, SURFACE);
            var head = new LinearLayout(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            account.addView(head);
            var icon = new ImageView(this);
            icon.setImageResource(R.drawable.nav_accounts);
            icon.setColorFilter(PINE);
            head.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
            var name = text(head, title, 16, INK, true);
            name.setPadding(dp(10), 0, 0, 0);
            if (history.estimate().movements() > 0) text(account, "Estimated balance", 13, MUTED, true);
            text(account, showBalance ? money(history.estimate().amount()) : "₹ ••••••", 25, INK, true);
            text(account, currentBalanceTimestamp(history), 13, MUTED, false);
            if (showBalance && history.points().size() > 1) {
                var points = history.points();
                var change = balance.amount().subtract(points.get(points.size() - 2).snapshot().amount());
                text(account, "Since previous report · " + (change.signum() < 0 ? "−" : "+") + money(change.abs()),
                    13, change.signum() < 0 ? theme.expense() : theme.income(), true);
            }
            if (showBalance) button(account, expandedAccounts.contains(title) ? "Hide history" : "Balance and transaction history", () -> {
                if (!expandedAccounts.add(title)) expandedAccounts.remove(title);
                render();
            });
            if (showBalance && expandedAccounts.contains(title)) {
                var until = history.points().get(history.points().size() - 1).day();
                var from = until.minusDays(29);
                var points = new ArrayList<BankBalances.Point>();
                for (var point : history.points()) if (!point.day().isBefore(from)) points.add(point);
                drawBalanceChart(account, points, from, until, PINE, OUTLINE);
                for (var point : points) financeRow(account, point.day().format(MESSAGE_DATE), "Reported balance", money(point.snapshot().amount()));
                accountTransactions(account, balance);
            }
        }
        if (!cardAccounts.isEmpty()) {
            text(content, "Credit Card Center", 19, INK, true);
            var hidden = new ArrayList<CardAccounts.Id>();
            for (var account : cardAccounts) {
                if (cardPrefs().getBoolean("hidden:" + account.id(), false)) hidden.add(account.id());
                else creditCard(account);
            }
            if (!hidden.isEmpty()) button(content, "Restore hidden cards (" + hidden.size() + ")", () -> {
                String[] names = hidden.stream().map(id -> id.issuer() + " •••• " + id.lastFour()).toArray(String[]::new);
                new AlertDialog.Builder(this).setTitle("Choose a card to restore").setItems(names, (d, i) -> {
                    cardPrefs().edit().remove("hidden:" + hidden.get(i)).apply();
                    SpendingWidget.refresh(this);
                    render();
                }).show();
            });
        }
    }

    private android.content.SharedPreferences cardPrefs() {
        return getSharedPreferences("card_settings", MODE_PRIVATE);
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
        var scroll = new ScrollView(this);
        scroll.addView(form);
        var dialog = new AlertDialog.Builder(this).setTitle("Billing cycle and limit").setView(scroll)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).show();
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
            SpendingWidget.refresh(this);
            dialog.dismiss();
            render();
        });
    }

    private void creditCard(CardAccounts.Account cardAccount) {
        var account = card(content, SURFACE);
        var head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        account.addView(head);
        var icon = new ImageView(this);
        icon.setImageResource(R.drawable.trip_card);
        icon.setColorFilter(PINE);
        head.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        String title = cardAccount.id().issuer() + " · •••• " + cardAccount.id().lastFour();
        text(head, title, 16, INK, true).setPadding(dp(10), 0, 0, 0);
        text(account, cardAccount.credit() ? "Credit card" : "Payment card", 13, MUTED, false);
        var id = cardAccount.id();
        boolean configured = cardPrefs().contains("close:" + id);
        String limitSetting = cardPrefs().getString("limit:" + id, "");
        var billing = CardBillingSummary.from(cardAccount, LocalDate.now(zone), zone, configured,
            cardPrefs().getInt("close:" + id, 19), cardPrefs().getInt("due:" + id, 8), limitSetting);
        var cycle = billing.cycle();
        String period = cycle == null ? YearMonth.now(zone).format(MONTH_TITLE)
            : cycle.start().format(MESSAGE_DATE) + " – " + cycle.end().format(MESSAGE_DATE);
        text(account, "Detected spending · " + period, 13, MUTED, true);
        text(account, showBalance ? debitText(billing.spending()) : "₹ ••••••", 24, theme.expense(), true);
        if (billing.ccSafeToSpend() != null) {
            financeRow(account, "Safe to spend on CC", money(billing.ccSafeToSpend()) + " / day",
                billing.daysLeftInCycle() + " days left in cycle · Max limit " + money(billing.limit()));
        }
        button(account, "Billing cycle", () -> configureCard(id));
        button(account, "Hide card", () -> new AlertDialog.Builder(this).setTitle("Remove card from Accounts?")
            .setMessage("Expense history stays available. You can restore this card from Accounts.")
            .setNegativeButton("Cancel", null).setPositiveButton("Hide", (dialog, which) -> {
                cardPrefs().edit().putBoolean("hidden:" + id, true).apply();
                SpendingWidget.refresh(this);
                render();
            }).show());
        if (!showBalance) return;

        if (cardAccount.available() == null && cardAccount.outstanding() == null && cardAccount.statement() == null)
            text(account, "No card balance reported in SMS", 13, MUTED, false);

        cardBalance(account, "Outstanding · reported", cardAccount.outstanding());
        if (cardAccount.statement() != null) {
            var bill = cardAccount.statement();
            cardBalance(account, CardAccounts.isBillOffer(bill.source().body) ? "EMI Offer · Quoted Bill Amount" : "Card Statement · Billed Amount", bill);
            BigDecimal paidSince = billing.paid() != null ? billing.paid()
                : CardAccounts.paymentsSince(cardAccount, Instant.ofEpochMilli(bill.source().date).atZone(zone).toLocalDate(), LocalDate.now(zone), zone);
            BigDecimal estRemaining = billing.paid() != null ? billing.remaining()
                : bill.amount().subtract(paidSince).max(BigDecimal.ZERO);
            financeRow(account, "Paid Since Statement", "Detected card repayments", money(paidSince));
            financeRow(account, "Estimated Bill Remaining", "After detected repayments", money(estRemaining));
            if (configured) {
                text(account, "Bill Due · Scheduled " + billing.paymentDue(), 13, MUTED, false);
            }
        }
        String limit = cardPrefs().getString("limit:" + id, "");
        if (!limit.isEmpty() && cardAccount.statement() != null) {
            var estimate = CardAccounts.estimate(cardAccount, new BigDecimal(limit),
                cardPrefs().getInt("close:" + id, 19), zone, LocalDate.now(zone));
            financeRow(account, "Estimated available credit", "Calculated " + LocalDateTime.now(zone).format(TRANSACTION_TIME) + " · assumed close " + estimate.closing(), money(estimate.available()));
            text(account, estimate.fromSnapshot() ? "Based on the latest bank credit snapshot and subsequent SMS activity."
                : "Based on the statement and subsequent SMS purchases, repayments and posted refunds.", 13, MUTED, false);
            text(account, "SMS coverage may be incomplete.", 13, MUTED, false);
        }
        cardBalance(account, "Last bank-reported credit", cardAccount.available());
        if (!cardAccount.payments().isEmpty()) {
            String historyKey = "repayments:" + id;
            button(account, expandedAccounts.contains(historyKey) ? "Hide repayment history" : "Repayment history", () -> {
                if (!expandedAccounts.add(historyKey)) expandedAccounts.remove(historyKey);
                render();
            });
            if (expandedAccounts.contains(historyKey)) {
        for (var payment : cardAccount.payments().subList(0, Math.min(10, cardAccount.payments().size()))) {
            var row = financeRow(account, "Payment received", transactionWhen(payment.message()), "+" + money(payment.amount()));
            row.setOnClickListener(v -> showMessage(payment.message()));
        }
            }
        }
        if (cardAccount.recent().isEmpty() && cardAccount.statement() == null && cardAccount.payments().isEmpty()) return;
        String key = "card:" + title;
        button(account, expandedAccounts.contains(key) ? "Hide Card Activity" : "Card Activity", () -> {
            if (!expandedAccounts.add(key)) expandedAccounts.remove(key);
            render();
        });
        if (expandedAccounts.contains(key)) {
            BigDecimal opening = cardAccount.statement() == null ? BigDecimal.ZERO : cardAccount.statement().amount();
            if (opening.signum() > 0) {
                financeRow(account, "Opening Balance", "Previous usage after statement", "−" + money(opening));
            }
            for (var payment : cardAccount.payments()) {
                var row = financeRow(account, "Payment Received", transactionWhen(payment.message()), "+" + money(payment.amount()));
                ((TextView) row.getChildAt(1)).setTextColor(theme.income());
                row.setOnClickListener(view -> showMessage(payment.message(), payment.amount()));
            }
            for (var charge : cardAccount.recent()) {
                var message = charge.message();
                var row = financeRow(account, DailyLedger.vendor(message), transactionWhen(message), "−" + money(charge.amount()));
                ((TextView) row.getChildAt(1)).setTextColor(theme.expense());
                row.setOnClickListener(view -> showMessage(message, charge.amount()));
            }
            BigDecimal closing = opening.subtract(billing.paid()).add(billing.spending());
            String closingText = closing.signum() > 0 ? "−" + money(closing)
                : closing.signum() < 0 ? "+" + money(closing.abs()) : money(BigDecimal.ZERO);
            var closingRow = financeRow(account, "Closing Balance", "Opening − repayments + new spending", closingText);
            ((TextView) closingRow.getChildAt(1)).setTextColor(closing.signum() > 0 ? theme.expense() : theme.income());
        }
    }

    private void cardBalance(LinearLayout account, String label, CardAccounts.Balance balance) {
        if (balance == null) return;
        var row = financeRow(account, label, "SMS received " + TRANSACTION_TIME.format(
            Instant.ofEpochMilli(balance.source().date).atZone(zone)), money(balance.amount()));
        row.setOnClickListener(view -> showMessage(balance.source()));
    }

    private void accountTransactions(LinearLayout host, BankBalances.Snapshot account) {
        text(host, "Recent matched transactions", 15, INK, true);
        String label = account.bank() + " · •••• " + account.account();
        int count = 0;
        for (var message : messages) {
            if (message.transaction() == null || message.transaction().kind == FinanceSms.Kind.BILL
                    || !label.equals(BankBalances.accountLabel(message))) continue;
            var transaction = message.transaction();
            String merchant = CategoryReview.merchant(message.body);
            var row = financeRow(host, merchant.isEmpty() ? sender(message) : merchant,
                transaction.kind.label + " · " + paymentMethod(message), money(transaction.amount));
            row.setOnClickListener(view -> showMessage(message));
            if (++count == 10) break;
        }
        if (count == 0) text(host, "No transactions matched to this account", 13, MUTED, false);
    }

    private void drawBalanceChart(LinearLayout host, List<BankBalances.Point> points, LocalDate from, LocalDate until, int accent, int grid) {
        var chart = new BalanceChart(this, points, from, until, accent, grid, point ->
            toast(point.day().format(MESSAGE_DATE) + " · " + money(point.snapshot().amount())));
        host.addView(chart, new LinearLayout.LayoutParams(-1, dp(132)));
    }

    private String balanceAccountLabel(BankBalances.History history) {
        var balance = history.latest();
        return balance.bank() + (balance.account().isEmpty() ? "" : " · •••• " + balance.account());
    }

    private void balanceTrend() {
        var panel = card(content, SURFACE);
        text(panel, "Daily balance trend", 20, INK, true);
        if (bankBalances.isEmpty() || !showBalance) return;
        var labels = new String[bankBalances.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = balanceAccountLabel(bankBalances.get(i));
        int index = Math.max(0, Arrays.asList(labels).indexOf(selectedBalanceAccount));
        if (labels.length > 1) button(panel, labels[index] + "  ▾", () ->
            new AlertDialog.Builder(dialogContext()).setTitle("Choose bank account").setSingleChoiceItems(labels, index, (dialog, which) -> {
                selectedBalanceAccount = labels[which];
                dialog.dismiss();
                render();
            }).setNegativeButton("Cancel", null).show());
        else text(panel, labels[index], 14, MUTED, false);

        var points = new ArrayList<BankBalances.Point>();
        BankBalances.Point beforeMonth = null;
        for (var point : bankBalances.get(index).points()) {
            if (point.day().isBefore(month.atDay(1))) beforeMonth = point;
            else if (YearMonth.from(point.day()).equals(month)) points.add(point);
        }
        if (points.isEmpty()) {
            text(panel, "No reported balances this month", 14, MUTED, false);
            return;
        }
        drawBalanceChart(panel, points, month.atDay(1), month.atEndOfMonth(), PINE, OUTLINE);
        var axis = new LinearLayout(this);
        panel.addView(axis);
        text(axis, month.atDay(1).format(MESSAGE_DATE), 12, MUTED, false)
            .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        text(axis, month.atEndOfMonth().format(MESSAGE_DATE), 12, MUTED, false);
        text(panel, "Dots mark SMS-reported balances. Changes are since the previous report.", 12, MUTED, false);
        BankBalances.Point prior = beforeMonth;
        for (var point : points) {
            String detail = "First reported balance";
            if (prior != null) {
                var change = point.snapshot().amount().subtract(prior.snapshot().amount());
                String period = prior.day().equals(point.day().minusDays(1)) ? "since yesterday"
                    : "since " + prior.day().format(MESSAGE_DATE);
                detail = (change.signum() < 0 ? "Down " + money(change.abs()) : change.signum() > 0
                    ? "Up " + money(change) : "No change") + " " + period;
            }
            financeRow(panel, point.day().format(MESSAGE_DATE), detail, money(point.snapshot().amount()));
            prior = point;
        }
    }

    private void dailyTransactions(LinearLayout parent, List<MonthAnalytics.Movement> movements) {
        if (movements.isEmpty()) {
            text(parent, "No detected income or expenses", 14, MUTED, false);
            return;
        }
        for (var movement : movements.subList(0, Math.min(dailyRows, movements.size()))) {
            var message = movement.message();
            boolean credit = movement.creditCategory() != null;
            var parties = TransactionParties.from(message, credit);
            var line = new View(this);
            line.setBackgroundColor(OUTLINE);
            parent.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
            var row = column();
            parent.addView(row);
            row.setPadding(dp(2), dp(5), dp(2), dp(5));
            row.setMinimumHeight(dp(48));
            row.setBackground(touchShape(SURFACE, 10));
            row.setFocusable(true);
            var heading = new LinearLayout(this);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(heading);
            text(heading, credit ? "From " + parties.fromLabel() : "To " + parties.toLabel(), 15, INK, true)
                .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            var value = text(heading, (credit ? "+" : "−") + money(movement.amount()), 15,
                credit ? theme.income() : theme.expense(), true);
            value.setGravity(Gravity.END);
            value.setPadding(dp(8), dp(5), 0, dp(5));
            value.setMaxWidth(dp(145));
            text(row, credit ? "To " + parties.toLabel() : "From " + parties.fromLabel(), 13, MUTED, false)
                .setPadding(0, 0, 0, 0);
            text(row, transactionWhen(message) + " · Via " + paymentMethod(message), 12, MUTED, false)
                .setPadding(0, dp(3), 0, 0);
            text(row, movementCategory(movement), 12, MUTED, false).setPadding(0, dp(3), 0, dp(3));
            row.setOnClickListener(view -> showMessage(message, movement.amount()));
        }
        if (movements.size() > dailyRows) button(parent, "Show more transactions", () -> { dailyRows += 25; render(); });
    }

    private String transactionWhen(Ledger.Message message) {
        var time = Trip.time(message, zone);
        return (time.received() ? "SMS received " : "") + TRANSACTION_TIME.format(time.instant().atZone(zone));
    }

    private LinearLayout financeRow(LinearLayout host, String title, String detail, String amount) {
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
        var panel = column();
        int numeric = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
        String curBal = daily.get("payday:balance");
        if (curBal.isEmpty()) {
            BigDecimal autoB = PaydayWidget.autoBalance(messages, zone);
            if (autoB.signum() > 0) curBal = autoB.stripTrailingZeros().toPlainString();
        }
        var balance = planInput(panel,"Available balance now ₹",curBal,numeric);
        var target = planInput(panel,"Savings to protect ₹",daily.get("payday:goal"),numeric);
        var income = planInput(panel,"Monthly take-home income ₹ (optional)",daily.get("payday:income"),numeric);
        text(panel,"Work time uses 160 working hours per month.",13,MUTED,false);
        var bills = planInput(panel,"Other confirmed bills before payday ₹",daily.get("payday:bills"),numeric);

        String curDate = daily.get("payday:date");
        if (curDate.isEmpty()) {
            LocalDate autoD = PaydayWidget.autoPayday(messages, LocalDate.now(zone), zone);
            curDate = autoD.toString();
        }
        var date = planInput(panel,"Next payday (YYYY-MM-DD)",curDate,InputType.TYPE_CLASS_DATETIME);
        var cardBudget = planInput(panel,"Card cycle budget ₹ (optional)",daily.get("payday:card_budget"),numeric);
        var upiShare = planInput(panel,"UPI share % (optional, e.g. 68)",daily.get("payday:upi_share"),InputType.TYPE_CLASS_NUMBER);
        var confirmed = new LinkedHashMap<String,CheckBox>();
        for (var m : messages) {
            var bill = DueReminder.from(m,daily);
            if (bill == null || bill.paise() <= 0 || bill.closed(daily) || bill.at().toLocalDate().isBefore(LocalDate.now(zone))) continue;
            var check = new CheckBox(dialogContext());
            check.setText(bill.label()+" · "+bill.at().toLocalDate()+" · "+Trip.money(bill.paise()));
            check.setChecked(daily.on("reserve", bill.id()));
            panel.addView(check);
            confirmed.put(bill.id(),check);
        }
        text(panel,"Checked bills due before payday are reserved automatically. Enter only additional bills above.",13,MUTED,false);
        text(panel,"Update the balance and unpaid bills together after a reserved bill clears.",13,MUTED,false);
        var scroller = new ScrollView(dialogContext()); scroller.addView(panel);
        var dlg = new AlertDialog.Builder(dialogContext()).setTitle("Payday plan").setView(scroller).setPositiveButton("Save",null).setNegativeButton("Cancel",null).show();
        dlg.getButton(-1).setOnClickListener(v -> {
            try {
                var b = planAmount(balance); var g = planAmount(target); var f = planAmount(bills); var salary = planAmount(income);
                var cb = planAmount(cardBudget);
                String shareText = upiShare.getText().toString().trim();
                if (!shareText.isEmpty()) {
                    int pct = Integer.parseInt(shareText);
                    if (pct < 0 || pct > 100) throw new IllegalArgumentException();
                }
                var payday = LocalDate.parse(date.getText().toString().trim());
                if (!payday.isAfter(LocalDate.now(zone))) throw new IllegalArgumentException();
                long now = System.currentTimeMillis();
                dlg.dismiss();
                var checked = new HashSet<String>();
                confirmed.forEach((id,box)->{if(box.isChecked()) checked.add(id);});
                saveDaily(d -> { for(String id:confirmed.keySet()) d=d.with("reserve:"+id,checked.contains(id)?"1":""); return d.with("payday:balance",b.toString()).with("payday:goal",g.toString()).with("payday:bills",f.toString())
                    .with("payday:income",salary.toPlainString()).with("payday:card_budget",cb.signum()>0?cb.toPlainString():"")
                    .with("payday:upi_share",shareText).with("payday:date",payday.toString()).with("payday:since",Long.toString(now)); },()->SpendingWidget.refresh(this));
            } catch (RuntimeException invalid) { toast("Enter positive amounts or zero and a future payday"); }
        });
    }

    private void checkBeforeYouBuy() {
        var today = LocalDate.now(zone);
        var cards = CardAccounts.index(messages, zone, adjustments);
        var settings = getSharedPreferences("card_settings", MODE_PRIVATE);
        CardAccounts.Account primaryCard = null;
        CardBillingSummary primarySummary = null;
        BigDecimal userCardBudget = null;
        for (var account : cards) {
            if (!account.credit() || settings.getBoolean("hidden:" + account.id(), false)) continue;
            primaryCard = account;
            boolean configured = settings.contains("close:" + account.id());
            primarySummary = CardBillingSummary.from(account, today, zone, configured,
                settings.getInt("close:" + account.id(), 19), settings.getInt("due:" + account.id(), 8),
                settings.getString("limit:" + account.id(), ""));
            String rawBudget = settings.getString("budget:" + account.id(), "");
            if (!rawBudget.isEmpty()) {
                BigDecimal parsed = PaydayPlan.amount(rawBudget);
                if (parsed.signum() > 0) userCardBudget = parsed;
            }
            break;
        }
        var split = PaydayPlan.split(daily, messages, adjustments, today, zone,
            BankBalances.history(messages, zone), cards, primaryCard, primarySummary, userCardBudget);
        var panel = column();
        text(panel, "UPI left today: " + money(split.upi().left()) + " of " + money(split.upi().dayBudget()), 15, INK, true);
        text(panel, split.card().cardLabel() + " left today: " + money(split.card().left()) + " of " + money(split.card().dayBudget()), 15, INK, true);
        long skippedPaise = WaitListStore.skippedTotalPaise(this);
        if (skippedPaise > 0) {
            text(panel, "Skipped so far: " + Trip.money(skippedPaise), 13, theme.income(), true);
        }
        var itemInput = planInput(panel, "Item name (optional)", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        var amountInput = planInput(panel, "Planned purchase ₹", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        var preview = text(panel, "Enter an amount to check if it fits today's UPI or card allowance.", 13, MUTED, false);
        long pauseLimit = new NotificationPreferences(this).bigSpendPausePaise();
        amountInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                BigDecimal amt = PaydayPlan.amount(s.toString().trim());
                if (amt.signum() <= 0) {
                    preview.setText("Enter an amount to check if it fits today's UPI or card allowance.");
                    return;
                }
                BigDecimal upiAfter = split.upi().left().subtract(amt);
                BigDecimal cardAfter = split.card().left().subtract(amt);
                String upiLine = upiAfter.signum() >= 0 ? "UPI: fits today (" + money(upiAfter) + " left)"
                    : "UPI: " + money(upiAfter.abs()) + " over today";
                String cardLine = cardAfter.signum() >= 0 ? "Card: fits today (" + money(cardAfter) + " left)"
                    : "Card: " + money(cardAfter.abs()) + " over today";
                String pauseNote = pauseLimit > 0 && CategorySplit.paise(amt) >= pauseLimit
                    ? "\nAbove your " + Trip.money(pauseLimit) + " pause threshold — consider waiting 24 hours." : "";
                preview.setText(upiLine + "\n" + cardLine + pauseNote);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        var dlg = new AlertDialog.Builder(dialogContext())
            .setTitle("Check Before You Buy")
            .setView(panel)
            .setNeutralButton("Wait before buying", null)
            .setPositiveButton("Close", null)
            .show();
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            BigDecimal amt = PaydayPlan.amount(amountInput.getText().toString().trim());
            if (amt.signum() <= 0) {
                toast("Enter an amount to add to your 24-hour wait list.");
                return;
            }
            WaitListStore.add(this, itemInput.getText().toString(), CategorySplit.paise(amt), System.currentTimeMillis());
            dlg.dismiss();
            toast("Added to 24-hour wait list. We will check in tomorrow.");
        });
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
        new AlertDialog.Builder(dialogContext())
            .setTitle("Weekly budget pledge")
            .setView(panel)
            .setNegativeButton("Not now", null)
            .setPositiveButton("Accept", (d, w) -> {
                saveDaily(state -> state.with("pledge:" + category + ":" + period, weekCap.toPlainString()),
                    () -> toast("Pledge saved for " + name + "."));
            })
            .show();
    }

    private void emiTracker() {
        var panel = column();
        var scroll = new ScrollView(dialogContext()); scroll.addView(panel);
        var period = month;
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Expected EMIs · " + period).setView(scroll).setNegativeButton("Close",null).create();
        for (String key : new TreeSet<>(daily.keys())) {
            if (!key.startsWith("expectedemi:")) continue;
            String[] fields = daily.get(key).split("\\|",-1);
            LocalDate due = period.atDay(Math.min(period.lengthOfMonth(),Integer.parseInt(fields[2])));
            String paid = "emipaid:" + key.substring(12) + ":" + period;
            boolean manual = !daily.get(paid).isEmpty();
            boolean detected = false;
            for (var m : messages) {
                var t = m.transaction();
                if (t == null || t.kind != FinanceSms.Kind.EXPENSE && t.kind != FinanceSms.Kind.TRANSFER
                    || t.amount.compareTo(new BigDecimal(fields[1])) != 0 || !m.body.toLowerCase(Locale.ROOT).contains(fields[0].toLowerCase(Locale.ROOT))) continue;
                var day = Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
                if (Math.abs(day.toEpochDay()-due.toEpochDay()) <= 3) { detected = true; break; }
            }
            text(panel,fields[0]+" · "+money(new BigDecimal(fields[1]))+" · "+due,15,INK,true);
            text(panel,manual ? "Marked paid" : detected ? "Matching SMS detected" : due.isBefore(LocalDate.now(zone)) ? "Payment unconfirmed" : "Upcoming",14,MUTED,false);
            if (!detected || manual) button(panel,manual ? "Undo paid" : "Mark paid",()->{dialog.dismiss();saveDaily(d->d.with(paid,manual ? "" : "1"),this::emiTracker);});
        }
        button(panel,"Add monthly EMI",()->{dialog.dismiss(); addExpectedEmi();});
        dialog.show();
    }

    private void addExpectedEmi() {
        var panel = column();
        var name = planInput(panel,"Lender or loan keyword in SMS","",InputType.TYPE_CLASS_TEXT);
        var amount = planInput(panel,"Monthly EMI ₹","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        var day = planInput(panel,"Due day (1–31)","",InputType.TYPE_CLASS_NUMBER);
        var dlg = new AlertDialog.Builder(dialogContext()).setTitle("Add monthly EMI").setView(panel).setPositiveButton("Save",null).setNegativeButton("Cancel",null).show();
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
        new AlertDialog.Builder(dialogContext()).setTitle("Savings what-if").setView(panel).setPositiveButton("Close",null).show();
    }

    private int analyticsGroup;

    private void spending() {
        if (!archiveReady) {
            insightsLoadingPlaceholders();
            return;
        }
        var totals = spendingByMonth.getOrDefault(month, Collections.emptyMap());
        var selected = analytics.getOrDefault(month, new MonthAnalytics());
        var summary = card(content, DEEP);
        monthNavigation(summary);
        text(summary, "Personal spending", 14, ON_DEEP, false);
        text(summary, debitText(Ledger.total(totals)), 36, ThemeTokens.accessible(theme.expense(), DEEP, 4.5), true).setOnClickListener(v -> dailyScreen().results(new DailyLedger.Query("",month.atDay(1),month.atEndOfMonth(),null,null,null,"",""),0));
        var metrics = new LinearLayout(this);
        metrics.setBaselineAligned(false);
        summary.addView(metrics);
        cashFlowMetric(metrics, "Identified income", selected.total.income);
        cashFlowMetric(metrics, "Net flow", selected.total.bankIn.subtract(selected.total.bankOut));
        var movement = new LinearLayout(this);
        movement.setBaselineAligned(false);
        summary.addView(movement);
        cashFlowMetric(movement, "Bank cash outflow", selected.total.bankOut.negate());
        cashFlowMetric(movement, "Other credits", selected.total.otherCredits());
        if (selected.total.repayments.signum() > 0) {
            text(summary, "Confirmed SMS repayments  " + money(selected.total.repayments), 13, ON_DEEP, false);
        }
        text(summary, "Based on SMS detected for this month.", 13, ON_DEEP, false);
        var actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(actions);
        text(actions, selected.messages + " SMS analyzed", 14, MUTED, false)
            .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (!demo && (!BuildConfig.FINANCE_ONLY || canReadSms()))
            inboxIcon(actions, R.drawable.trip_refresh, smsActionLabel(), false, this::connectSms);
        if (BuildConfig.FINANCE_ONLY && !demo && !canReadSms()) button(content, smsActionLabel(), this::connectSms);
        if (archiveReady)
            inboxIcon(actions, R.drawable.finance_search, "Search expenses", false, () -> dailyScreen().search());
        if (!month.equals(YearMonth.now(zone))) button(content, "Return to this month", () -> {
            month = YearMonth.now(zone);
            render();
        });
        if (archiveReady) {
            var tools = card(content, SURFACE);
            text(tools, "Money tools", 19, INK, true);
            var groups = new LinearLayout(this);
            tools.addView(groups);
            var shortcuts = new LinearLayout(this);
            shortcuts.setOrientation(LinearLayout.VERTICAL);
            tools.addView(shortcuts);
            String[] labels = {"Plan", "Review", "Records"};
            for (int i = 0; i < labels.length; i++) {
                int group = i;
                var tab = control(groups, labels[i], i == analyticsGroup, "normal", () -> {
                    analyticsGroup = group;
                    render();
                });
                tab.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                tab.setSelected(i == analyticsGroup);
            }
            switch (analyticsGroup) {
                case 0:
                    button(shortcuts, "Expected EMIs", this::emiTracker);
                    button(shortcuts, "Savings what-if", this::savingsScenario);
                    button(shortcuts, "Budgets & savings plan", () -> dailyScreen().budgets());
                    button(shortcuts, "Recurring charges", () -> moneyInsights(false));
                    button(shortcuts, "Reminder calendar", () -> dailyScreen().reminders());
                    break;
                case 1:
                    button(shortcuts, "Weekly money recap", () -> moneyInsights(true));
                    button(shortcuts, "Payment links & spending review", this::spendingReview);
                    if (!messages.isEmpty() || canReadSms()) button(shortcuts, "Analyze and apply categories", this::applyAllCategories);
                    break;
                default:
                    button(shortcuts, "Original expense SMS", () -> dailyScreen().originalMessages());
                    button(shortcuts, "Owed to me", this::showOwed);
                    button(shortcuts, "Reconcile statement CSV", () -> {
                        if (ProBilling.enabled(this)) choose(STATEMENT_CSV, false);
                        else ProBilling.show(this);
                    });
            }
        }
        if (totals.isEmpty()) {
            var empty = card(content, SURFACE);
            text(empty, "No expenses detected this month", 17, INK, true);
            spendingCharts(selected);
            financialActivity();
            return;
        }
        var prior = spendingByMonth.get(month.minusMonths(1));
        var snapshot = new SpendingReport(month, totals, prior == null ? null : Ledger.total(prior), messages, zone, adjustments);
        categoryChart(snapshot);
        var report = card(content, SURFACE);
        text(report, "Expense report", 19, INK, true);
        text(report, "View the numbers on your phone or share totals and counts with ChatGPT.", 14, MUTED, false);
        String prompt = snapshot.prompt();
        button(report, "View monthly statistics", () -> monthlyStatistics(snapshot));
        control(report, "Open in ChatGPT", !models.preferServer(), "normal", () -> new AlertDialog.Builder(dialogContext())
            .setTitle("Review spending summary").setMessage(prompt).setNegativeButton("Cancel", null)
            .setNeutralButton("Copy", (dialog, which) -> { copySummary(prompt); toast("Summary copied."); })
            .setPositiveButton("Open ChatGPT", (dialog, which) -> openChatGpt(prompt)).show());
        control(report, "Generate report in app", models.preferServer(), "normal", () -> configureReport(snapshot));
        spendingCharts(selected);
        financialActivity();
    }

    private void applyAllCategories() {
        if (busy || !archiveReady) return;
        List<Ledger.Message> current = messages;
        boolean sample = demo;
        boolean readPhone = !sample && canReadSms();
        Set<String> deleted = deletedMessages;
        toast("Analyzing all available SMS…");
        run(() -> {
            List<Ledger.Message> merged = readPhone ? Archive.merge(current, PhoneInbox.read(getContentResolver()), deleted) : current;
            var result = BulkCategorizer.apply(merged);
            var refreshed = new InboxData(result.messages());
            if (!sample && (result.changed() > 0 || merged.size() != current.size())) save(result.messages());
            return new BulkUpdate(refreshed, result.changed(), result.unresolved());
        }, result -> {
            setInbox(result.data());
            render();
            var dialog = new AlertDialog.Builder(dialogContext()).setTitle("SMS analysis complete")
                .setMessage(messages.size() + " SMS checked across all months.\n"
                    + result.changed() + " expense categories updated.\n"
                    + result.unresolved() + " expenses still need review.")
                .setPositiveButton("Done", null);
            if (result.unresolved() > 0) {
                dialog.setNeutralButton("Review expenses", (view, choice) -> openLatestUnresolvedMonth());
            }
            dialog.show();
        });
    }

    private record BulkUpdate(InboxData data, int changed, int unresolved) {}

    private void openLatestUnresolvedMonth() {
        for (var item : messages) {
            if (Ledger.expense(item) == null) continue;
            String category = Ledger.category(item);
            if (!"Other".equals(category) && !"Payments".equals(category)) continue;
            page = "Spending";
            month = YearMonth.from(Instant.ofEpochMilli(item.date).atZone(zone));
            render();
            categoryExpenses(category, 0);
            return;
        }
    }

    private void cashFlowMetric(LinearLayout row, String label, BigDecimal value) {
        var metric = column();
        var size = new LinearLayout.LayoutParams(0, -1, 1);
        size.setMargins(0, dp(6), dp(6), dp(6));
        row.addView(metric, size);
        metric.setBackground(shape(SURFACE, 12));
        metric.setPadding(dp(10), dp(7), dp(10), dp(7));
        text(metric, label, 13, MUTED, false);
        text(metric, value.signum() < 0 ? debitText(value.abs()) : money(value), 17, value.signum() < 0 ? theme.expense() : INK, true);
    }

    private void spendingCharts(MonthAnalytics selected) {
        if (!analytics.isEmpty()) trendChart();
        if (selected.messages > 0) monthlyCharts(selected);
    }

    private void financialActivity() {
        var linked = usedRepaymentSms();
        var entries = new ArrayList<Ledger.Message>();
        for (var message : messages) {
            if (message.transaction() == null || !month.equals(YearMonth.from(Instant.ofEpochMilli(message.date).atZone(zone)))) continue;
            entries.add(message);
            if (entries.size() == 8) break;
        }
        if (entries.isEmpty()) return;
        var activity = card(content, SURFACE);
        text(activity, "Recent financial SMS", 19, INK, true);
        for (var message : entries) {
            var transaction = message.transaction();
            boolean repayment = transaction.kind == FinanceSms.Kind.CREDIT && !linked.isEmpty()
                && linked.contains(CategoryReview.fingerprint(message));
            var row = text(activity, android.text.TextUtils.concat((repayment ? "Repayment" : transaction.kind.label) + "  ·  ", AmountStyle.amount(this, transaction.kind, money(transaction.amount)),
                "  ·  " + MESSAGE_DATE.format(Instant.ofEpochMilli(message.date).atZone(zone))), 15, INK, false);
            row.setMinHeight(dp(48));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(touchShape(SURFACE, 8));
            row.setOnClickListener(view -> showMessage(message));
        }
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle(name).setView(scroll)
            .setNegativeButton("Close", null)
            .setPositiveButton(message.starred ? "Unstar" : "Star", (view, choice) -> star(message));
        if (message.type == 1 && OtpCode.isOtp(message.body)) {
            dialog.setNeutralButton("Copy OTP", (view, choice) -> copyOtpFromMessage(message.body));
        } else if (!message.sender.isEmpty() && threadSender == null) {
            dialog.setNeutralButton("Conversation", (view, choice) -> openConversation(message.sender));
        }
        var opened = dialog.show();
        if (reminderAction != null) reminderAction.setOnClickListener(view -> {
            opened.dismiss();
            dailyScreen().editReminder(message, DueReminder.from(message, daily));
        });
        if (readAction != null) readAction.setOnClickListener(view -> { rules.read(message, false); opened.dismiss(); render(); });
    }

    private void showTransaction(Ledger.Message message, FinanceSms.Transaction transaction, BigDecimal displayedAmount) {
        boolean credit = transaction.kind == FinanceSms.Kind.CREDIT || transaction.kind == FinanceSms.Kind.REFUND;
        boolean expense = transaction.kind == FinanceSms.Kind.EXPENSE;
        var amount = displayedAmount == null ? transaction.amount : displayedAmount;
        var screen = new FinancePanel(this, "Transaction details");
        screen.menu(anchor -> transactionActions(screen, anchor, message));
        var body = screen.body();
        screen.scroll().addView(body);
        var palette = screen.theme;

        var parties = TransactionParties.from(message, credit);
        String party = credit ? parties.from() : expense ? parties.to() : "";
        var summary = screen.card(body, palette.hero());
        String kindLabel = transaction.kind.label;
        boolean isCardBillPayment = FinanceSms.cardPayment(message.body) && transaction.kind == FinanceSms.Kind.TRANSFER;
        if (isCardBillPayment) kindLabel = "Card Bill Payment";
        else if (CardAccounts.isCreditCard(message.body)) {
            if (expense) kindLabel = "Card purchase";
            else if (transaction.kind == FinanceSms.Kind.BILL) kindLabel = "Card bill";
        }
        screen.text(summary, kindLabel, 13, palette.onHero(), true);
        screen.gap(summary, 4);
        screen.text(summary, party.isEmpty() ? sender(message) : party, 20, palette.onHero(), true);
        screen.gap(summary, 4);
        int amountColor = credit ? palette.income() : expense ? palette.expense() : palette.onHero();
        screen.text(summary, (credit ? "+" : expense ? "−" : "") + money(amount), 30,
            ThemeTokens.accessible(amountColor, palette.hero(), 4.5), true);
        screen.gap(summary, 6);
        screen.text(summary, paymentMethod(message) + " · " + transactionWhen(message), 13, palette.onHero(), false);

        var details = screen.card(body, palette.surface());
        if (credit || expense) {
            screen.text(details, (credit ? "To " + parties.toLabel() : "From " + parties.fromLabel()),
                15, palette.ink(), true);
            if (party.isEmpty()) {
                screen.gap(details, 4);
                screen.text(details, credit ? "From " + parties.fromLabel() : "To " + parties.toLabel(),
                    14, palette.muted(), false);
            }
        }
        if (expense) {
            screen.gap(details, 6);
            String category = daily.category(message);
            screen.text(details, "Category · " + daily.displayName(category.isEmpty() ? Ledger.category(message) : category),
                14, palette.muted(), false);
        }
        if (isCardBillPayment) {
            String suffix = TransactionParties.cardSuffix(message.body);
            if (!suffix.isEmpty()) screen.text(details, "Card · •••• " + suffix, 15, palette.ink(), true);
            var avlLimit = CardAccounts.availableLimit(message.body);
            if (avlLimit != null) {
                screen.gap(details, 4);
                screen.text(details, "Available Limit · " + money(avlLimit), 14, palette.muted(), false);
            }
            screen.gap(details, 6);
            screen.text(details, "This is a payment to your credit card, so it is not counted as spending.", 14, palette.muted(), false);
        }
        if (amount.compareTo(transaction.amount) != 0) {
            screen.gap(details, 6);
            screen.text(details, "Amount in original SMS · " + money(transaction.amount), 14, palette.muted(), false);
        }

        var original = screen.card(body, palette.surface());
        screen.text(original, message.type == StatementCsv.TYPE ? "Imported statement entry" : "Original SMS", 17, palette.ink(), true);
        var smsHeader = screen.row();
        original.addView(smsHeader);
        smsActions(smsHeader, message);
        screen.gap(original, 8);
        if (!message.sender.isEmpty()) {
            screen.text(original, message.sender, 12, palette.muted(), true);
            screen.gap(original, 6);
        }
        var sms = screen.text(original, message.body, 15, palette.ink(), false);
        sms.setTextIsSelectable(true);
        sms.setLineSpacing(dp(3), 1f);

        if (expense) {
            String place = ExpenseLocation.read(this, message);
            var location = screen.card(body, palette.surface());
            var locationHeader = screen.row();
            location.addView(locationHeader);
            screen.text(locationHeader, ExpenseLocation.manualPin(this, message) != null || BuildConfig.FINANCE_ONLY
                ? "Saved expense pin" : "Expense location", 15, palette.ink(), true)
                .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (place != null) screen.icon(locationHeader, R.drawable.finance_pin, "Open map", () -> ExpenseLocation.openMap(this, message));
            screen.icon(locationHeader, R.drawable.trip_edit, "Edit map pin", () -> editMapPin(screen, message, displayedAmount));
            screen.gap(location, 5);
            if (place == null) {
                screen.text(location, "No location saved for this SMS.", 13, palette.muted(), false);
            } else {
                screen.text(location, place, 13, palette.muted(), false);

            }
        }
        if (details.getChildCount() == 0) body.removeView(details);
        screen.show();
    }

    private void editMapPin(FinancePanel screen, Ledger.Message message, BigDecimal amount) {
        var coordinates = new EditText(dialogContext());
        coordinates.setSingleLine(true);
        coordinates.setHint("Latitude, longitude");
        coordinates.setText(ExpenseLocation.manualPin(this, message));
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Expense map pin")
            .setMessage("Enter coordinates to save a pin. Leave blank to remove it.")
            .setView(coordinates).setNegativeButton("Cancel", null).setPositiveButton("Save", null).show();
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

    private void transactionActions(FinancePanel screen, View anchor, Ledger.Message message) {
        var menu = new PopupMenu(dialogContext(), anchor);
        var actions = menu.getMenu();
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
                new AlertDialog.Builder(dialogContext()).setTitle("Choose a number to copy")
                    .setItems(numbers.toArray(new String[0]), (dialog, index) -> copyNumber(numbers.get(index)))
                    .setNegativeButton("Cancel", null).show();
            });
        }
        var links = SmsLinks.find(message.body);
        if (!links.isEmpty()) {
            inboxIcon(actions, R.drawable.finance_link, "Copy or open SMS links", false, () -> {
                if (links.size() == 1) { showLink(links.get(0)); return; }
                String[] labels = links.stream().map(java.net.URI::toString).toArray(String[]::new);
                new AlertDialog.Builder(dialogContext()).setTitle("Choose a link")
                    .setItems(labels, (dialog, index) -> showLink(links.get(index)))
                    .setNegativeButton("Cancel", null).show();
            });
        }
    }

    private void showLink(java.net.URI link) {
        String url = link.toASCIIString();
        new AlertDialog.Builder(dialogContext()).setTitle(link.getHost())
            .setMessage(url).setNegativeButton("Cancel", null)
            .setNeutralButton("Copy link", (dialog, which) -> {
                SensitiveClipboard.copy(this, "Link from SMS", url);
                if (android.os.Build.VERSION.SDK_INT < 33) toast("Link copied");
            })
            .setPositiveButton("Open link", (dialog, which) -> {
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
                new AlertDialog.Builder(dialogContext()).setTitle("Choose a number to copy")
                    .setItems(numbers.toArray(new String[0]), (dialog, index) -> copyNumber(numbers.get(index)))
                    .setNegativeButton("Cancel", null).show());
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
            new AlertDialog.Builder(dialogContext()).setTitle("Choose the OTP to copy")
                .setItems(codes.toArray(new String[0]), (dialog, choice) -> copyOtp(codes.get(choice)))
                .setNeutralButton("Select text", (dialog, choice) -> selectOtpText(body))
                .setNegativeButton("Cancel", null).show();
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Select the OTP").setView(scroll)
            .setNegativeButton("Cancel", null).setPositiveButton("Copy selected", null).show();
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

    private void openChatGpt(String prompt) {
        var toApp = new Intent(Intent.ACTION_SEND).setType("text/plain")
            .setPackage(CHATGPT_PACKAGE).putExtra(Intent.EXTRA_TEXT, prompt);
        try {
            startActivity(toApp);
            return;
        } catch (ActivityNotFoundException ignored) {
            // Some ChatGPT versions expose a launcher without a text share target.
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage(CHATGPT_PACKAGE);
        if (launch == null) launch = new Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/"));
        copySummary(prompt);
        try {
            startActivity(launch);
            toast("Summary copied. Paste it into ChatGPT.");
        } catch (ActivityNotFoundException ignored) {
            toast("Summary copied. Open ChatGPT and paste it.");
        }
    }

    private void copySummary(String prompt) {
        SensitiveClipboard.copy(this, "Spending summary", prompt);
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
        render();
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            content.setAlpha(.88f);
            content.animate().alpha(1f).setDuration(140).start();
        }
    }

    private void appearanceScreen() {
        button(content, "Back to Settings", () -> navigate("Settings"));
        var prefs = appearance();
        var preview = card(content, DEEP);
        text(preview, "Dashboard preview", 14, ON_DEEP, true);
        text(preview, balanceHiddenPreview ? "₹ ••••••" : "Available balance", 26, Color.WHITE, true);
        var example = new LinearLayout(this);
        preview.addView(example);
        splitControl(example, balanceHiddenPreview ? "Show balance" : "Hide balance", false,
            () -> { balanceHiddenPreview = !balanceHiddenPreview; render(); });
        splitControl(example, previewWeekly ? "7 days" : "30 days", false,
            () -> { previewWeekly = !previewWeekly; render(); });
        var track = new View(this);
        track.setBackground(shape(theme.secondary(), 5));
        preview.addView(track, new LinearLayout.LayoutParams(dp(previewWeekly ? 112 : 196), dp(5)));

        var display = card(content, SURFACE);
        text(display, "Display mode", ThemeTokens.HEADING, INK, true);
        String mode = prefs.mode();
        String modeLabel = switch (mode) { case "light" -> "Light"; case "dark" -> "Dark";
            case "amoled" -> "AMOLED"; default -> "System"; };
        button(display, modeLabel + "  ▾", () -> {
            String[] keys = {"system", "light", "dark", "amoled"};
            new AlertDialog.Builder(dialogContext()).setTitle("Display mode")
                .setSingleChoiceItems(new String[]{"System", "Light", "Dark", "AMOLED"}, Arrays.asList(keys).indexOf(mode),
                    (dialog, which) -> { dialog.dismiss(); updateAppearance(() -> prefs.setMode(keys[which])); })
                .setNegativeButton("Cancel", null).show();
        });
        rowsHeading(content, "Color themes");
        var palettes = ThemePalette.values();
        for (int i = 0; i < palettes.length; i += 2) {
            var row = new LinearLayout(this);
            content.addView(row);
            for (int j = i; j < Math.min(i + 2, palettes.length); j++) {
                var palette = palettes[j];
                boolean selected = "preset".equals(prefs.source()) && prefs.palette() == palette;
                var tile = column();
                tile.setPadding(dp(12), dp(12), dp(12), dp(12));
                tile.setMinimumHeight(dp(92));
                tile.setBackground(touchShape(selected ? PALE : SURFACE, ThemeTokens.CARD_RADIUS));
                var dimensions = new LinearLayout.LayoutParams(0, -2, 1);
                dimensions.setMargins(dp(3), dp(4), dp(3), dp(4));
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
                if (selected) text(tile, "Selected", 12, PINE, true);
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
        var wallpaper = new Switch(this);
        wallpaper.setText("Material You wallpaper colors");
        wallpaper.setTextColor(INK);
        wallpaper.setMinHeight(dp(ThemeTokens.TOUCH));
        wallpaper.setEnabled(android.os.Build.VERSION.SDK_INT >= 31);
        wallpaper.setChecked("dynamic".equals(prefs.source()) && wallpaper.isEnabled());
        extra.addView(wallpaper);
        if (!wallpaper.isEnabled()) text(extra, "Available on Android 12 and later", 12, MUTED, false);
        wallpaper.setOnCheckedChangeListener((view, checked) -> updateAppearance(() -> prefs.setDynamic(checked)));
        button(extra, "Custom accent" + ("custom".equals(prefs.source()) ? " · Selected" : ""), () -> customAccent(prefs));
        button(extra, "Reset appearance", () -> updateAppearance(prefs::reset));
    }

    private boolean balanceHiddenPreview;
    private boolean previewWeekly;

    private void customAccent(ThemePreferences prefs) {
        var form = column();
        form.setPadding(dp(18), 0, dp(18), 0);
        var input = new EditText(dialogContext());
        input.setSingleLine(true);
        input.setHint("#RRGGBB");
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Custom accent").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Apply", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String hex = input.getText().toString().trim();
            if (!hex.matches("#[0-9a-fA-F]{6}")) { input.setError("Enter a color like #2563EB"); return; }
            dialog.dismiss();
            updateAppearance(() -> prefs.setCustom(Color.parseColor(hex)));
        });
    }

    private void addSpendingWidget(Class<? extends SpendingWidget> provider, int title) {
        if (!SpendingWidget.pin(this, provider)) {
            new AlertDialog.Builder(dialogContext()).setTitle(title)
                .setMessage(R.string.widget_add_instructions).setPositiveButton(android.R.string.ok, null).show();
        }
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
        icon.setColorFilter(MINT_INK);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var iconParams = new LinearLayout.LayoutParams(dp(22), dp(22));
        iconParams.setMarginEnd(dp(12));
        row.addView(icon, iconParams);

        var texts = column();
        text(texts, title, 15, INK, true);
        if (description != null && !description.isEmpty()) {
            var sub = text(texts, description, 12, MUTED, false);
            sub.setMaxLines(1);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        var chevron = text(row, "›", 20, MUTED, false);
        chevron.setPadding(dp(8), 0, 0, 0);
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
        icon.setColorFilter(MINT_INK);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var iconParams = new LinearLayout.LayoutParams(dp(22), dp(22));
        iconParams.setMarginEnd(dp(12));
        row.addView(icon, iconParams);

        var texts = column();
        text(texts, title, 15, INK, true);
        if (description != null && !description.isEmpty()) {
            var sub = text(texts, description, 12, MUTED, false);
            sub.setMaxLines(1);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        var toggle = new Switch(this);
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener(onChange);
        row.addView(toggle);
        group.addView(row);
    }

    private void workbenchSettings() {
        var accountGroup = card(content, SURFACE);
        text(accountGroup, "Account & Data", 16, MINT_INK, true);
        if (BuildConfig.FINANCE_ONLY) {
            settingsRow(accountGroup, R.drawable.nav_accounts, "Workbench Pro",
                "Manage subscription and unlocked features.", () -> ProBilling.show(this));
        }
        settingsRow(accountGroup, R.drawable.nav_backup, "Backup & Restore",
            "Export or restore encrypted .swb archives.", () -> { page = "Backup"; render(); });
        settingsRow(accountGroup, R.drawable.nav_spending, "Manage Categories",
            "Create, rename, reassign, or merge spending categories.", () -> dailyScreen().manageCategories());
        if (BuildConfig.FINANCE_ONLY) {
            settingsRow(accountGroup, R.drawable.nav_inbox, "Clear Imported Bank SMS",
                "Remove imported bank alerts and alert history.", this::clearBankSms);
        }

        var appearanceGroup = card(content, SURFACE);
        text(appearanceGroup, "Appearance", 16, MINT_INK, true);
        settingsRow(appearanceGroup, R.drawable.nav_settings, "Theme & Palette",
            "Choose System, Light, Dark, or AMOLED colors.", () -> { page = "Appearance"; render(); });
        settingsSwitchRow(appearanceGroup, R.drawable.balance_show, "Allow Screenshots",
            "Allow screenshots and screen sharing of visible content.", screenshotsAllowed(),
            (view, enabled) -> setScreenshotsAllowed(enabled));

        var mindfulGroup = card(content, SURFACE);
        text(mindfulGroup, "Mindful Spending", 16, MINT_INK, true);
        var mindfulness = new NotificationPreferences(this);
        String[] levels = {"Gentle", "Balanced", "Strict"};
        settingsRow(mindfulGroup, R.drawable.nav_home, "Mindful Spending Level · " + levels[mindfulness.level()],
            "Gentle allows 1 smart prompt/day; Balanced and Strict allow up to 3.", () ->
                new AlertDialog.Builder(dialogContext()).setTitle("Mindful Spending Level")
                    .setSingleChoiceItems(levels, mindfulness.level(), (dialog, which) -> {
                        mindfulness.level(which); dialog.dismiss(); render();
                    }).setNegativeButton("Close", null).show());
        int[] thresholds = {75, 80, 85, 90};
        String[] thresholdLabels = {"75%", "80%", "85%", "90%"};
        settingsRow(mindfulGroup, R.drawable.nav_spending, "Budget Alert Threshold · " + mindfulness.budgetThreshold() + "%",
            "Notify and offer a weekly pledge when category spending hits this mark.", () ->
                new AlertDialog.Builder(dialogContext()).setTitle("Budget Alert Threshold")
                    .setItems(thresholdLabels, (dialog, which) -> {
                        mindfulness.budgetThreshold(thresholds[which]); render();
                    }).setNegativeButton("Close", null).show());
        long pausePaise = mindfulness.bigSpendPausePaise();
        settingsRow(mindfulGroup, R.drawable.nav_trips, "Big-Spend Pause · " + (pausePaise > 0 ? Trip.money(pausePaise) : "Off"),
            "Show a brief pause before large purchases in Check Before You Buy.", () -> {
                var input = new EditText(dialogContext());
                input.setInputType(InputType.TYPE_CLASS_NUMBER);
                if (pausePaise > 0) input.setText(Long.toString(pausePaise / 100));
                new AlertDialog.Builder(dialogContext()).setTitle("Pause Before a Big Spend (₹)")
                    .setMessage("Show a brief pause inside Check Before You Buy and Add Expense for amounts at or above this limit. Leave blank or 0 to turn off.")
                    .setView(input).setNegativeButton("Cancel", null)
                    .setPositiveButton("Save", (d, w) -> {
                        BigDecimal val = PaydayPlan.amount(input.getText().toString().trim());
                        mindfulness.bigSpendPausePaise(val.signum() > 0 ? CategorySplit.paise(val) : 0L);
                        render();
                    }).show();
            });
        settingsSwitchRow(mindfulGroup, R.drawable.nav_spending, "Days & Work Hours on Alerts",
            "Show spending in days of Safe to Spend and work hours.", mindfulness.feature("comparison", true),
            (v, enabled) -> mindfulness.feature("comparison", enabled));
        settingsSwitchRow(mindfulGroup, R.drawable.nav_accounts, "Bill Reminders",
            "Remind ahead of upcoming credit card and EMI due dates.", mindfulness.feature("reminders", FinanceAlerts.optedIn(this, false)),
            (v, enabled) -> mindfulness.feature("reminders", enabled));
        settingsSwitchRow(mindfulGroup, R.drawable.nav_accounts, "Bill & EMI Shortfall Alerts",
            "Warn when bank balance is below upcoming bills or EMIs.", mindfulness.feature("shortfall", true),
            (v, enabled) -> mindfulness.feature("shortfall", enabled));
        settingsSwitchRow(mindfulGroup, R.drawable.nav_inbox, "Bulk Category Review",
            "Show uncategorized spending review prompts on Home.", mindfulness.feature("review", true),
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
        settingsSwitchRow(mindfulGroup, R.drawable.nav_spending, "AI Categorization Fallback",
            "Optional: send only merchant name and amount range for low-confidence items.",
            mindfulness.feature("auto_ai_fallback", false),
            (v, enabled) -> {
                if (!enabled) {
                    mindfulness.feature("auto_ai_fallback", false);
                    return;
                }
                new AlertDialog.Builder(dialogContext())
                    .setTitle("Enable AI Categorization Fallback?")
                    .setMessage("Only low-confidence items will be sent to your configured model server, sharing only merchant name and amount range (never raw SMS).")
                    .setNegativeButton("Cancel", (d, w) -> { mindfulness.feature("auto_ai_fallback", false); render(); })
                    .setPositiveButton("Allow", (d, w) -> mindfulness.feature("auto_ai_fallback", true))
                    .show();
            });
        settingsSwitchRow(mindfulGroup, R.drawable.nav_spending, "AI Vendor Categorization",
            "Optional: send only vendor or sender names directly to OpenAI using your own API key.",
            directModels.enabled(),
            (v, enabled) -> {
                if (!enabled) {
                    directModels.setEnabled(false);
                    render();
                    return;
                }
                if (directModels.consentAccepted()) {
                    directModels.setEnabled(true);
                    render();
                    if (!directModels.configured()) configureDirectModel();
                    return;
                }
                new AlertDialog.Builder(dialogContext())
                    .setTitle("Enable AI Vendor Categorization?")
                    .setMessage("Only vendor or sender names (for example \"Swiggy\", \"JX-HDFCBK-S\") and your category names are sent directly to OpenAI. Never amounts, account or card numbers, balances, UPI IDs, references, dates, or message bodies.")
                    .setNegativeButton("Cancel", (d, w) -> { directModels.setEnabled(false); render(); })
                    .setPositiveButton("Allow", (d, w) -> {
                        directModels.acceptConsent();
                        directModels.setEnabled(true);
                        render();
                        if (!directModels.configured()) configureDirectModel();
                    })
                    .show();
            });
        if (directModels.enabled()) {
            settingsRow(mindfulGroup, R.drawable.nav_settings, "OpenAI Key & Model",
                directModels.configured() ? "Model: " + directModels.model() + " · Key saved encrypted."
                    : "Enter your OpenAI API key and model name.",
                this::configureDirectModel);
        }
        settingsSwitchRow(mindfulGroup, R.drawable.nav_inbox, "Learn Repeated Categories",
            "Offer to remember merchant category rules automatically.", mindfulness.feature("learn", true),
            (v, enabled) -> mindfulness.feature("learn", enabled));
        settingsSwitchRow(mindfulGroup, R.drawable.nav_home, "Safe To Spend on Home",
            "Show the Safe to Spend payday card at the top of Home.", mindfulness.feature("home", true),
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
        text(privacyGroup, "Privacy & Security", 16, MINT_INK, true);
        settingsRow(privacyGroup, R.drawable.balance_hide, "Workbench PIN Lock",
            GateActivity.pinEnabled(this) ? "6-digit PIN enabled; widgets and OTPs protected." : "Protect app launch, widgets, and OTP copy with a PIN.",
            this::configureLock);
        settingsSwitchRow(privacyGroup, R.drawable.nav_inbox, "Styled Transaction & OTP Cards",
            "Use themed custom notification cards for transactions and OTPs.", mindfulness.feature("cards", true),
            (v, enabled) -> mindfulness.feature("cards", enabled));
        if (!BuildConfig.PRIVACY_POLICY_URL.isEmpty()) {
            settingsRow(privacyGroup, R.drawable.nav_settings, "Privacy Policy",
                "Read how Workbench keeps data on your device.", () -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.PRIVACY_POLICY_URL))); }
                    catch (android.content.ActivityNotFoundException missing) { toast("No browser is available."); }
                });
        }
        if (!BuildConfig.FINANCE_ONLY) locationSettings();

        var widgetGroup = card(content, SURFACE);
        text(widgetGroup, "Widgets", 16, MINT_INK, true);
        settingsSwitchRow(widgetGroup, R.drawable.nav_spending, getString(R.string.widget_show_amounts),
            getString(R.string.widget_privacy), SpendingWidget.showAmounts(this, false),
            (view, enabled) -> SpendingWidget.setShowAmounts(this, false, enabled));
        settingsSwitchRow(widgetGroup, R.drawable.nav_accounts, getString(R.string.widget_cc_amounts),
            "Show credit card due and spend figures on home-screen widgets.", SpendingWidget.showAmounts(this, true),
            (view, enabled) -> SpendingWidget.setShowAmounts(this, true, enabled));
        settingsRow(widgetGroup, R.drawable.nav_home, getString(R.string.payday_label),
            "Add Safe to Spend combined, UPI, or Card widget.", () -> addSpendingWidget(PaydayWidget.class, R.string.payday_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, getString(R.string.widget_add),
            getString(R.string.widget_description), () -> addSpendingWidget(SpendingWidget.class, R.string.widget_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, getString(R.string.widget_daily_add),
            getString(R.string.widget_daily_description), () -> addSpendingWidget(DailySpendingWidget.class, R.string.widget_daily_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, "Add Category Budgets Widget",
            getString(R.string.widget_category_description), () -> addSpendingWidget(CategoryBudgetWidget.class, R.string.widget_category_label));
        settingsRow(widgetGroup, R.drawable.nav_spending, "Add Monthly Outlook Widget",
            getString(R.string.widget_outlook_description), () -> addSpendingWidget(MonthlyOutlookWidget.class, R.string.widget_outlook_label));
        settingsRow(widgetGroup, R.drawable.nav_accounts, getString(R.string.widget_cc_add),
            getString(R.string.widget_cc_description), () -> addSpendingWidget(CreditCardWidget.class, R.string.widget_cc_label));

        var advancedGroup = card(content, SURFACE);
        text(advancedGroup, "Advanced", 16, MINT_INK, true);
        settingsRow(advancedGroup, R.drawable.nav_spending, "ChatGPT & Model Server",
            models.preferServer() ? "Default: Model Server" : "Default: ChatGPT App",
            () -> modelConfiguration(null));
        if (models.configured()) {
            settingsRow(advancedGroup, R.drawable.nav_settings,
                models.preferServer() ? "Use ChatGPT App by Default" : "Use Model Server by Default",
                "Saved server · " + java.net.URI.create(models.baseUrl()).getHost(), () -> {
                    if (busy) return;
                    models.chooseServer(!models.preferServer());
                    render();
                });
            settingsRow(advancedGroup, R.drawable.nav_settings, "Remove Model Server",
                "Clear saved server URL and access token.", () -> new AlertDialog.Builder(dialogContext()).setTitle("Remove Model Server?")
                    .setMessage("This clears the saved server and access token from Workbench.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Remove", (dialog, which) -> {
                        if (busy) return;
                        models.clear();
                        render();
                    }).show());
        }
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

    private void configureDirectModel() {
        var fields = column();
        fields.setPadding(dp(20), dp(8), dp(20), 0);
        var keyField = secret(directModels.configured() ? "OpenAI API Key (saved; leave blank to keep)" : "OpenAI API Key");
        keyField.setSingleLine();
        keyField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        fields.addView(keyField);

        var modelField = new EditText(this);
        modelField.setSingleLine();
        modelField.setHint("Enter OpenAI model name");
        modelField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        modelField.setText(directModels.model());
        fields.addView(modelField);

        text(fields, "Your API key is encrypted on this device with Android Keystore and never included in backups or exports.",
            13, MUTED, false);

        var statusText = text(fields, "", 13, MUTED, false);
        statusText.setVisibility(View.GONE);

        var actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        fields.addView(actions);
        var testBtn = button(actions, "Test Connection", () -> {});
        testBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        var removeBtn = button(actions, "Remove Key and Data", () -> {});
        var remLp = new LinearLayout.LayoutParams(0, -2, 1);
        remLp.setMarginStart(dp(8));
        removeBtn.setLayoutParams(remLp);

        var dialog = new AlertDialog.Builder(dialogContext())
            .setTitle("AI Vendor Categorization")
            .setView(fields)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .show();

        testBtn.setOnClickListener(v -> {
            String enteredKey = keyField.getText().toString().trim();
            String modelName = modelField.getText().toString().trim();
            if (modelName.isEmpty()) { modelField.setError("Enter an OpenAI model name."); return; }
            statusText.setVisibility(View.VISIBLE);
            statusText.setTextColor(MUTED);
            statusText.setText("Testing connection...");
            testBtn.setEnabled(false);
            worker.execute(() -> {
                try {
                    String apiKey = enteredKey.isEmpty() && directModels.configured() ? directModels.apiKey() : enteredKey;
                    if (apiKey.isEmpty()) throw new IllegalArgumentException("Enter your OpenAI API key.");
                    DirectOpenAiClient.testConnection(apiKey, modelName);
                    runOnUiThread(() -> {
                        testBtn.setEnabled(true);
                        statusText.setTextColor(theme.income());
                        statusText.setText("Connection succeeded.");
                    });
                } catch (Exception err) {
                    runOnUiThread(() -> {
                        testBtn.setEnabled(true);
                        statusText.setTextColor(theme.expense());
                        statusText.setText(err.getMessage() == null ? "Connection failed." : err.getMessage());
                    });
                }
            });
        });

        removeBtn.setOnClickListener(v -> {
            directModels.clear();
            dialog.dismiss();
            toast("Removed API key and AI vendor data.");
            render();
        });

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String enteredKey = keyField.getText().toString().trim();
            String modelName = modelField.getText().toString().trim();
            try {
                if (enteredKey.isEmpty() && directModels.configured()) {
                    directModels.saveModelOnly(modelName);
                } else {
                    directModels.save(enteredKey, modelName);
                }
                directModels.setEnabled(true);
                dialog.dismiss();
                toast("Saved AI vendor categorization settings.");
                render();
            } catch (Exception err) {
                if (modelName.isEmpty()) modelField.setError("Enter an OpenAI model name.");
                else keyField.setError(err.getMessage() == null ? "Could not save settings." : err.getMessage());
            }
        });
    }

    private void modelConfiguration(Runnable afterSave) {
        var fields = column();
        fields.setPadding(dp(20), 0, dp(20), 0);
        var endpoint = new EditText(this);
        endpoint.setSingleLine();
        endpoint.setHint("HTTPS model server URL");
        endpoint.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        String saved = models.baseUrl();
        if (saved.isEmpty()) {
            var old = getPreferences(MODE_PRIVATE);
            saved = old.getString("category_endpoint", old.getString("report_endpoint", ""));
            try { saved = ModelSettings.normalizeBase(saved); }
            catch (IllegalArgumentException error) { saved = ""; }
        }
        endpoint.setText(saved);
        fields.addView(endpoint);
        var token = secret("Server access token");
        token.setSingleLine();
        token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        fields.addView(token);
        text(fields, "Use the server access token. Keep your OpenAI API key on the server.", 14, MUTED, false);
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Configure model server").setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (busy) return;
            String server;
            try { server = ModelSettings.normalizeBase(endpoint.getText().toString().trim()); }
            catch (IllegalArgumentException error) { endpoint.setError("Enter a valid HTTPS server URL."); return; }
            String secret = token.getText().toString().trim();
            if (secret.isEmpty() || secret.length() > 512 || secret.contains("\n") || secret.contains("\r")) {
                token.setError("Enter a valid server access token.");
                return;
            }
            dialog.dismiss();
            run(() -> { models.save(server, secret); return true; }, result -> {
                render();
                if (afterSave == null) toast("Model server saved.");
                else afterSave.run();
            });
        });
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
        new AlertDialog.Builder(dialogContext()).setTitle(otp ? "Enable OTP alerts" : "Enable financial SMS alerts")
            .setMessage(BuildConfig.FINANCE_ONLY
                ? "Allow Workbench to examine incoming SMS on this device and show notifications for supported bank alerts. Personal messages, offers and OTPs are skipped."
                : "Allow Workbench to recognize these alerts in new texts. SMS analysis stays on this device.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue", (dialog, choice) -> {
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
        new AlertDialog.Builder(dialogContext()).setTitle("Notification permission unavailable")
            .setMessage("Enable notifications in Android settings. Workbench will keep your alert preference.")
            .setNegativeButton("Close", null)
            .setPositiveButton("Settings", (dialog, choice) -> openNotificationSettings(otp))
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

    private void trendChart() {
        var chart = card(content, SURFACE);
        text(chart, "Six-month cash flow", 19, INK, true);
        flowLegend(chart);
        YearMonth current = YearMonth.now(zone);
        YearMonth end = month.isBefore(current.minusMonths(5)) ? month : current;
        var periods = new ArrayList<YearMonth>();
        var flows = new ArrayList<MonthAnalytics.Flow>();
        for (int offset = 5; offset >= 0; offset--) {
            YearMonth period = end.minusMonths(offset);
            periods.add(period);
            flows.add(analytics.getOrDefault(period, new MonthAnalytics()).total);
        }
        BigDecimal peak = flowPeak(flows);
        var row = new LinearLayout(this);
        chart.addView(row);
        for (int index = 0; index < periods.size(); index++) {
            YearMonth period = periods.get(index);
            boolean selected = period.equals(month);
            var column = flowColumn(row, period.format(MONTH_SHORT), flows.get(index), peak, selected);
            column.setOnClickListener(view -> {
                if (!selected) { month = period; render(); }
            });
        }
    }

    private void monthlyCharts(MonthAnalytics selected) {
        var weekly = card(content, SURFACE);
        text(weekly, "Cash flow by week", 19, INK, true);
        flowLegend(weekly);
        var row = new LinearLayout(this);
        weekly.addView(row);
        int days = month.equals(YearMonth.now(zone)) ? LocalDate.now(zone).getDayOfMonth() : month.lengthOfMonth();
        var shown = Arrays.asList(selected.weeks).subList(0, (days + 6) / 7);
        BigDecimal peak = flowPeak(shown);
        for (int index = 0; index < shown.size(); index++) {
            int start = index * 7 + 1;
            var flow = shown.get(index);
            String period = start + "–" + Math.min(days, start + 6);
            var week = flowColumn(row, period, flow, peak, false);
            week.setOnClickListener(view -> new AlertDialog.Builder(dialogContext()).setTitle(period + " " + month.format(MONTH_SHORT))
                .setMessage("Income " + money(flow.income) + "\nExpenses " + money(flow.expenses)
                    + "\nOther credits " + money(flow.otherCredits()) + "\nRepayments " + money(flow.repayments))
                .setPositiveButton("Done", null).show());
        }

        if (!selected.incomingSources.isEmpty()) {
            var income = card(content, SURFACE);
            text(income, "Sources of incoming credits", 19, INK, true);
            rankedRows(selected.incomingSources).forEach(entry ->
                distributionBar(income, entry.getKey(), money(entry.getValue()),
                    ratio(entry.getValue(), selected.total.incoming), PINE));
        }

        var inbox = card(content, SURFACE);
        text(inbox, "SMS by category", 19, INK, true);
        text(inbox, selected.messages + " messages analyzed in " + month.format(MONTH_TITLE), 14, MUTED, false);
        var counts = new ArrayList<>(selected.inboxCounts.entrySet());
        counts.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
        counts.forEach(entry -> distributionBar(inbox, entry.getKey(), Integer.toString(entry.getValue()),
            (double) entry.getValue() / selected.messages, CHART_MUTED));
    }

    private List<Map.Entry<String, BigDecimal>> rankedRows(Map<String, BigDecimal> values) {
        var entries = new ArrayList<>(values.entrySet());
        entries.sort(Map.Entry.<String, BigDecimal>comparingByValue().reversed());
        return entries;
    }

    private void distributionBar(LinearLayout chart, String label, String value, double share, int color) {
        var line = new LinearLayout(this);
        chart.addView(line);
        text(line, label, 14, INK, true).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        text(line, value, 13, MUTED, false);
        var bar = new LinearLayout(this);
        bar.setBackground(shape(PALE, 5));
        chart.addView(bar, new LinearLayout.LayoutParams(-1, dp(7)));
        var fill = new View(this);
        fill.setBackground(shape(color, 5));
        bar.addView(fill, new LinearLayout.LayoutParams(0, -1, (float) share));
        if (share < 1) bar.addView(new View(this), new LinearLayout.LayoutParams(0, -1, (float) (1 - share)));
    }

    private void flowLegend(LinearLayout chart) {
        text(chart, "● Identified income", 13, theme.income(), true);
        text(chart, "● Other incoming credits", 13, MUTED, true);
        if (analytics.values().stream().anyMatch(value -> value.total.repayments.signum() > 0)) {
            text(chart, "● Repayments", 13, CHART_MUTED, true);
        }
        text(chart, "● Cash outflow", 13, EXPENSE_BAR, true);
    }

    private BigDecimal flowPeak(List<MonthAnalytics.Flow> flows) {
        BigDecimal peak = BigDecimal.ZERO;
        for (var flow : flows) peak = peak.max(flow.income).max(flow.otherCredits()).max(flow.repayments).max(flow.expenses);
        return peak;
    }

    private LinearLayout flowColumn(LinearLayout row, String caption, MonthAnalytics.Flow flow,
                                    BigDecimal peak, boolean selected) {
        var column = column();
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(dp(4), dp(4), dp(4), 0);
        row.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
        if (selected) column.setBackground(shape(PALE, 10));
        var pair = new LinearLayout(this);
        pair.setGravity(Gravity.BOTTOM);
        column.addView(pair, new LinearLayout.LayoutParams(-1, dp(92)));
        addFlowBar(pair, flow.income, peak, theme.income());
        addFlowBar(pair, flow.otherCredits(), peak, MUTED);
        if (analytics.values().stream().anyMatch(value -> value.total.repayments.signum() > 0)) {
            addFlowBar(pair, flow.repayments, peak, CHART_MUTED);
        }
        addFlowBar(pair, flow.expenses, peak, EXPENSE_BAR);
        text(column, caption, 11, INK, selected).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        String values = caption + ", income " + money(flow.income) + ", other credits " + money(flow.otherCredits())
            + ", repayments " + money(flow.repayments) + ", cash outflow " + money(flow.expenses);
        column.setContentDescription(values);
        column.setFocusable(true);
        column.setOnLongClickListener(view -> { toast(values); return true; });
        return column;
    }

    private void addFlowBar(LinearLayout pair, BigDecimal value, BigDecimal peak, int color) {
        var bar = new View(this);
        bar.setBackground(shape(value.signum() == 0 ? PALE : color, 5));
        int height = Math.max(2, (int) Math.round(86 * ratio(value, peak)));
        var dimensions = new LinearLayout.LayoutParams(0, dp(height), 1);
        dimensions.setMargins(dp(1), 0, dp(1), 0);
        pair.addView(bar, dimensions);
    }

    void expenseForecast() {
        LocalDate today = LocalDate.now(zone);
        var rows = messages;
        var journal = daily;
        var adjusted = adjustments;
        var settings = getSharedPreferences("expense_forecast", MODE_PRIVATE);
        String installed = settings.getString("model", "");
        run(() -> ExpenseForecast.from(rows, journal, adjusted, today, zone, installed), estimate -> {
            var panel = new FinancePanel(this, "Upcoming expenses");
            var body = panel.body();
            panel.scroll().addView(body);
            var summary = panel.card(body, panel.theme.hero());
            YearMonth next = YearMonth.from(today).plusMonths(1);
            panel.text(summary, next.format(MONTH_TITLE), 16, panel.theme.onHero(), true);
            if (estimate.sufficient()) {
                panel.text(summary, money(BigDecimal.valueOf(Math.round(estimate.monthly(next)))), 26, panel.theme.onHero(), true);
                String income = journal.get("plan:" + next + ":income");
                String goal = journal.get("plan:" + next + ":goal");
                if (!income.isEmpty() && !goal.isEmpty()) {
                    BigDecimal gap = new BigDecimal(income).subtract(new BigDecimal(goal))
                        .subtract(BigDecimal.valueOf(Math.round(estimate.monthly(next))));
                    panel.text(summary, money(gap.abs()) + (gap.signum() < 0 ? " over your planned limit" : " below your planned limit"),
                        15, panel.theme.onHero(), true);
                }
                var week = panel.card(body, panel.theme.surface());
                panel.text(week, "Next 7 days", 18, panel.theme.ink(), true);
                for (int i = 1; i <= 7; i++) {
                    LocalDate day = today.plusDays(i);
                    panel.text(week, day.format(DateTimeFormatter.ofPattern("EEE, d MMM")) + "   "
                        + money(BigDecimal.valueOf(Math.round(estimate.daily(day)))), 16, panel.theme.ink(), false);
                }
            } else {
                panel.text(summary, "More history needed", 22, panel.theme.onHero(), true);
                panel.text(summary, "Requires 14 completed calendar days with spending on at least 3 days.", 14, panel.theme.onHero(), false);
            }
            var details = panel.card(body, panel.theme.surface());
            panel.text(details, installed.isEmpty() ? "Daily average · on device" : "Seasonal model · on device", 16, panel.theme.ink(), true);
            panel.text(details, estimate.active + " spending days across " + estimate.days
                + " calendar days. Missing days count as zero. Cash, missing SMS and one-off bills can change the estimate.",
                14, panel.theme.muted(), false);
            panel.action(details, installed.isEmpty() ? "Download model" : "Reinstall model", () -> {
                if (busy) return;
                panel.dismiss();
                downloadForecastModel();
            });
            panel.action(details, "Import model file", () -> { panel.dismiss(); choose(FORECAST_MODEL, false); });
            if (!installed.isEmpty()) panel.action(details, "Use daily average", () -> {
                settings.edit().remove("model").apply();
                SpendingWidget.refresh(this);
                panel.dismiss();
                expenseForecast();
            });
            panel.show();
        });
    }

    private void downloadForecastModel() {
        String server = models.baseUrl();
        Toast.makeText(this, server.isEmpty() ? "Installing included model…" : "Downloading model…", Toast.LENGTH_SHORT).show();
        run(() -> {
            if (!server.isEmpty()) {
                var endpoint = new URL(server + "/models/weekday-spending.swbm");
                var connection = (HttpsURLConnection) endpoint.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                ExpenseForecast.Model downloaded = null;
                try {
                    if (connection.getResponseCode() == 200) {
                        try (var input = connection.getInputStream()) {
                            downloaded = ExpenseForecast.Model.read(input);
                        }
                    }
                } catch (IOException unavailable) {
                    // The bundled model also works on first install without connectivity.
                } finally {
                    connection.disconnect();
                }
                if (downloaded != null) {
                    saveForecastModel(downloaded);
                    return "Downloaded model is active";
                }
                if (getSharedPreferences("expense_forecast", MODE_PRIVATE).contains("model"))
                    return "Download unavailable. Your installed model is still active.";
            }
            try (var input = getResources().openRawResource(R.raw.weekday_spending)) {
                saveForecastModel(ExpenseForecast.Model.read(input));
            }
            return server.isEmpty() ? "Included model is active" : "Download unavailable. Included model is active.";
        }, this::forecastModelReady);
    }

    private void saveForecastModel(ExpenseForecast.Model model) throws IOException {
        String encoded = "SWB-SEASONAL-1 " + model.weekday() + " " + model.recent();
        if (!getSharedPreferences("expense_forecast", MODE_PRIVATE).edit().putString("model", encoded).commit())
            throw new IOException("Could not save the model.");
    }

    private void forecastModelReady(String status) {
        SpendingWidget.refresh(this);
        Toast.makeText(this, status, Toast.LENGTH_LONG).show();
        expenseForecast();
    }

    private void installForecastModel(Task<InputStream> source) {
        run(() -> {
            try (var stream = source.run()) {
                saveForecastModel(ExpenseForecast.Model.read(stream));
            }
            return "Imported model is active";
        }, this::forecastModelReady);
    }

    private void moneyInsights(boolean weekly) {
        if (!ProBilling.enabled(this)) { ProBilling.show(this); return; }
        var rows = messages;
        var journal = daily;
        var adjusted = adjustments;
        run(() -> weekly ? MoneyInsights.weekly(rows,adjusted,journal,LocalDate.now(zone),zone) : MoneyInsights.recurring(rows,adjusted,zone), figures -> {
            var panel = new AlertDialog.Builder(dialogContext()).setTitle(weekly ? "Weekly money recap" : "Likely recurring charges");
            if (figures.isEmpty()) panel.setMessage("No merchant has three qualifying monthly charges.");
            else panel.setItems(figures.stream().map(f -> f.title()+" · "+money(f.amount())).toArray(String[]::new), (v,i) -> {
                var evidence = figures.get(i).evidence();
                var details = new AlertDialog.Builder(dialogContext()).setTitle(figures.get(i).title());
                if (evidence.isEmpty()) details.setMessage("No matching transactions detected.");
                else details.setItems(evidence.stream().map(m -> transactionWhen(m)+" · "+DailyLedger.vendor(m)).toArray(String[]::new),
                    (dialog,index) -> showMessage(evidence.get(index)));
                details.setNegativeButton("Close",null).show();
            });
            panel.setNegativeButton("Close",null).show();
        });
    }

    private void spendingReview() {
        var items = messages;
        var period = month;
        run(() -> SpendingReview.scan(items, period, zone), matches -> {
            String[] labels = matches.stream().map(m -> m.type() + " · " + DailyLedger.vendor(m.first()) + " · " +
                money(m.first().transaction().amount) + (daily.get(m.key()).isEmpty() ? "" : " · " + daily.get(m.key()))).toArray(String[]::new);
            var list = new AlertDialog.Builder(dialogContext()).setTitle("Spending review · " + period.format(MONTH_SHORT));
            if (matches.isEmpty()) list.setMessage("No matches for this month.");
            else list.setItems(labels, (dlg,index) -> {
                var m = matches.get(index);
                var detail = new AlertDialog.Builder(dialogContext()).setTitle(m.type()).setMessage(m.evidence() + "\n\n" + m.first().body
                    + (m.first()==m.second() ? "" : "\n\n" + m.second().body));
                if (!daily.get(m.key()).isEmpty()) detail.setPositiveButton("Undo", (v,w) -> saveDaily(s -> s.with(m.key(),""),this::spendingReview));
                else {
                    if (m.type().equals("Category")) detail.setPositiveButton("Choose category",(v,w) -> editCategory(m.first(),this::spendingReview));
                    else detail.setPositiveButton("Confirm",(v,w) -> saveDaily(s -> s.with(m.key(),"confirmed"),this::spendingReview));
                    detail.setNeutralButton("Keep separate",(v,w) -> saveDaily(s -> s.with(m.key(),"separate"),this::spendingReview));
                }
                detail.setNegativeButton("Close",null).show();
            });
            list.setNegativeButton("Close",null).show();
        });
    }

    private void menuAction(PopupMenu menu, String label, Runnable action) {
        menu.getMenu().add(label).setOnMenuItemClickListener(item -> {
            action.run();
            return true;
        });
    }

    private void categoryChart(SpendingReport report) {
        var chart = card(content, SURFACE);
        var heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        chart.addView(heading);
        text(heading, "Spending by category", 19, INK, true)
            .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        var options = inboxIcon(heading, R.drawable.finance_more, "Category chart options", false, () -> {});
        options.setOnClickListener(anchor -> {
            var menu = new PopupMenu(dialogContext(), anchor);
            menuAction(menu, donutView ? "Show category bars" : "Show category donut", () -> { donutView = !donutView; render(); });
            if (!BuildConfig.FINANCE_ONLY && !demo && (report.totals.containsKey("Other") || report.totals.containsKey("Payments")))
                menuAction(menu, "Categorize with ChatGPT", this::prepareCategoryReview);
            if (!BuildConfig.FINANCE_ONLY && !demo && !categoryReviewState().getString("batch", "").isEmpty())
                menuAction(menu, "Paste GPT categories", this::pasteCategoryReview);
            menu.show();
        });
        String largest = report.largestKnownCategory();
        if (largest != null) text(chart, "Largest identified category: " + daily.displayName(largest), 14, MINT_INK, true);
        text(chart, "Tap any category, then tap an expense to change its category.", 13, MUTED, false);
        var unresolved = report.totals.getOrDefault("Other", BigDecimal.ZERO)
            .add(report.totals.getOrDefault("Payments", BigDecimal.ZERO));
        distributionBar(chart, "Assigned to spending categories",
            SpendingReport.percent(report.total.subtract(unresolved), report.total),
            ratio(report.total.subtract(unresolved), report.total), PINE);
        if (unresolved.signum() > 0) text(chart, money(unresolved) + " in Other and Payments to review.", 13, MUTED, false);
        int slice = 0;
        if (donutView && report.total.signum() > 0 && !report.ranked.isEmpty())
            chart.addView(new SpendingPie(this, report, name -> categoryExpenses(name, 0), PINE, SURFACE), new LinearLayout.LayoutParams(-1, dp(190)));
        for (var entry : report.ranked) {
            String name = entry.getKey();
            var line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(dp(48));
            line.setBackground(touchShape(SURFACE, 8));
            line.setOnClickListener(view -> categoryExpenses(name, 0));
            line.setFocusable(true);
            chart.addView(line);
            var swatch = new View(this);
            swatch.setBackground(shape(SpendingPie.color(PINE, slice++), 5));
            var dot = new LinearLayout.LayoutParams(dp(10), dp(10));
            dot.setMarginEnd(dp(8));
            line.addView(swatch, dot);
            TextView category = text(line, daily.displayName(name), 14, INK, true);
            category.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            double share = ratio(entry.getValue(), report.total);
            text(line, money(entry.getValue()) + "  ·  " + SpendingReport.percent(entry.getValue(), report.total) + "  ›",
                13, MUTED, false);
            text(chart, report.counts.getOrDefault(name, 0) + " TXN", 11, MUTED, false);
            var spacing = new LinearLayout.LayoutParams(-1, dp(6));
            spacing.bottomMargin = dp(8);
            chart.addView(new BreakdownBar(this, share,
                "Other".equals(name) || "Payments".equals(name) ? EXPENSE_BAR : PINE, PALE), spacing);
        }
    }

    private android.content.SharedPreferences categoryReviewState() {
        return getSharedPreferences("category_review", MODE_PRIVATE);
    }

    private void prepareCategoryReview() {
        if (busy) { toast("Another operation is in progress."); return; }
        YearMonth selectedMonth = month;
        List<Ledger.Message> source = messages;
        run(() -> CategoryReview.forMonth(source, selectedMonth, zone), candidates -> {
            if (candidates.isEmpty()) {
                new AlertDialog.Builder(dialogContext()).setTitle("No merchant hints found")
                    .setMessage("The remaining messages have too little merchant or purpose information for GPT. Open an expense to set its category manually.")
                    .setPositiveButton("Done", null).show();
                return;
            }
            String batch = UUID.randomUUID().toString().substring(0, 12);
            var keys = new StringJoiner(",");
            for (var item : candidates) keys.add(CategoryReview.fingerprint(item.message));
            String savedBatch = keys.toString();
            var fields = column();
            fields.setPadding(dp(20), 0, dp(20), 0);
            text(fields, "Review and edit the merchant hints before sharing. Remove any personal names you see.",
                14, MUTED, false);
            EditText preview = categoryReviewInput("Merchant hints", 8);
            preview.setText(CategoryReview.prompt(batch, candidates));
            fields.addView(preview);
            var direct = control(fields, "Send to model server", models.preferServer(), "normal", () -> {});
            var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Review GPT request").setView(fields)
                .setNegativeButton("Cancel", null).setNeutralButton("Copy", null)
                .setPositiveButton("Open ChatGPT", null).show();
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            direct.setOnClickListener(view -> {
                String prompt = preview.getText().toString().trim();
                if (!prompt.contains(batch) || prompt.length() > 6000) {
                    preview.setError("Keep the batch ID and limit the request to 6,000 characters.");
                    return;
                }
                dialog.dismiss();
                configureCategoryModel(prompt, batch, savedBatch.split(","), selectedMonth);
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view ->
                shareCategoryReview(dialog, preview, batch, savedBatch, selectedMonth, false));
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view ->
                shareCategoryReview(dialog, preview, batch, savedBatch, selectedMonth, true));
        });
    }

    private void configureCategoryModel(String prompt, String batch, String[] keys, YearMonth period) {
        if (!models.configured()) {
            modelConfiguration(() -> configureCategoryModel(prompt, batch, keys, period));
            return;
        }
        new AlertDialog.Builder(dialogContext()).setTitle("Send merchant hints?")
            .setMessage("Send the reviewed hints to " + models.baseUrl() + " for category suggestions.")
            .setNegativeButton("Cancel", null).setPositiveButton("Send", (dialog, which) -> {
                List<Ledger.Message> source = messages;
                toast("Requesting categories…");
                run(() -> {
                    JSONObject payload = new JSONObject().put("batch", batch).put("prompt", prompt).put("count", keys.length);
                    JSONObject response = postModelJson(models.baseUrl() + "/categories", models.token(), payload);
                    if (!batch.equals(response.optString("batch"))) throw new IOException("The model returned the wrong batch.");
                    return matchCategoryReview(source, categorySuggestions(response.getJSONObject("categories"), keys), period);
                }, matches -> {
                    if (matches.isEmpty()) toast("The model did not find a supported category for these expenses.");
                    else confirmCategoryReview(matches);
                });
            }).show();
    }

    private Map<String, String> categorySuggestions(JSONObject rows, String[] keys) {
        var wanted = new LinkedHashMap<String, String>();
        for (int id = 1; id <= keys.length; id++) {
            Object value = rows.opt(Integer.toString(id));
            if (value instanceof String && CategoryReview.isSuggestion((String) value)) wanted.put(keys[id - 1], (String) value);
        }
        return wanted;
    }

    private void shareCategoryReview(AlertDialog dialog, EditText preview, String batch, String keys,
                                     YearMonth selectedMonth, boolean openApp) {
        String prompt = preview.getText().toString().trim();
        if (!prompt.contains(batch)) {
            preview.setError("Keep the batch ID so Workbench can match the reply to these expenses.");
            return;
        }
        categoryReviewState().edit().putString("batch", batch).putString("keys", keys)
            .putString("month", selectedMonth.toString()).apply();
        dialog.dismiss();
        render();
        if (openApp) openChatGpt(prompt);
        else {
            copySummary(prompt);
            toast("Request copied. Paste it in ChatGPT, then copy the JSON reply.");
        }
    }

    private EditText categoryReviewInput(String hint, int maxLines) {
        var field = new EditText(this);
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setMinLines(4);
        field.setMaxLines(maxLines);
        field.setTextSize(14);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return field;
    }

    private void pasteCategoryReview() {
        if (busy) { toast("Another operation is in progress."); return; }
        var state = categoryReviewState();
        String batch = state.getString("batch", "");
        if (batch.isEmpty()) { toast("Start a GPT review first."); return; }
        var fields = column();
        fields.setPadding(dp(20), 0, dp(20), 0);
        text(fields, "Paste the JSON reply from ChatGPT. You can review each suggestion before applying it.",
            14, MUTED, false);
        EditText reply = categoryReviewInput("JSON reply", 7);
        fields.addView(reply);
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Paste GPT categories").setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Review", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String json = reply.getText().toString().trim();
            if (json.startsWith("```") && json.endsWith("```")) {
                int firstLine = json.indexOf('\n');
                if (firstLine >= 0) json = json.substring(firstLine + 1, json.length() - 3).trim();
            }
            if (json.length() > 8000 || !json.startsWith("{") || !json.endsWith("}")) {
                reply.setError("Paste the JSON object from ChatGPT.");
                return;
            }
            try {
                var parsed = new JSONObject(json);
                if (!batch.equals(parsed.optString("batch"))) {
                    reply.setError("This reply belongs to a different review. Copy the latest reply.");
                    return;
                }
                String[] keys = state.getString("keys", "").split(",");
                var wanted = categorySuggestions(parsed.getJSONObject("categories"), keys);
                dialog.dismiss();
                if (wanted.isEmpty()) {
                    toast("No supported categories were suggested. Unclear expenses remain unchanged.");
                    return;
                }
                YearMonth period = YearMonth.parse(state.getString("month", ""));
                List<Ledger.Message> source = messages;
                run(() -> matchCategoryReview(source, wanted, period), this::confirmCategoryReview);
            } catch (org.json.JSONException | java.time.format.DateTimeParseException error) {
                reply.setError("The reply must contain the batch ID and a categories object.");
            }
        });
    }

    private Map<Ledger.Message, String> matchCategoryReview(List<Ledger.Message> source, Map<String, String> wanted,
                                                           YearMonth period) {
        var matches = new LinkedHashMap<Ledger.Message, String>();
        for (var item : source) {
            if (!CategoryReview.eligible(item) || !period.equals(YearMonth.from(Instant.ofEpochMilli(item.date).atZone(zone)))) continue;
            String category = wanted.get(CategoryReview.fingerprint(item));
            if (category != null) matches.put(item, category);
            if (matches.size() == wanted.size()) break;
        }
        return matches;
    }

    private void confirmCategoryReview(Map<Ledger.Message, String> matches) {
        if (matches.isEmpty()) {
            toast("The suggested expenses have already been categorized or are no longer available.");
            return;
        }
        var items = new ArrayList<>(matches.keySet());
        String[] labels = new String[items.size()];
        boolean[] selected = new boolean[items.size()];
        for (int index = 0; index < items.size(); index++) {
            var item = items.get(index);
            String cue = CategoryReview.hint(item.body);
            labels[index] = matches.get(item) + " · " + money(Ledger.expense(item))
                + " · " + MESSAGE_DATE.format(Instant.ofEpochMilli(item.date).atZone(zone)) + "\n" + cue;
        }
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Select categories to apply")
            .setMultiChoiceItems(labels, selected, (view, index, checked) -> selected[index] = checked)
            .setNegativeButton("Cancel", null).setPositiveButton("Apply selected", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (busy) { toast("Another operation is in progress."); return; }
            var accepted = new IdentityHashMap<Ledger.Message, String>();
            for (int index = 0; index < items.size(); index++) {
                var item = items.get(index);
                if (selected[index]) accepted.put(item, matches.get(item));
            }
            if (accepted.isEmpty()) { toast("Select at least one suggestion."); return; }
            var updated = new ArrayList<Ledger.Message>(messages.size());
            int changed = 0;
            for (var item : messages) {
                String category = accepted.get(item);
                if (category != null && CategoryReview.eligible(item)) {
                    updated.add(item.withCategory(category));
                    changed++;
                } else updated.add(item);
            }
            if (changed == 0) { toast("The selected expenses have already changed."); return; }
            dialog.dismiss();
            int count = changed;
            run(() -> {
                var data = new InboxData(updated);
                save(updated);
                return data;
            }, data -> {
                YearMonth selectedMonth = month;
                setInbox(data);
                month = selectedMonth;
                render();
                toast(count == 1 ? "Updated 1 expense category." : "Updated " + count + " expense categories.");
            });
        });
    }

    private void categoryExpenses(String category, int offset) {
        var matches = new ArrayList<Ledger.Message>();
        for (var message : messages) {
            if (adjustments.allocations(message).containsKey(category)
                    && month.equals(YearMonth.from(Instant.ofEpochMilli(message.date).atZone(zone)))) {
                matches.add(message);
            }
        }
        matches.sort((left, right) -> adjustments.allocations(right).get(category).compareTo(adjustments.allocations(left).get(category)));
        if (matches.isEmpty()) return;
        final int start = Math.min(offset, ((matches.size() - 1) / 40) * 40);
        int end = Math.min(matches.size(), start + 40);
        var list = new ListView(this);
        list.setAdapter(new BaseAdapter() {
            public int getCount() { return end - start; }
            public Object getItem(int pos) { return matches.get(start + pos); }
            public long getItemId(int pos) { return start + pos; }
            public View getView(int pos, View recycled, android.view.ViewGroup parent) {
                var item = matches.get(start + pos);
                var row = new LinearLayout(MainActivity.this);
                row.setPadding(dp(18), dp(10), dp(18), dp(10));
                row.setGravity(Gravity.CENTER_VERTICAL);
                var labels = column();
                row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
                String merchant = CategoryReview.merchant(item.body);
                text(labels, merchant.isEmpty() ? sender(item) : merchant, 15, INK, true);
                text(labels, MESSAGE_DATE.format(Instant.ofEpochMilli(item.date).atZone(zone)), 13, MUTED, false);
                text(row, money(adjustments.allocations(item).get(category)), 15, INK, true);
                return row;
            }
        });
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle(daily.displayName(category) + " · " + matches.size() + " expenses")
            .setView(list).setNeutralButton("Close", null);
        if (start > 0) dialog.setNegativeButton("Previous", (view, index) -> categoryExpenses(category, start - 40));
        if (end < matches.size()) dialog.setPositiveButton("More", (view, index) -> categoryExpenses(category, end));
        var opened = dialog.show();
        list.setOnItemClickListener((parent, row, pos, id) -> {
            opened.dismiss();
            editCategory(matches.get(start + pos), () -> categoryExpenses(category, start));
        });
    }

    private void editCategory(Ledger.Message message) {
        editCategory(message, null);
    }

    private void editCategory(Ledger.Message message, Runnable returnToList) {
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
            new AlertDialog.Builder(dialogContext())
                .setTitle("Card Bill Payment")
                .setView(scroll)
                .setNegativeButton(returnToList == null ? "Close" : "Back", (dialog, choice) -> {
                    if (returnToList != null) returnToList.run();
                })
                .show();
            return;
        }
        if (message.hasSplit()) {
            new AlertDialog.Builder(dialogContext()).setTitle("Edit split expense")
                .setItems(new String[]{"Category split", "People split and repayments", "View spend location on map"}, (view, which) -> {
                    if (which == 0) editCategorySplit(message, returnToList);
                    else if (which == 1) openPeopleExpense(message, returnToList);
                    else ExpenseLocation.openMap(this, message);
                })
                .setNegativeButton("Back", (view, choice) -> { if (returnToList != null) returnToList.run(); }).show();
            return;
        }
        var scroll = new ScrollView(this);
        var view = column();
        view.setPadding(dp(20), dp(8), dp(20), dp(12));
        scroll.addView(view);
        String hint = CategoryReview.merchant(message.body);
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
            var matches = new ArrayList<Ledger.Message>();
            for (var m : messages) if (!m.hasSplit() && m.categoryOverride == null && Ledger.expense(m) != null
                && daily.category(m).isEmpty() && vendor.equals(DailyLedger.key(CategoryReview.merchant(m.body)))) matches.add(m);
            String[] rows = matches.stream().map(m -> MESSAGE_DATE.format(Instant.ofEpochMilli(m.date).atZone(zone)) + " · " + money(Ledger.expense(m))).toArray(String[]::new);
            var previousDaily = daily;
            Runnable future = () -> saveDaily(d -> d.with("merchant:" + vendor, category)
                .with("merchantdate:" + vendor, Long.toString(System.currentTimeMillis()))
                .with("category:" + message.fingerprint(), category), this::render);
            new AlertDialog.Builder(dialogContext()).setTitle("Apply to " + rows.length + " Similar Transactions?")
                .setItems(rows, null).setNegativeButton("Cancel", null).setNeutralButton("Future Only", (v, w) -> future.run())
                .setPositiveButton("Apply to All", (v, w) -> saveDaily(d -> d.with("merchant:" + vendor, category)
                    .with("merchantdate:" + vendor, "0").with("category:" + message.fingerprint(), category), () -> {
                        render();
                        new AlertDialog.Builder(dialogContext())
                            .setTitle("Applied to " + rows.length + " Similar Transactions")
                            .setMessage("Saved " + hint + " → " + category + ".")
                            .setPositiveButton("OK", null)
                            .setNeutralButton("Undo", (ud, uw) -> saveDaily(d -> previousDaily, this::render))
                            .show();
                    })).show();
        });
        var builder = new AlertDialog.Builder(dialogContext()).setTitle("Change spending category").setView(scroll)
            .setNegativeButton(returnToList == null ? "Cancel" : "Back", (dialog, choice) -> {
                if (returnToList != null) returnToList.run();
            }).setPositiveButton("Save category", null);
        if (returnToList != null) builder.setOnCancelListener(dialog -> returnToList.run());
        var dialog = builder.show();
        if (splitAction != null) splitAction.setOnClickListener(clicked -> {
            dialog.dismiss();
            editCategorySplit(message, returnToList);
        });
        if (peopleAction != null) peopleAction.setOnClickListener(clicked -> {
            dialog.dismiss();
            openPeopleExpense(message, returnToList);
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
            int index = messages.indexOf(message);
            if (index < 0) { toast("This message changed. Reopen it to edit the category."); return; }
            var changed = new ArrayList<>(messages);
            changed.set(index, message.withCategory(options.get(selected)));
            dialog.dismiss();
            if (demo) {
                finishCategoryEdit(new InboxData(changed), returnToList);
            } else {
                run(() -> {
                    var data = new InboxData(changed);
                    save(changed);
                    return data;
                }, data -> finishCategoryEdit(data, returnToList));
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Split expense by category").setView(scroll)
            .setNegativeButton("Cancel", (view, choice) -> { if (returnToList != null) returnToList.run(); })
            .setPositiveButton("Save split", null).create();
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
                status.setText("Check the split amounts.");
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
        new AlertDialog.Builder(dialogContext()).setTitle("Remove category split?")
            .setMessage("The full expense will return to " + Ledger.category(item) + ".")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove", (dialog, choice) -> updateCategorySplit(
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

    private void openPeopleExpense(Ledger.Message item, Runnable back) {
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("People split").setView(scroll)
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
        button(panel, "Remove people split", () -> new AlertDialog.Builder(dialogContext()).setTitle("Remove people split?")
            .setMessage("The full debit will count as your spending. This clears the balances and "
                + item.people.repayments().size() + " recorded repayments. Any linked SMS credits return to their original classification.")
            .setNegativeButton("Cancel", null).setPositiveButton("Remove", (view, choice) ->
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
        String merchant = CategoryReview.merchant(item.body);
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Split with people").setView(scroll)
            .setNegativeButton("Cancel", (view, choice) -> {
                if (item.hasPeople()) reopenPeople(item, back);
                else if (back != null) back.run();
            }).setPositiveButton("Save split", null).create();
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
        var people = new TreeMap<String, List<OwedLine>>();
        for (var item : messages) {
            if (!item.hasPeople()) continue;
            for (var share : item.people.shares().subList(1, item.people.shares().size())) {
                people.computeIfAbsent(PeopleSplit.key(share.name()), key -> new ArrayList<>()).add(new OwedLine(item, share));
            }
        }
        var panel = column();
        panel.setPadding(dp(20), 0, dp(20), dp(12));
        var scroll = new ScrollView(this);
        scroll.addView(panel);
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Owed to me").setView(scroll).setPositiveButton("Close", null).create();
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
        new AlertDialog.Builder(dialogContext()).setTitle(person).setItems(labels, (view, choice) -> {
            var line = lines.get(choice);
            showRepayments(line.expense(), line.share(), this::showOwed);
        }).setNegativeButton("Back", (view, choice) -> showOwed()).setOnCancelListener(view -> showOwed()).show();
    }

    private void showRepayments(Ledger.Message item, PeopleSplit.Share share, Runnable back) {
        var panel = column();
        panel.setPadding(dp(20), 0, dp(20), dp(12));
        var scroll = new ScrollView(this);
        scroll.addView(panel);
        text(panel, expenseTitle(item), 15, INK, true);
        long due = item.people.due(share);
        text(panel, money(CategorySplit.rupees(due)) + " outstanding", 17, PINE, true);
        var editor = new AlertDialog.Builder(dialogContext()).setTitle(share.name() + " · Repayments").setView(scroll)
            .setNegativeButton("Back", (view, choice) -> back.run()).setOnCancelListener(view -> back.run()).create();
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
                new AlertDialog.Builder(dialogContext()).setTitle("Remove repayment?")
                    .setMessage("The amount will be owed again." + (saved.smsKey() == null ? ""
                        : " The linked credit returns to its original classification."))
                    .setNegativeButton("Cancel", null).setPositiveButton("Remove", (view, choice) -> {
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Record repayment from " + share.name()).setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Record", null).show();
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
        new AlertDialog.Builder(dialogContext()).setTitle("Confirm repayment from " + share.name() + "?")
            .setMessage(money(credit.transaction().amount) + " will reduce the amount owed and be classified as a repayment.\n\n"
                + credit.body)
            .setNegativeButton("Cancel", null).setPositiveButton("Confirm", (view, choice) -> {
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
        setInbox(data);
        render();
        toast("Spending category saved.");
        if (returnToList != null) returnToList.run();
    }

    private double ratio(BigDecimal amount, BigDecimal whole) {
        return whole.signum() == 0 ? 0 : amount.divide(whole, 8, java.math.RoundingMode.HALF_UP).doubleValue();
    }

    private String signedMoney(BigDecimal value) {
        return (value.signum() < 0 ? "−" : value.signum() > 0 ? "+" : "") + money(value.abs());
    }

    private String money(BigDecimal value) {
        var format = java.text.NumberFormat.getNumberInstance(new Locale("en", "IN"));
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return "₹" + format.format(value);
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
        button(recovery, "Restore encrypted backup", () -> choose(RESTORE, false));
        button(recovery, "Import SMS XML", () -> choose(IMPORT, false));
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
        new AlertDialog.Builder(dialogContext()).setTitle("Clear imported bank SMS?")
            .setMessage("This removes imported SMS from Workbench and stops phone sync and bank SMS alerts. Manual trip expenses, budgets, and external backup files are kept.")
            .setNegativeButton("Cancel", null).setPositiveButton("Clear", (dialog, choice) -> {
                PhoneSmsConsent.setConnected(this, false);
                if (BuildConfig.PHONE_SMS) FinanceAlerts.setOptIn(this, false, false);
                run(() -> new InboxData(store.clearImportedSms()), result -> {
                    getSharedPreferences("expense_places", MODE_PRIVATE).edit().clear().apply();
                    AlertHistory.clear(this);
                    LiveDebitTotals.clear(this);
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
        if (!BuildConfig.PHONE_SMS || !BuildConfig.FINANCE_ONLY || !archiveReady || !inboxForeground
                || isFinishing() || demo || canReadSms()
                || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return;
        var preferences = getSharedPreferences("phone_sms", MODE_PRIVATE);
        if (preferences.contains("connected") || preferences.getBoolean("offered_import", false)) return;
        preferences.edit().putBoolean("offered_import", true).apply();
        whenUnlocked(this::connectSms);
    }

    private void connectSms() {
        if (!archiveReady) return;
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
        new AlertDialog.Builder(dialogContext()).setTitle(BuildConfig.FINANCE_ONLY ? "Connect bank SMS" : "Read SMS on this phone")
            .setMessage(BuildConfig.FINANCE_ONLY
                ? "Android lets Workbench read received SMS so it can find supported bank alerts. Only those alerts are saved. Personal messages, offers and OTPs are skipped. You can decline and import a file or add trip expenses manually."
                : "Allow access to copy received and sent texts into Workbench. Copies stay on this device unless you export a backup. Expense reports use aggregated amounts and counts.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue", (dialog, choice) -> {
                if (checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
                    PhoneSmsConsent.setConnected(this, true);
                    watchRecentSms();
                    syncSms();
                } else requestPermissions(new String[]{Manifest.permission.READ_SMS}, PHONE_SMS);
            }).show();
    }

    @Override protected void onStart() {
        super.onStart();
        SmartAlerts.refresh(this);
        if (reloadAfterTrips && !busy && !demo) {
            reloadAfterTrips = false;
            if (beforeTrips != WorkbenchStore.revision()) {
                boolean inboxChanged = inboxBeforeTrips != WorkbenchStore.inboxRevision();
                run(() -> new InboxData(store.read()), result -> {
                    setInbox(result);
                    if (!messagePage() || inboxChanged) render();
                    scheduleRecentSms();
                });
            }
        }
        inboxForeground = true;
        refreshContacts();
        watchRecentSms();
    }

    private void watchRecentSms() {
        if (watchingSms || !canReadSms()) return;
        try {
            getContentResolver().registerContentObserver(android.provider.Telephony.Sms.CONTENT_URI, true, smsChanges);
            watchingSms = true;
        } catch (SecurityException ignored) {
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
        return messagePage() || Arrays.asList("Home", "Transactions", "Daily", "Accounts", "Analytics", "Spending").contains(page);
    }

    private void scheduleRecentSms() {
        mainHandler.removeCallbacks(refreshRecent);
        if (inboxForeground && archiveReady && !demo && canReadSms() && liveFinancePage()) {
            mainHandler.postDelayed(refreshRecent, 350);
        }
    }

    private void refreshRecentSms() {
        if (!inboxForeground || !archiveReady || demo || !canReadSms() || !liveFinancePage()) return;
        if (busy) {
            scheduleRecentSms();
            return;
        }
        run("Syncing Recent SMS...", () -> {
            var data = store.syncNewSms();
            return data.inbox().messages() == messages ? null : new InboxData(data);
        }, updated -> {
            if (updated == null || demo) return;
            setInbox(updated);
            if (!messagePage() && liveFinancePage()) { render(); return; }
            if (!messagePage()) return;
            if (inboxRows == null) render();
            else {
                if (inboxCount != null) inboxCount.setText(inboxCountText());
                showRows(inboxRows);
            }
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
            else new AlertDialog.Builder(dialogContext()).setTitle("Contact access unavailable")
                .setMessage("You can allow Contacts in Workbench’s Android app permissions.")
                .setNegativeButton("Close", null)
                .setPositiveButton("App info", (dialog, choice) -> startActivity(new Intent(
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
        new AlertDialog.Builder(dialogContext()).setTitle("SMS access unavailable")
            .setMessage(forAlerts
                ? "Check SMS permission in App info. Some installers restrict incoming SMS access, which is required for live alerts."
                : "Check SMS permission in App info. Some installers restrict access to SMS. If the permission switch is unavailable, use SMS XML import.")
            .setNegativeButton("Close", null)
            .setPositiveButton("App info", (dialog, choice) ->
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)))).show();
    }

    private void syncSms() {
        importingSms = true;
        importProcessed = 0;
        importTotal = 0;
        importPaused = false;
        render();
        ingest(() -> PhoneInbox.read(getContentResolver(), Integer.MAX_VALUE, Collections.emptySet(), -1, null,
                new PhoneInbox.Progress() {
                    @Override public void onProgress(int processed, int total, List<Ledger.Message> snapshot) {
                        runOnUiThread(() -> {
                            importProcessed = processed;
                            importTotal = total;
                            if (!isDestroyed() && "Home".equals(page)) render();
                        });
                    }
                    @Override public boolean isPaused() { return importPaused; }
                }),
            "Phone SMS synced.", "No SMS found on this phone.",
            "Spending".equals(page) ? "Spending" : "Home");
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

        InboxData(List<Ledger.Message> items) {
            this(new Archive.State(items, deletedMessages));
        }

        InboxData(Archive.State state) {
            this(state, adjustments, daily);
        }

        InboxData(WorkbenchData data) {
            this(data.inbox(), data.adjustments(), data.daily());
        }

        InboxData(Archive.State state, FinanceAdjustments adjusted, DailyLedger finance) {
            this.items = state.messages();
            this.deleted = state.deleted();
            this.adjusted = adjusted;
            this.finance = finance;
            long t0 = System.nanoTime();
            boolean canQueryStore = store != null && !demo && !items.isEmpty()
                && android.os.Looper.myLooper() != android.os.Looper.getMainLooper();
            var financialItems = canQueryStore
                ? store.financialMessages(items, finance, adjusted, zone)
                : ParsedSmsIndex.filterFinancial(items);
            long t1 = System.nanoTime();
            this.totals = new TreeMap<>();
            for (var m : financialItems) {
                var parts = finance.allocations(adjusted,m);
                if (parts.isEmpty()) continue;
                var period = YearMonth.from(Instant.ofEpochMilli(m.date).atZone(zone));
                var buckets = totals.computeIfAbsent(period,k -> new HashMap<>());
                parts.forEach((k,v) -> buckets.merge(k,v,BigDecimal::add));
            }
            long t2 = System.nanoTime();
            this.analytics = MonthAnalytics.index(financialItems, zone, adjusted);
            long t3 = System.nanoTime();
            this.balances = BankBalances.history(financialItems, zone);
            long t4 = System.nanoTime();
            this.plan = PaydayPlan.today(finance,financialItems,adjusted,LocalDate.now(zone),zone,balances);
            long t5 = System.nanoTime();
            this.cards = CardAccounts.index(financialItems, zone, adjusted);
            this.derived = canQueryStore
                ? store.derivedFinancialRows(financialItems, finance, adjusted, zone)
                : parseDerived(financialItems, finance, adjusted);
            long t6 = System.nanoTime();
            android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                "phases_ms financial=%d/%d filter=%.1f totals=%.1f analytics=%.1f balances=%.1f payday=%.1f cards=%.1f",
                financialItems.size(), items.size(),
                (t1 - t0) / 1e6, (t2 - t1) / 1e6, (t3 - t2) / 1e6, (t4 - t3) / 1e6, (t5 - t4) / 1e6, (t6 - t5) / 1e6));
        }
    }

    private List<ParsedSmsIndex.Row> parseDerived(List<Ledger.Message> rows, DailyLedger finance, FinanceAdjustments adj) {
        int rulesVer = ParsedSmsIndex.rulesVersion(finance, adj);
        var out = new ArrayList<ParsedSmsIndex.Row>(rows.size());
        for (var m : rows) out.add(ParsedSmsIndex.parse(m, finance, adj, zone, ParsedSmsIndex.PARSER_VERSION, rulesVer));
        return out;
    }

    DailyScreen dailyScreen() { return new DailyScreen(this, zone, month, messages, adjustments, daily); }

    void saveDaily(java.util.function.UnaryOperator<DailyLedger> update, Runnable done) {
        if (busy || !archiveReady || demo) {
            toast("Open your Workbench inbox before saving finance details.");
            return;
        }
        run(() -> new InboxData(store.putDaily(update)), result -> {
            setInbox(result);
            done.run();
            render();
        });
    }

    private Set<String> usedRepaymentSms() {
        var ids = PeopleSplit.linkedCredits(messages);
        ids.addAll(adjustments.repayments());
        return ids;
    }

    private void setInbox(InboxData data) {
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
        if (!demo) {
            var snapshot = new WorkbenchData(new Archive.State(messages, deletedMessages), Collections.emptyList(), daily);
            mainHandler.postDelayed(() -> {
                if (!isDestroyed() && !demo) {
                    worker.execute(() -> BillNotifier.schedule(getApplicationContext(), snapshot));
                }
            }, 400);
        }
    }

    private void choose(int action, boolean create) {
        if (busy || !archiveReady) return;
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
            new AlertDialog.Builder(dialogContext()).setTitle("Statement preview · select missing entries")
                .setMultiChoiceItems(labels,chosen,(dialog,index,checked)->{
                    if(checked && !rows.get(index).status().equals("Missing")) {
                        ((AlertDialog)dialog).getListView().setItemChecked(index,false); chosen[index]=false;
                    }
                }).setNegativeButton("Cancel",null).setPositiveButton("Import selected",(dialog,w)->{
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Enable scheduled backups").setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Enable", null).show();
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle(exporting ? "Encrypt backup" : "Unlock backup")
            .setView(fields).setNegativeButton("Cancel", null).setPositiveButton("Continue", null).create();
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
                        byte[] file = Vault.encrypt(store.read().encode(), key);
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

    private void configureReport(SpendingReport report) {
        if (!models.configured()) {
            modelConfiguration(() -> configureReport(report));
            return;
        }
        JSONObject payload;
        try { payload = reportPayload(report); }
        catch (org.json.JSONException invalid) { toast("Could not prepare the report."); return; }
        String address = models.baseUrl() + "/report";
        new AlertDialog.Builder(dialogContext()).setTitle("Review spending report data")
            .setMessage("Destination: " + address + "\n\n" + payload)
            .setNegativeButton("Cancel", null).setPositiveButton("Generate", (dialog, which) -> {
                toast("Generating report…");
                run(() -> postModelJson(address, models.token(), payload).getString("report"), result ->
                    new AlertDialog.Builder(dialogContext()).setTitle("Spending report · " + report.month)
                        .setMessage(report.stats() + "\n\n" + result).setPositiveButton("Done", null).show());
            }).show();
    }

    private JSONObject reportPayload(SpendingReport report) throws org.json.JSONException {
        var amounts = new JSONObject();
        for (var entry : report.totals.entrySet()) amounts.put(entry.getKey(), entry.getValue().toPlainString());
        var payload = new JSONObject().put("month", report.month.toString()).put("categories", amounts)
            .put("counts", new JSONObject(report.counts));
        if (report.counts.values().stream().mapToInt(Integer::intValue).sum() != report.count()) {
            payload.put("expense_count", report.count());
        }
        if (report.personalShares) payload.put("spending_basis", "personal_share");
        if (report.previousTotal != null) payload.put("previous_total", report.previousTotal.toPlainString());
        return payload;
    }

    private JSONObject postModelJson(String address, String token, JSONObject payload) throws Exception {
        URL url = new URL(address);
        if (!"https".equals(url.getProtocol()) || url.getHost().isEmpty() || url.getUserInfo() != null) {
            throw new IOException("Enter a valid HTTPS model server URL.");
        }
        var connection = (HttpsURLConnection) url.openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(80_000);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            try (var output = connection.getOutputStream()) { output.write(payload.toString().getBytes(StandardCharsets.UTF_8)); }
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("Model server returned HTTP " + status + ".");
            try (var input = connection.getInputStream()) {
                return new JSONObject(new String(Archive.readBounded(input), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    private void updateBusyBar() {
        if (busyBar == null || busyStatus == null) return;
        boolean activityTab = "Inbox".equals(page) || "Daily".equals(page) || "Offers".equals(page);
        boolean show = busy && (!"Loading Inbox...".equals(busyLabel) || activityTab);
        busyBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) busyStatus.setText(busyLabel);
    }

    private interface Task<T> { T run() throws Exception; }

    private <T> void run(Task<T> task, java.util.function.Consumer<T> done) {
        run("Working...", task, done);
    }

    private <T> void run(String label, Task<T> task, java.util.function.Consumer<T> done) {
        if (busy) return;
        busy = true;
        busyLabel = label;
        updateBusyBar();
        worker.execute(() -> {
            try {
                T value = task.run();
                runOnUiThread(() -> {
                    busy = false;
                    importingSms = false;
                    importPaused = false;
                    updateBusyBar();
                    if (!isDestroyed()) done.accept(value);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    busy = false;
                    importingSms = false;
                    importPaused = false;
                    freshnessState = "failed";
                    updateBusyBar();
                    if (!isDestroyed()) {
                        render();
                        String detail = error instanceof javax.crypto.AEADBadTagException
                            ? "Wrong passphrase or damaged backup."
                            : error instanceof IOException ? error.getMessage() : "Check the file format or connection and retry.";
                        new AlertDialog.Builder(dialogContext()).setTitle("Could not complete the operation")
                            .setMessage(detail).setPositiveButton("Close", null).show();
                    }
                });
            }
        });
    }

    @Override protected void onDestroy() { worker.shutdown(); super.onDestroy(); }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private TextView text(LinearLayout container, CharSequence value, int size, int color, boolean bold) {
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

    private LinearLayout card(LinearLayout container, int color) {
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
        var surface = shape(SURFACE, 16);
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

    private Button button(LinearLayout container, String label, Runnable click) {
        return control(container, label, false, "normal", click);
    }

    private Button control(LinearLayout container, String label, boolean selected, String style, Runnable click) {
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
        int background = selected ? PINE : PALE;
        int foreground = selected ? (SURFACE == Color.WHITE ? Color.WHITE : 0xFF17382E) : MINT_INK;
        if (style.equals("mint")) { background = MINT; foreground = MINT_INK; }
        if (style.equals("month")) { background = 0xFF245348; foreground = Color.WHITE; }
        if (style.equals("nav")) { background = selected ? MINT : SURFACE; foreground = MINT_INK; }
        button.setBackground(touchShape(background, style.equals("chip") ? 24 : 12));
        button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
            new int[]{style.equals("month") ? 0xFF94B7A8 : MUTED, foreground}));
    }

    private EditText secret(String hint) {
        var input = new EditText(this);
        input.setHint(hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return input;
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
