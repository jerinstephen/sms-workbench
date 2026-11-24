package app.smsworkbench;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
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
    static final String[] TABS = {"Inbox", "Spending", "Trips", "Backup", "Settings"};
    static final int[] TAB_ICONS = {R.drawable.nav_inbox, R.drawable.nav_spending, R.drawable.nav_trips,
        R.drawable.nav_backup, R.drawable.nav_settings};
    private static final DateTimeFormatter MESSAGE_DATE = DateTimeFormatter.ofPattern("dd MMM");
    private static final DateTimeFormatter MONTH_TITLE = DateTimeFormatter.ofPattern("MMMM yyyy");
    private static final DateTimeFormatter MONTH_SHORT = DateTimeFormatter.ofPattern("MMM");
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
    private int PAPER = 0xFFF3F6F4;
    private int OUTLINE = 0xFFDDE7E1;
    private int INK = 0xFF142B26;
    private int MUTED = 0xFF526660;
    private int DEEP = 0xFF133D35;
    private int PINE = 0xFF146454;
    private int PALE = 0xFFEAF1EB;
    private int MINT = 0xFFD6F1DF;
    private int MINT_INK = 0xFF145444;
    private static final int ON_DEEP = 0xFFD5EADF;
    private static final int CHART_MUTED = 0xFF7FAF9C;
    private int EXPENSE_BAR = 0xFF9D432C;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ZoneId zone = ZoneId.systemDefault();
    private List<Ledger.Message> messages = new ArrayList<>();
    private Map<YearMonth, Map<String, BigDecimal>> spendingByMonth = Collections.emptyMap();
    private Map<YearMonth, MonthAnalytics> analytics = Collections.emptyMap();
    private WorkbenchStore store;
    private FinanceAdjustments adjustments = FinanceAdjustments.EMPTY;
    private InboxRules rules;
    private DailyLedger daily = DailyLedger.EMPTY;
    private int SURFACE = Color.WHITE;
    private boolean reloadAfterTrips;
    private ModelSettings models;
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
    private Button selectShown;
    private List<Ledger.Message> shownMessages = Collections.emptyList();
    private ContactNames contactNames;
    private boolean loadingContacts;
    private LinearLayout root;
    private LinearLayout content;
    private ScrollView currentScroll;
    private String renderedDestination;
    private String page = "Inbox";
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
    private boolean demo;
    private boolean archiveReady;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        selectIntentTab(getIntent());
        rules = new InboxRules(this);
        boolean dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            PAPER = 0xFF101B18; OUTLINE = 0xFF3C574C; INK = 0xFFF0F7F4; MUTED = 0xFFB0C7BE;
            DEEP = 0xFF17382E; PINE = 0xFF9BE4C0; PALE = 0xFF22362E; MINT = 0xFF254638;
            MINT_INK = 0xFF9BE4C0; EXPENSE_BAR = 0xFFFF9C7F; SURFACE = 0xFF192924;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        models = new ModelSettings(this);
        phoneRegion = ContactNames.region(this);
        store = new WorkbenchStore(this);
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(SURFACE);
        if (!dark) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        render();
        run(() -> new InboxData(store.read()), result -> { setInbox(result); archiveReady = true; render(); scheduleRecentSms(); });
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (selectIntentTab(intent)) {
            clearSelection();
            visible = RECENT_MESSAGES;
            render();
            scheduleRecentSms();
        }
    }

    private boolean selectIntentTab(Intent intent) {
        if (FinanceAlerts.OPEN_SPENDING.equals(intent.getAction())) {
            page = "Spending";
            month = YearMonth.now(zone);
            return true;
        }
        String tab = intent.getStringExtra(TAB_EXTRA);
        if (tab == null || "Trips".equals(tab) || !Arrays.asList(TABS).contains(tab)) return false;
        page = tab;
        return true;
    }

    private void render() {
        String destination = page + ("Inbox".equals(page) ? Objects.toString(threadSender, "")
            : "Spending".equals(page) ? month.toString() : "");
        int previousY = currentScroll != null && destination.equals(renderedDestination) ? currentScroll.getScrollY() : 0;
        renderedDestination = destination;
        inboxRows = null;
        inboxCount = null;
        selectionCount = null;
        deleteSelected = null;
        selectShown = null;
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
        String heading = "Inbox".equals(page) && threadSender != null ? "Conversation" : page;
        var screenTitle = text(title, heading, 29, INK, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) screenTitle.setAccessibilityHeading(true);
        if ("Inbox".equals(page) && archiveReady) {
            var overflow = control(header, "⋮", false, "chip", () -> {});
            overflow.setTextSize(23);
            overflow.setContentDescription("More inbox actions");
            overflow.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
            overflow.setOnClickListener(view -> inboxActions(overflow));
        }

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
        content.setPadding(dp(16), 0, dp(16), dp(20));
        wrapper.addView(content, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        switch (page) {
            case "Spending": spending(); break;
            case "Settings": workbenchSettings(); break;
            case "Backup": backup(); break;
            default: inbox();
        }
        if (previousY != 0) scroll.post(() -> scroll.scrollTo(0, previousY));

        var divider = new View(this);
        divider.setBackgroundColor(OUTLINE);
        root.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        var navigation = new LinearLayout(this);
        navigation.setBackgroundColor(SURFACE);
        navigation.setPadding(dp(8), dp(4), dp(8), dp(5));
        root.addView(navigation);
        for (int i = 0; i < TABS.length; i++) navigationTab(navigation, TABS[i], TAB_ICONS[i]);
    }

    private void navigationTab(LinearLayout navigation, String destination, int iconResource) {
        boolean selected = page.equals(destination);
        var tab = column();
        tab.setGravity(Gravity.CENTER);
        tab.setMinimumHeight(dp(60));
        tab.setPadding(dp(4), dp(3), dp(4), 0);
        tab.setBackground(touchShape(selected ? PALE : SURFACE, 16));
        var layout = new LinearLayout.LayoutParams(0, -1, 1);
        layout.setMargins(dp(3), 0, dp(3), 0);
        navigation.addView(tab, layout);
        var icon = new ImageView(this);
        icon.setImageResource(iconResource);
        icon.setColorFilter(selected ? PINE : MUTED);
        tab.addView(icon, new LinearLayout.LayoutParams(dp(21), dp(21)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var label = text(tab, destination, 12, selected ? PINE : MUTED, selected);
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
            if ("Trips".equals(destination)) {
                if (busy) { toast("Please wait for the current change to finish."); return; }
                reloadAfterTrips = true;
                startActivity(new Intent(this, TripActivity.class));
                return;
            }
            if (!selected) {
                clearSelection();
                page = destination;
                visible = RECENT_MESSAGES;
                render();
                if ("Inbox".equals(page)) scheduleRecentSms();
            }
        });
    }

    private void inboxActions(View anchor) {
        var menu = new PopupMenu(this, anchor);
        if (threadSender != null) menu.getMenu().add("Workbench sender options")
            .setOnMenuItemClickListener(item -> { senderOptions(threadSender); return true; });
        menu.getMenu().add(canReadSms() ? "Refresh from phone" : "Connect phone SMS")
            .setOnMenuItemClickListener(item -> { connectSms(); return true; });
        if (!canReadContacts()) menu.getMenu().add("Show contact names")
            .setOnMenuItemClickListener(item -> { connectContacts(); return true; });
        menu.getMenu().add("Import SMS XML")
            .setOnMenuItemClickListener(item -> { choose(IMPORT, false); return true; });
        if (demo) menu.getMenu().add("Exit sample inbox")
            .setOnMenuItemClickListener(item -> { exitDemo(); return true; });
        menu.show();
    }

    private void inbox() {
        if (!archiveReady) {
            var loading = card(content, SURFACE);
            text(loading, "Opening your inbox…", 16, MUTED, false);
            return;
        }
        if (messages.isEmpty()) {
            var welcome = card(content, DEEP);
            text(welcome, "Organize your texts", 24, Color.WHITE, true);
            text(welcome, "Import messages from your phone to sort, search and track them on this device.", 15, ON_DEEP, false);
            control(welcome, canReadSms() ? "Refresh from phone" : "Connect phone SMS", true, "mint", this::connectSms);
            button(content, "Import SMS XML", () -> choose(IMPORT, false));
            button(content, "Try sample data", this::openDemo);
            button(content, "New SMS", () -> composeSms(""));
            return;
        }
        if (threadSender != null) {
            var thread = card(content, SURFACE);
            text(thread, senderName(threadSender), 21, INK, true);
            if (android.telephony.PhoneNumberUtils.isGlobalPhoneNumber(threadSender)) {
                control(thread, "Reply in SMS app", true, "normal", () -> composeSms(threadSender));
            }
            button(thread, grouped ? "Back to conversations" : "Back to all messages", this::closeConversation);
        } else {
            var actions = new LinearLayout(this);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            content.addView(actions);
            inboxCount = text(actions, inboxCountText(), 14, MUTED, false);
            inboxCount.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            control(actions, "+ New SMS", true, "chip", () -> composeSms(""));
            var modes = new LinearLayout(this);
            content.addView(modes);
            var list = splitControl(modes, "Messages", !grouped, () -> changeInboxView(false));
            var conversations = splitControl(modes, "Conversations", grouped, () -> changeInboxView(true));
            list.setSelected(!grouped);
            conversations.setSelected(grouped);
        }

        if (selecting) {
            var selection = card(content, SURFACE);
            selectionCount = text(selection, "", 17, INK, true);
            selectionCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            var actions = new LinearLayout(this);
            selection.addView(actions);
            selectShown = splitControl(actions, "Select shown", false, this::toggleShownSelection);
            splitControl(actions, "Cancel", false, () -> { clearSelection(); render(); });
            deleteSelected = control(selection, "Delete selected", true, "normal", this::confirmDelete);
        } else {
            var actions = new LinearLayout(this);
            content.addView(actions);
            int filters = inboxFilter.activeCount();
            splitControl(actions, filters == 0 ? "Advanced filters" : "Filters (" + filters + ")",
                filters > 0, this::showInboxFilters);
            if (!grouped || threadSender != null) {
                splitControl(actions, "Select messages", false, () -> { selecting = true; render(); });
            }
        }

        var searchRow = new LinearLayout(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setBackground(outlinedSurface());
        content.addView(searchRow);
        var search = new EditText(this);
        search.setSingleLine();
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setHint("Search messages, names or numbers");
        search.setText(query);
        search.setTextSize(15);
        search.setTextColor(INK);
        search.setHintTextColor(MUTED);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setPadding(dp(14), 0, dp(10), 0);
        search.setMinHeight(dp(52));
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
        options.addAll(Arrays.asList(Ledger.LABELS));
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
            var selected = buttons.get(options.indexOf(filter));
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
        for (var item : messages) {
            if (thread != null && !thread.equals(senderKeys.computeIfAbsent(item.sender, this::conversationKey))) continue;
            if (!inboxFilter.matches(item, zone, inboxFilter.sender().isEmpty() ? "" : sender(item))) continue;
            if (!term.isEmpty() && !item.sender.toLowerCase(Locale.ROOT).contains(term)
                    && !item.body.toLowerCase(Locale.ROOT).contains(term)
                    && !sender(item).toLowerCase(Locale.ROOT).contains(term)) continue;
            boolean hidden = rules.on("hide", InboxRules.senderId(item.sender));
            if (thread == null && hidden != "Filtered senders".equals(filter)) continue;
            if ("Unread".equals(filter) && !rules.unread(item)) continue;
            if ("Starred".equals(filter) && !item.starred) continue;
            if (Arrays.asList(Ledger.LABELS).contains(filter) && !filter.equals(Ledger.label(item))) continue;
            matching.add(item);
        }
        if (grouped && threadSender == null) {
            showConversations(rows, matching);
            return;
        }
        if (threadSender == null && term.isEmpty() && "All".equals(filter) && inboxFilter.activeCount() == 0) {
            rowsHeading(rows, "Recent messages");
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
            String tagText = transaction != null ? transaction.kind.label + " · " + money(transaction.amount)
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

        var dialog = new AlertDialog.Builder(this).setTitle("Advanced filters").setView(scroll)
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
        new AlertDialog.Builder(this).setTitle("Delete " + quantity + "?")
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
        new AlertDialog.Builder(this).setTitle(senderName(sender)).setItems(options, (dialog, which) -> {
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
        if ("Inbox".equals(page) && selecting) {
            clearSelection();
            render();
        } else if ("Inbox".equals(page) && threadSender != null) {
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
        new AlertDialog.Builder(this).setTitle("Show saved contact names")
            .setMessage("Workbench matches SMS numbers to phone contacts on this device. Contact names stay out of spending reports and backups.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue", (dialog, choice) ->
                requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, PHONE_CONTACTS)).show();
    }

    private void refreshContacts() {
        if (!canReadContacts()) {
            if (contactNames != null) {
                contactNames = null;
                if ("Inbox".equals(page)) render();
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
                if (changed && "Inbox".equals(page)) render();
            });
        });
    }

    private void spending() {
        var totals = spendingByMonth.getOrDefault(month, Collections.emptyMap());
        var selected = analytics.getOrDefault(month, new MonthAnalytics());
        var summary = card(content, DEEP);
        var controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        summary.addView(controls);
        monthButton(controls, "‹", "Previous month", -1);
        TextView monthTitle = text(controls, month.format(MONTH_TITLE), 16, ON_DEEP, true);
        monthTitle.setGravity(Gravity.CENTER);
        monthTitle.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        monthButton(controls, "›", "Next month", 1).setEnabled(month.isBefore(YearMonth.now(zone)));
        text(summary, "Personal spending", 14, ON_DEEP, false);
        text(summary, money(Ledger.total(totals)), 36, Color.WHITE, true);
        var metrics = new LinearLayout(this);
        metrics.setBaselineAligned(false);
        summary.addView(metrics);
        cashFlowMetric(metrics, "Identified income", selected.total.income);
        cashFlowMetric(metrics, "Net flow", selected.total.incoming.subtract(selected.total.expenses));
        text(summary, "Cash outflow  " + money(selected.total.expenses), 13, ON_DEEP, false);
        text(summary, "Other incoming credits  " + money(selected.total.otherCredits()), 13, ON_DEEP, false);
        if (selected.total.repayments.signum() > 0) {
            text(summary, "Confirmed SMS repayments  " + money(selected.total.repayments), 13, ON_DEEP, false);
        }
        text(summary, "Based on SMS detected for this month.", 13, ON_DEEP, false);
        var actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(actions);
        text(actions, selected.messages + " SMS analyzed", 14, MUTED, false)
            .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (!month.equals(YearMonth.now(zone))) control(actions, "This month", false, "chip", () -> {
            month = YearMonth.now(zone);
            render();
        });
        if (!demo) control(actions, canReadSms() ? "Refresh" : "Connect SMS", false, "chip", this::connectSms)
            .setContentDescription(canReadSms() ? "Refresh from phone" : "Connect phone SMS");
        if (archiveReady) {
            var finance = new LinearLayout(this);
            content.addView(finance);
            splitControl(finance, "Search expenses", false, () -> dailyScreen().search());
            splitControl(finance, "Budgets", false, () -> dailyScreen().budgets());
            button(content, "Upcoming bills and reminders", () -> dailyScreen().reminders());
            button(content, "Owed to me", this::showOwed);
        }
        if (archiveReady && (!messages.isEmpty() || canReadSms())) {
            button(content, "Analyze and apply categories", this::applyAllCategories);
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
        button(report, "View monthly statistics", () -> new AlertDialog.Builder(this)
            .setTitle("Monthly spending statistics").setMessage(snapshot.stats()).setPositiveButton("Done", null).show());
        control(report, "Open in ChatGPT", !models.preferServer(), "normal", () -> new AlertDialog.Builder(this)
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
            var dialog = new AlertDialog.Builder(this).setTitle("SMS analysis complete")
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
        metric.setBackground(shape(0xFF224D43, 12));
        metric.setPadding(dp(10), dp(7), dp(10), dp(7));
        text(metric, label, 13, ON_DEEP, false);
        text(metric, money(value), 17, Color.WHITE, true);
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
            var row = text(activity, (repayment ? "Repayment" : transaction.kind.label) + "  ·  " + money(transaction.amount)
                + "  ·  " + MESSAGE_DATE.format(Instant.ofEpochMilli(message.date).atZone(zone)), 15, INK, false);
            row.setMinHeight(dp(48));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(touchShape(SURFACE, 8));
            row.setOnClickListener(view -> showMessage(message));
        }
    }

    private void showMessage(Ledger.Message message) {
        if (rules.unread(message)) rules.read(message, true);
        String name = sender(message);
        String details = name.equals(message.sender) || message.sender.isEmpty()
            ? message.body : message.sender + "\n\n" + message.body;
        var scroll = new ScrollView(this);
        var messagePanel = column();
        messagePanel.setPadding(dp(20), dp(8), dp(20), dp(12));
        scroll.addView(messagePanel);
        text(messagePanel, details, 16, INK, false).setTextIsSelectable(true);
        numberChips(messagePanel, message, 6);
        var noteAction = Ledger.expense(message) == null ? null : button(messagePanel, "Notes, tags and category", () -> {});
        boolean reminder = DueReminder.from(message, daily) != null || "Reminders".equals(Ledger.label(message));
        var reminderAction = reminder ? button(messagePanel, "Reminder details", () -> {}) : null;
        var readAction = message.type == 1 ? button(messagePanel, "Mark unread in Workbench", () -> {}) : null;
        var dialog = new AlertDialog.Builder(this).setTitle(name).setView(scroll)
            .setNegativeButton("Close", null)
            .setPositiveButton(message.starred ? "Unstar" : "Star", (view, choice) -> star(message));
        if (message.type == 1 && OtpCode.isOtp(message.body)) {
            dialog.setNeutralButton("Copy OTP", (view, choice) -> copyOtpFromMessage(message.body));
        } else if (message.transaction() != null && message.transaction().kind == FinanceSms.Kind.EXPENSE) {
            dialog.setNeutralButton("Category", (view, choice) -> editCategory(message));
        } else if (!message.sender.isEmpty() && threadSender == null) {
            dialog.setNeutralButton("Conversation", (view, choice) -> openConversation(message.sender));
        }
        var split = Ledger.expense(message) == null ? null
            : button(messagePanel, message.hasSplit() ? "Edit category split" : "Split expense", () -> {});
        var people = Ledger.expense(message) == null ? null
            : button(messagePanel, message.hasPeople() ? "People split and repayments" : "Split with people", () -> {});
        var opened = dialog.show();
        if (noteAction != null) noteAction.setOnClickListener(view -> { opened.dismiss(); dailyScreen().edit(message); });
        if (reminderAction != null) reminderAction.setOnClickListener(view -> {
            opened.dismiss();
            dailyScreen().editReminder(message, DueReminder.from(message, daily));
        });
        if (readAction != null) readAction.setOnClickListener(view -> { rules.read(message, false); opened.dismiss(); render(); });
        if (people != null) {
            showSplitIcon(people);
            people.setOnClickListener(view -> {
                opened.dismiss();
                openPeopleExpense(message, null);
            });
        }
        if (split != null) {
            showSplitIcon(split);
            split.setOnClickListener(view -> {
                opened.dismiss();
                editCategorySplit(message, null);
            });
        }
    }

    private void showSplitIcon(Button button) {
        var icon = (android.graphics.drawable.AnimatedVectorDrawable) getDrawable(R.drawable.split_branch_animated);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
        button.setCompoundDrawablePadding(dp(8));
        button.post(icon::start);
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
                new AlertDialog.Builder(this).setTitle("Choose a number to copy")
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
            new AlertDialog.Builder(this).setTitle("Choose the OTP to copy")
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
        var dialog = new AlertDialog.Builder(this).setTitle("Select the OTP").setView(scroll)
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

    private void workbenchSettings() {
        button(content, "Workbench PIN lock", this::configureLock);
        var ai = card(content, SURFACE);
        text(ai, "ChatGPT and model server", 21, INK, true);
        text(ai, models.preferServer() ? "Default: Model server" : "Default: ChatGPT app", 14, MINT_INK, true);
        text(ai, "Choose the ChatGPT app or a connected OpenAI or Ollama server.", 14, MUTED, false);
        if (models.configured()) {
            text(ai, "Saved server  ·  " + java.net.URI.create(models.baseUrl()).getHost(), 13, MUTED, false);
        }
        button(ai, "Configure model server", () -> modelConfiguration(null));
        if (models.configured()) {
            button(ai, models.preferServer() ? "Use ChatGPT app by default" : "Use model server by default", () -> {
                if (busy) return;
                models.chooseServer(!models.preferServer());
                render();
            });
            button(ai, "Remove model server", () -> new AlertDialog.Builder(this).setTitle("Remove model server?")
                .setMessage("This clears the saved server and access token from Workbench.")
                .setNegativeButton("Cancel", null).setPositiveButton("Remove", (dialog, which) -> {
                    if (busy) return;
                    models.clear();
                    render();
                }).show());
        }
        notificationControls(true);
        notificationControls(false);
        var about = card(content, SURFACE);
        text(about, "About", 19, INK, true);
        text(about, getString(R.string.app_name), 15, INK, true);
        text(about, installedVersion(), 14, MUTED, false);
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
        var dialog = new AlertDialog.Builder(this).setTitle("Configure model server").setView(fields)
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
        boolean active = optedIn && FinanceAlerts.canReceive(this) && FinanceAlerts.canNotify(this, otp);
        text(settings, active ? "On" : optedIn ? "Permissions needed" : "Off", 14, MINT_INK, true);
        button(settings, active ? "Turn off alerts" : otp ? "Enable OTP alerts" : "Enable financial SMS alerts", () -> {
            if (active) disableAlerts(otp);
            else configureAlerts(otp);
        });
        if (optedIn && !active) button(settings, "Turn off alerts", () -> disableAlerts(otp));
    }

    private void configureAlerts(boolean otp) {
        if (FinanceAlerts.canReceive(this)) {
            enableNotificationDelivery(otp);
            return;
        }
        new AlertDialog.Builder(this).setTitle(otp ? "Enable OTP alerts" : "Enable financial SMS alerts")
            .setMessage("Allow Workbench to recognize these alerts in new texts. SMS analysis stays on this device.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue", (dialog, choice) ->
                requestPermissions(new String[]{Manifest.permission.RECEIVE_SMS}, otp ? OTP_SMS : ALERT_SMS)).show();
    }

    private void disableAlerts(boolean otp) {
        FinanceAlerts.setOptIn(this, otp, false);
        render();
    }

    private void enableNotificationDelivery(boolean otp) {
        FinanceAlerts.createChannel(this, otp);
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, otp ? OTP_NOTIFICATIONS : ALERT_NOTIFICATIONS);
        } else {
            finishEnablingAlerts(otp);
        }
    }

    private void finishEnablingAlerts(boolean otp) {
        if (FinanceAlerts.canReceive(this) && FinanceAlerts.canNotify(this, otp)) {
            FinanceAlerts.setOptIn(this, otp, true);
            render();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Notification permission unavailable")
            .setMessage("Allow Workbench notifications and enable the corresponding channel in Android settings. Then return here to enable alerts.")
            .setNegativeButton("Close", null)
            .setPositiveButton("Settings", (dialog, choice) -> startActivity(
                new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())))
            .show();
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
            flowColumn(row, start + "–" + Math.min(days, start + 6), shown.get(index), peak, false);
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
        text(chart, "● Identified income", 13, PINE, true);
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
        addFlowBar(pair, flow.income, peak, PINE);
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

    private void categoryChart(SpendingReport report) {
        var chart = card(content, SURFACE);
        text(chart, "Spending by category", 19, INK, true);
        String largest = report.largestKnownCategory();
        if (largest != null) text(chart, "Largest identified category: " + largest, 14, MINT_INK, true);
        text(chart, "Tap any category, then tap an expense to change its category.", 13, MUTED, false);
        var unresolved = report.totals.getOrDefault("Other", BigDecimal.ZERO)
            .add(report.totals.getOrDefault("Payments", BigDecimal.ZERO));
        distributionBar(chart, "Assigned to spending categories",
            SpendingReport.percent(report.total.subtract(unresolved), report.total),
            ratio(report.total.subtract(unresolved), report.total), PINE);
        if (unresolved.signum() > 0) text(chart, money(unresolved) + " in Other and Payments to review.", 13, MUTED, false);
        if (!demo && (report.totals.containsKey("Other") || report.totals.containsKey("Payments"))) {
            button(chart, "Categorize with ChatGPT", this::prepareCategoryReview);
        }
        if (!demo && !categoryReviewState().getString("batch", "").isEmpty()) {
            button(chart, "Paste GPT categories", this::pasteCategoryReview);
        }
        for (var entry : report.ranked) {
            String name = entry.getKey();
            var line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(dp(48));
            line.setBackground(touchShape(SURFACE, 8));
            line.setOnClickListener(view -> categoryExpenses(name, 0));
            line.setFocusable(true);
            chart.addView(line);
            TextView category = text(line, name, 14, INK, true);
            category.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            double share = ratio(entry.getValue(), report.total);
            text(line, money(entry.getValue()) + "  ·  " + SpendingReport.percent(entry.getValue(), report.total) + "  ›",
                13, MUTED, false);
            text(chart, report.counts.getOrDefault(name, 0) + " TXN", 11, MUTED, false);
            var track = new LinearLayout(this);
            track.setBackground(shape(PALE, 5));
            var spacing = new LinearLayout.LayoutParams(-1, dp(8));
            spacing.bottomMargin = dp(8);
            chart.addView(track, spacing);
            var fill = new View(this);
            fill.setBackground(shape("Other".equals(name) || "Payments".equals(name) ? EXPENSE_BAR : PINE, 5));
            track.addView(fill, new LinearLayout.LayoutParams(0, -1, (float) share));
            if (share < 1) track.addView(new View(this), new LinearLayout.LayoutParams(0, -1, (float) (1 - share)));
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
                new AlertDialog.Builder(this).setTitle("No merchant hints found")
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
            var dialog = new AlertDialog.Builder(this).setTitle("Review GPT request").setView(fields)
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
        new AlertDialog.Builder(this).setTitle("Send merchant hints?")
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
        var dialog = new AlertDialog.Builder(this).setTitle("Paste GPT categories").setView(fields)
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
        var dialog = new AlertDialog.Builder(this).setTitle("Select categories to apply")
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
        String[] rows = new String[end - start];
        for (int i = start; i < end; i++) {
            var item = matches.get(i);
            String hint = CategoryReview.hint(item.body);
            rows[i - start] = money(adjustments.allocations(item).get(category)) + " · " + sender(item) + " · "
                + MESSAGE_DATE.format(Instant.ofEpochMilli(item.date).atZone(zone))
                + (hint.isEmpty() ? "" : "\n" + hint);
        }
        var dialog = new AlertDialog.Builder(this).setTitle(category + " · " + matches.size() + " expenses")
            .setItems(rows, (view, index) -> editCategory(matches.get(start + index), () -> categoryExpenses(category, start)))
            .setNeutralButton("Close", null);
        if (start > 0) dialog.setNegativeButton("Previous", (view, index) -> categoryExpenses(category, start - 40));
        if (end < matches.size()) dialog.setPositiveButton("More", (view, index) -> categoryExpenses(category, end));
        dialog.show();
    }

    private void editCategory(Ledger.Message message) {
        editCategory(message, null);
    }

    private void editCategory(Ledger.Message message, Runnable returnToList) {
        if (message.hasSplit()) {
            new AlertDialog.Builder(this).setTitle("Edit split expense")
                .setItems(new String[]{"Category split", "People split and repayments"}, (view, which) -> {
                    if (which == 0) editCategorySplit(message, returnToList);
                    else openPeopleExpense(message, returnToList);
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
        if (transaction != null) text(view, money(transaction.amount) + "  ·  "
            + MESSAGE_DATE.format(Instant.ofEpochMilli(message.date).atZone(zone)), 15, MUTED, false);
        String currentCategory = Ledger.category(message);
        text(view, "Current category  ·  " + currentCategory, 14, MINT_INK, true);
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
        var choices = new RadioGroup(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        view.addView(choices);
        var options = new ArrayList<String>();
        options.add(null);
        options.addAll(Arrays.asList(Ledger.CATEGORIES));
        if (!message.hasPeople()) options.add(Ledger.EXCLUDED);
        int current = options.indexOf(message.categoryOverride);
        int[] ids = new int[options.size()];
        for (int index = 0; index < options.size(); index++) {
            String category = options.get(index);
            RadioButton choice = new RadioButton(this);
            ids[index] = View.generateViewId();
            choice.setId(ids[index]);
            choice.setText(category == null ? "Automatic  ·  " + Ledger.category(original) : category);
            choice.setMinHeight(dp(48));
            choice.setTextSize(15);
            choice.setTextColor(Ledger.EXCLUDED.equals(category) ? EXPENSE_BAR : INK);
            choices.addView(choice);
        }
        choices.check(ids[current]);
        var builder = new AlertDialog.Builder(this).setTitle("Change spending category").setView(scroll)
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
        choices.setOnCheckedChangeListener((group, id) -> saveButton.setEnabled(id != ids[current]));
        saveButton.setOnClickListener(clicked -> {
            if (busy) { toast("Another operation is in progress."); return; }
            int selected = 0;
            while (selected < ids.length && ids[selected] != choices.getCheckedRadioButtonId()) selected++;
            if (selected == current || selected == ids.length) return;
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
        var dialog = new AlertDialog.Builder(this).setTitle("Split expense by category").setView(scroll)
            .setNegativeButton("Cancel", (view, choice) -> { if (returnToList != null) returnToList.run(); })
            .setPositiveButton("Save split", null).create();
        var add = button(panel, "Add category", () -> {});
        if (message.hasSplit()) button(panel, "Remove category split", () -> confirmRemoveCategorySplit(message, dialog, returnToList));
        if (returnToList != null) dialog.setOnCancelListener(view -> returnToList.run());
        dialog.show();
        var save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable refresh = () -> {
            add.setEnabled(items.size() < Ledger.CATEGORIES.length);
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
            for (String category : Ledger.CATEGORIES) {
                int index = Arrays.asList(Ledger.CATEGORIES).indexOf(category);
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
            parts.add(new CategorySplit.Part(Ledger.CATEGORIES[category], amount));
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
        var spinner = new Spinner(this, Spinner.MODE_DROPDOWN);
        var entries = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        entries.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(entries);
        spinner.setContentDescription(label);
        spinner.setMinimumHeight(dp(48));
        return spinner;
    }

    private void appendSplitRow(LinearLayout container, List<SplitRow> rows, String category, long paise, Runnable refresh) {
        var block = card(container, SURFACE);
        var spinner = splitSpinner("Spending category", Ledger.CATEGORIES);
        block.addView(spinner);
        spinner.setSelection(Arrays.asList(Ledger.CATEGORIES).indexOf(category));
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
        new AlertDialog.Builder(this).setTitle("Remove category split?")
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
        var dialog = new AlertDialog.Builder(this).setTitle("People split").setView(scroll)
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
        button(panel, "Remove people split", () -> new AlertDialog.Builder(this).setTitle("Remove people split?")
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
        var dialog = new AlertDialog.Builder(this).setTitle("Split with people").setView(scroll)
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
        var dialog = new AlertDialog.Builder(this).setTitle("Owed to me").setView(scroll).setPositiveButton("Close", null).create();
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
        new AlertDialog.Builder(this).setTitle(person).setItems(labels, (view, choice) -> {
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
        var editor = new AlertDialog.Builder(this).setTitle(share.name() + " · Repayments").setView(scroll)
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
                new AlertDialog.Builder(this).setTitle("Remove repayment?")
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
        var dialog = new AlertDialog.Builder(this).setTitle("Record repayment from " + share.name()).setView(fields)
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
        new AlertDialog.Builder(this).setTitle("Confirm repayment from " + share.name() + "?")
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

    private String money(BigDecimal value) {
        var format = java.text.NumberFormat.getNumberInstance(new Locale("en", "IN"));
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return "₹" + format.format(value);
    }

    private void backup() {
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
        else if (messages.isEmpty()) button(content, "Try sample data", this::openDemo);
    }

    private boolean canReadSms() {
        return checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    private void connectSms() {
        if (!archiveReady) return;
        if (busy) { toast("Another operation is in progress."); return; }
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            toast("This device does not provide a phone SMS inbox.");
            return;
        }
        if (canReadSms()) {
            syncSms();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Read SMS on this phone")
            .setMessage("Allow access to copy received and sent texts into Workbench. Copies stay on this device unless you export a backup. Expense reports use aggregated amounts and counts.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue", (dialog, choice) ->
                requestPermissions(new String[]{Manifest.permission.READ_SMS}, PHONE_SMS)).show();
    }

    @Override protected void onStart() {
        super.onStart();
        if (reloadAfterTrips && !busy && !demo) {
            reloadAfterTrips = false;
            run(() -> new InboxData(store.read()), result -> { setInbox(result); render(); scheduleRecentSms(); });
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

    private void scheduleRecentSms() {
        mainHandler.removeCallbacks(refreshRecent);
        if (inboxForeground && archiveReady && !demo && canReadSms() && "Inbox".equals(page)) {
            mainHandler.postDelayed(refreshRecent, 350);
        }
    }

    private void refreshRecentSms() {
        if (!inboxForeground || !archiveReady || demo || !canReadSms() || !"Inbox".equals(page)) return;
        if (busy) {
            scheduleRecentSms();
            return;
        }
        List<Ledger.Message> existing = messages;
        Set<String> deleted = deletedMessages;
        run(() -> {
            List<Ledger.Message> merged;
            try {
                merged = Archive.merge(existing, PhoneInbox.latest(getContentResolver(), RECENT_MESSAGES, deleted));
            } catch (IOException error) {
                return null;
            }
            if (merged.size() == existing.size()) return null;
            var updated = new InboxData(merged);
            save(merged);
            return updated;
        }, updated -> {
            if (updated == null || demo) return;
            setInbox(updated);
            if (!"Inbox".equals(page)) return;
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
        if (archiveReady) render();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (grants.length == 0) return;
        if (request == PHONE_CONTACTS) {
            if (canReadContacts()) refreshContacts();
            else new AlertDialog.Builder(this).setTitle("Contact access unavailable")
                .setMessage("You can allow Contacts in Workbench’s Android app permissions.")
                .setNegativeButton("Close", null)
                .setPositiveButton("App info", (dialog, choice) -> startActivity(new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)))).show();
            if (canReadContacts()) render();
            return;
        }
        if (request == ALERT_SMS || request == OTP_SMS) {
            if (FinanceAlerts.canReceive(this)) enableNotificationDelivery(request == OTP_SMS);
            else showSmsPermissionUnavailable();
            return;
        }
        if (request == ALERT_NOTIFICATIONS || request == OTP_NOTIFICATIONS) {
            finishEnablingAlerts(request == OTP_NOTIFICATIONS);
            return;
        }
        if (request != PHONE_SMS) return;
        if (canReadSms()) {
            watchRecentSms();
            syncSms();
            return;
        }
        if (shouldShowRequestPermissionRationale(Manifest.permission.READ_SMS)) {
            toast("SMS access was declined. You can also import an SMS backup XML.");
            return;
        }
        showSmsPermissionUnavailable();
    }

    private void showSmsPermissionUnavailable() {
        new AlertDialog.Builder(this).setTitle("SMS access unavailable")
            .setMessage("Check SMS permission in App info. Some installers restrict access to SMS. If the permission switch is unavailable, use SMS XML import.")
            .setNegativeButton("Close", null)
            .setPositiveButton("App info", (dialog, choice) ->
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)))).show();
    }

    private void syncSms() {
        toast("Reading phone SMS…");
        ingest(() -> PhoneInbox.read(getContentResolver()), "Phone SMS synced.", "No SMS found on this phone.",
            "Spending".equals(page) ? "Spending" : "Inbox");
    }

    private final class InboxData {
        final List<Ledger.Message> items;
        final Set<String> deleted;
        final Map<YearMonth, Map<String, BigDecimal>> totals;
        final Map<YearMonth, MonthAnalytics> analytics;
        final FinanceAdjustments adjusted;
        final DailyLedger finance;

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
            this.totals = Ledger.monthlyTotals(items, zone, adjusted);
            this.analytics = MonthAnalytics.index(items, zone, adjusted);
        }
    }

    private DailyScreen dailyScreen() { return new DailyScreen(this, zone, month, messages, adjustments, daily); }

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
        adjustments = data.adjusted;
        daily = data.finance;
        if (!demo) {
            var snapshot = new WorkbenchData(new Archive.State(messages, deletedMessages), Collections.emptyList(), daily);
            worker.execute(() -> BillNotifier.schedule(getApplicationContext(), snapshot));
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
            if (action == BACKUP_FOLDER) {
                scheduleBackups(uri, data.getFlags());
            } else if (action == IMPORT) {
                ingest(() -> readXml(uri));
            } else if (action == RESTORE || action == BACKUP) {
                passphrase(action, uri);
            }
        });
    }

    private void scheduleBackups(Uri folder, int granted) {
        var fields = column();
        var key = secret("Backup passphrase (12+ characters)");
        var again = secret("Repeat passphrase");
        fields.addView(key);
        fields.addView(again);
        text(fields, "Workbench uses this passphrase to create and verify a new encrypted file in the chosen folder.", 14, MUTED, false);
        var dialog = new AlertDialog.Builder(this).setTitle("Enable scheduled backups").setView(fields)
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
        var dialog = new AlertDialog.Builder(this).setTitle(exporting ? "Encrypt backup" : "Unlock backup")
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
            result.add(new Ledger.Message(sender, body, date, type, false));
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
        new AlertDialog.Builder(this).setTitle("Send spending statistics?")
            .setMessage("Send category amounts, counts and the previous month's detected total to " + models.baseUrl() + ".")
            .setNegativeButton("Cancel", null).setPositiveButton("Generate", (dialog, which) -> {
                toast("Generating report…");
                run(() -> requestReport(models.baseUrl() + "/report", models.token(), report), result ->
                    new AlertDialog.Builder(this).setTitle("Spending report · " + report.month)
                        .setMessage(report.stats() + "\n\n" + result).setPositiveButton("Done", null).show());
            }).show();
    }

    private String requestReport(String address, String token, SpendingReport report) throws Exception {
        var amounts = new JSONObject();
        for (var entry : report.totals.entrySet()) amounts.put(entry.getKey(), entry.getValue().toPlainString());
        var payload = new JSONObject().put("month", report.month.toString()).put("categories", amounts)
            .put("counts", new JSONObject(report.counts));
        if (report.counts.values().stream().mapToInt(Integer::intValue).sum() != report.count()) {
            payload.put("expense_count", report.count());
        }
        if (report.personalShares) payload.put("spending_basis", "personal_share");
        if (report.previousTotal != null) payload.put("previous_total", report.previousTotal.toPlainString());
        return postModelJson(address, token, payload).getString("report");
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

    private interface Task<T> { T run() throws Exception; }

    private <T> void run(Task<T> task, java.util.function.Consumer<T> done) {
        if (busy) return;
        busy = true;
        worker.execute(() -> {
            try {
                T value = task.run();
                runOnUiThread(() -> { busy = false; if (!isDestroyed()) done.accept(value); });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    busy = false;
                    if (!isDestroyed()) {
                        String detail = error instanceof javax.crypto.AEADBadTagException
                            ? "Wrong passphrase or damaged backup."
                            : error instanceof IOException ? error.getMessage() : "Check the file format or connection and retry.";
                        new AlertDialog.Builder(this).setTitle("Could not complete the operation")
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

    private TextView text(LinearLayout container, String value, int size, int color, boolean bold) {
        var view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setPadding(0, dp(5), 0, dp(5));
        container.addView(view);
        return view;
    }

    private LinearLayout card(LinearLayout container, int color) {
        var card = column();
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.setMargins(0, dp(8), 0, dp(4));
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackground(color == SURFACE ? outlinedSurface() : shape(color, 20));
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
        return new RippleDrawable(ColorStateList.valueOf(0x24004A3B), shape(color, radius), null);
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
