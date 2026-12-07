package app.smsworkbench;
import app.smsworkbench.core.privacy.SensitiveClipboard;

import android.Manifest;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.telephony.PhoneNumberUtils;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Coordinates the source SMS inbox, conversations view, search/filtering, batch selection, and contact loading. */
final class InboxController {
    private InboxController() {}

    private static final class FilterDates {
        LocalDate from;
        LocalDate through;

        FilterDates(LocalDate from, LocalDate through) {
            this.from = from;
            this.through = through;
        }
    }

    static void inboxActions(MainActivity host, View anchor) {
        var menu = new PopupMenu(host, anchor);
        if (host.threadSender != null) menu.getMenu().add("Workbench sender options")
            .setOnMenuItemClickListener(item -> { senderOptions(host, host.threadSender); return true; });
        menu.getMenu().add(host.smsActionLabel())
            .setOnMenuItemClickListener(item -> { host.startConnectSms(); return true; });
        if (!BuildConfig.FINANCE_ONLY && !canReadContacts(host)) menu.getMenu().add("Show contact names")
            .setOnMenuItemClickListener(item -> { connectContacts(host); return true; });
        menu.getMenu().add("Import SMS XML")
            .setOnMenuItemClickListener(item -> { host.choose(MainActivity.IMPORT, false); return true; });
        if (host.demo) menu.getMenu().add("Exit sample inbox")
            .setOnMenuItemClickListener(item -> { host.exitDemo(); return true; });
        menu.show();
    }

    static ImageButton inboxIcon(
            MainActivity host,
            LinearLayout parent,
            int drawable,
            String label,
            boolean selected,
            Runnable action
    ) {
        var icon = new ImageButton(host);
        icon.setImageResource(drawable);
        icon.setColorFilter(selected ? host.PINE : host.INK);
        icon.setBackground(host.touchShape(selected ? host.PALE : host.SURFACE, 12));
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setContentDescription(label);
        icon.setTooltipText(label);
        icon.setSelected(selected);
        icon.setOnClickListener(view -> action.run());
        var placed = new LinearLayout.LayoutParams(host.dp(48), host.dp(48));
        placed.setMarginStart(host.dp(2));
        parent.addView(icon, placed);
        return icon;
    }

    static void inbox(MainActivity host) {
        if (!host.archiveReady && host.pagedMessages.isEmpty()) {
            var loading = host.card(host.content, host.SURFACE);
            host.text(loading, "Opening your inbox…", 16, host.MUTED, false);
            return;
        }
        if ((host.archiveReady ? host.messages : host.pagedMessages).isEmpty()) {
            var welcome = host.card(host.content, host.DEEP);
            host.text(welcome, BuildConfig.FINANCE_ONLY ? "Import bank alerts" : "Organize your texts", 24, Color.WHITE, true);
            host.text(welcome, BuildConfig.FINANCE_ONLY ? "Import supported bank alerts for spending and balances."
                : "Import messages from your phone to sort, search and track them on this device.", 15, host.ON_DEEP, false);
            host.control(welcome, host.smsActionLabel(), true, "mint", host::startConnectSms);
            var shortcuts = new LinearLayout(host);
            host.content.addView(shortcuts);
            inboxIcon(host, shortcuts, R.drawable.nav_backup, "Import SMS XML", false,
                () -> host.choose(MainActivity.IMPORT, false));
            if (!BuildConfig.FINANCE_ONLY) inboxIcon(host, shortcuts, R.drawable.nav_spending, "Try sample data", false, host::openDemo);
            if (!BuildConfig.FINANCE_ONLY) inboxIcon(host, shortcuts, R.drawable.trip_edit, "New SMS", false, () -> composeSms(host, ""));
            return;
        }
        var toolbar = new LinearLayout(host);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        host.content.addView(toolbar);
        if (host.threadSender != null) {
            inboxIcon(host, toolbar, R.drawable.trip_back, "Back to inbox", false, () -> closeConversation(host));
            var name = host.text(toolbar, senderName(host, host.threadSender), 17, host.INK, true);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (PhoneNumberUtils.isGlobalPhoneNumber(host.threadSender)) {
                inboxIcon(host, toolbar, R.drawable.trip_edit, "Reply in SMS app", false,
                    () -> composeSms(host, host.threadSender));
            }
        } else {
            if (host.offersPage()) host.text(toolbar, "Promotions and offers", 15, host.INK, true);
            else host.inboxCount = host.text(toolbar, host.inboxCountText(), 13, host.MUTED, false);
            if (host.inboxCount != null) host.inboxCount.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (!host.offersPage()) {
                inboxIcon(host, toolbar, host.grouped ? R.drawable.inbox_list : R.drawable.trip_people,
                    host.grouped ? "Show messages" : "Show conversations", host.grouped,
                    () -> changeInboxView(host, !host.grouped));
            }
            if (!BuildConfig.FINANCE_ONLY && !host.offersPage()) {
                inboxIcon(host, toolbar, R.drawable.trip_edit, "New SMS", false, () -> composeSms(host, ""));
            }
        }
        if (!host.selecting) {
            int filters = host.inboxFilter.activeCount();
            inboxIcon(host, toolbar, R.drawable.inbox_filter,
                filters == 0 ? "Advanced filters" : "Filters (" + filters + ")",
                filters > 0, () -> showInboxFilters(host));
            if (host.offersPage() || !host.grouped || host.threadSender != null) {
                inboxIcon(host, toolbar, R.drawable.inbox_select, "Select messages", false,
                    () -> { host.selecting = true; host.render(); });
            }
        }

        if (host.selecting) {
            var selection = host.card(host.content, host.SURFACE);
            host.selectionCount = host.text(selection, "", 17, host.INK, true);
            host.selectionCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            var actions = new LinearLayout(host);
            selection.addView(actions);
            host.selectShown = host.splitControl(actions, "Select shown", false, () -> toggleShownSelection(host));
            host.splitControl(actions, "Cancel", false, () -> { clearSelection(host); host.render(); });
            var selectedActions = new LinearLayout(host);
            selection.addView(selectedActions);
            host.copySelected = host.splitControl(selectedActions, "Copy selected", true, () -> copySelectedMessages(host));
            host.deleteSelected = host.splitControl(selectedActions, "Delete selected", false, () -> confirmDelete(host));
        }

        var searchRow = new LinearLayout(host);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setBackground(host.outlinedSurface());
        host.content.addView(searchRow);
        var search = new EditText(host);
        search.setSingleLine();
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setHint(host.offersPage() ? "Search offers" : "Search inbox");
        search.setText(host.query);
        search.setTextSize(15);
        search.setTextColor(host.INK);
        search.setHintTextColor(host.MUTED);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setPadding(host.dp(14), 0, host.dp(10), 0);
        search.setMinHeight(host.dp(48));
        searchRow.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        var clear = host.control(searchRow, "×", false, "chip", () -> search.setText(""));
        clear.setContentDescription("Clear search");
        clear.setTextSize(24);
        clear.setLayoutParams(new LinearLayout.LayoutParams(host.dp(48), host.dp(48)));
        clear.setVisibility(host.query.isEmpty() ? View.GONE : View.VISIBLE);

        var chipScroll = new HorizontalScrollView(host);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setFillViewport(false);
        host.content.addView(chipScroll);
        var chips = new LinearLayout(host);
        chipScroll.addView(chips);
        var options = new ArrayList<>(Arrays.asList("All", "Unread", "Starred", "Filtered senders"));
        if (!host.offersPage()) {
            for (String label : Ledger.LABELS) if (!"Promotions".equals(label)) options.add(label);
        }
        var rows = host.column();
        var buttons = new ArrayList<Button>();
        for (String option : options) {
            var chip = host.control(chips, option, host.filter.equals(option), "chip", () -> {
                host.filter = option;
                host.selectedMessages.clear();
                host.visible = MainActivity.RECENT_MESSAGES;
                for (Button entry : buttons) {
                    boolean selected = entry.getText().toString().equals(option);
                    host.styleControl(entry, selected, "chip");
                    entry.setSelected(selected);
                }
                showRows(host, rows);
            });
            chip.setSelected(host.filter.equals(option));
            buttons.add(chip);
        }
        chipScroll.post(() -> {
            int selectedIndex = options.indexOf(host.filter);
            if (selectedIndex < 0) return;
            var selected = buttons.get(selectedIndex);
            if (selected.getRight() > chipScroll.getWidth()) chipScroll.scrollTo(selected.getLeft(), 0);
        });
        host.content.addView(rows);
        host.inboxRows = rows;
        Runnable refreshResults = () -> {
            if (rows.isAttachedToWindow()) showRows(host, rows);
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                host.query = s.toString();
                host.selectedMessages.clear();
                updateSelectionControls(host);
                host.visible = MainActivity.RECENT_MESSAGES;
                clear.setVisibility(host.query.isEmpty() ? View.GONE : View.VISIBLE);
                rows.removeCallbacks(refreshResults);
                rows.postDelayed(refreshResults, 120);
            }
            @Override public void afterTextChanged(Editable editable) {}
        });
        showRows(host, rows);
    }

    static void showRows(MainActivity host, LinearLayout rows) {
        rows.removeAllViews();
        String term = host.query.trim().toLowerCase(Locale.ROOT);
        var matching = new ArrayList<Ledger.Message>();
        String thread = host.threadSender == null ? null : conversationKey(host, host.threadSender);
        Map<String, String> senderKeys = thread == null ? Collections.emptyMap() : new HashMap<>();
        boolean conversations = !host.offersPage() && host.grouped && thread == null;
        boolean labelFilter = Arrays.asList(Ledger.LABELS).contains(host.filter);
        var hiddenSenders = new HashMap<String, Boolean>();
        var source = host.archiveReady ? host.messages : host.pagedMessages;
        for (var item : source) {
            if (thread == null && host.offersPage() != "Promotions".equals(Ledger.label(item))) continue;
            if (thread != null && !thread.equals(senderKeys.computeIfAbsent(item.sender, s -> conversationKey(host, s)))) continue;
            if (!host.inboxFilter.matches(item, host.zone, host.inboxFilter.sender().isEmpty() ? "" : host.sender(item))) continue;
            if (!term.isEmpty() && !item.sender.toLowerCase(Locale.ROOT).contains(term)
                    && !item.body.toLowerCase(Locale.ROOT).contains(term)
                    && !host.sender(item).toLowerCase(Locale.ROOT).contains(term)) continue;
            if (thread == null && hiddenSenders.computeIfAbsent(item.sender,
                    sender -> host.rules.on("hide", InboxRules.senderId(sender))) != "Filtered senders".equals(host.filter)) continue;
            if ("Unread".equals(host.filter) && !host.rules.unread(item)) continue;
            if ("Starred".equals(host.filter) && !item.starred) continue;
            if (labelFilter && !host.filter.equals(Ledger.label(item))) continue;
            matching.add(item);
            if (!conversations && matching.size() > host.visible) break;
        }
        if (conversations) {
            showConversations(host, rows, matching);
            return;
        }
        if (host.threadSender == null && term.isEmpty() && "All".equals(host.filter) && host.inboxFilter.activeCount() == 0) {
            host.rowsHeading(rows, host.offersPage() ? "Recent offers" : "Recent messages");
        }
        host.shownMessages = matching.subList(0, Math.min(host.visible, matching.size()));
        updateSelectionControls(host);
        LocalDate previous = null;
        for (var item : host.shownMessages) {
            String label = Ledger.label(item);
            LocalDate day = Instant.ofEpochMilli(item.date).atZone(host.zone).toLocalDate();
            if (!day.equals(previous)) {
                LocalDate today = LocalDate.now(host.zone);
                var divider = host.text(rows, day.equals(today) ? "Today" : day.equals(today.minusDays(1)) ? "Yesterday"
                    : day.format(DateTimeFormatter.ofPattern("d MMM yyyy")), 13, host.MUTED, true);
                divider.setPadding(host.dp(4), host.dp(12), 0, 0);
                previous = day;
            }
            String key = host.selecting ? CategoryReview.fingerprint(item) : null;
            boolean checked = host.selecting && host.selectedMessages.contains(key);
            LinearLayout entry = host.card(rows, checked ? host.MINT : host.threadSender != null && item.type == 2 ? host.PALE : host.SURFACE);
            entry.setSelected(checked);
            var heading = new LinearLayout(host);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            entry.addView(heading);
            if (host.selecting) {
                var check = new CheckBox(host);
                check.setChecked(checked);
                check.setContentDescription("Select message from " + host.sender(item));
                check.setButtonTintList(ColorStateList.valueOf(host.PINE));
                heading.addView(check, new LinearLayout.LayoutParams(host.dp(48), host.dp(48)));
                check.setOnClickListener(view -> toggleMessageSelection(host, item));
            }
            String displayName = host.threadSender != null && item.type == 2 ? "You" : host.sender(item);
            int initial = displayName.codePointAt(0);
            var avatar = host.text(heading, new String(Character.toChars(Character.toUpperCase(initial))), 15, host.PINE, true);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(host.shape(host.PALE, 15));
            var avatarSize = new LinearLayout.LayoutParams(host.dp(34), host.dp(34));
            avatarSize.rightMargin = host.dp(10);
            avatar.setLayoutParams(avatarSize);
            avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            TextView name = host.text(heading, (item.starred ? "★  " : "") + displayName, 17, host.INK, true);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            name.setSingleLine();
            name.setEllipsize(TextUtils.TruncateAt.END);
            if (!host.selecting && !item.sender.isEmpty() && host.threadSender == null) {
                name.setMinHeight(host.dp(48));
                name.setGravity(Gravity.CENTER_VERTICAL);
                name.setOnClickListener(view -> openConversation(host, item.sender));
                name.setContentDescription(host.sender(item) + ", open conversation");
            }
            host.text(heading, MainActivity.MESSAGE_DATE.format(Instant.ofEpochMilli(item.date).atZone(host.zone)), 12, host.MUTED, false);
            var preview = host.text(entry, item.body, 15, host.INK, false);
            preview.setMaxLines(host.threadSender == null ? 2 : 5);
            preview.setEllipsize(TextUtils.TruncateAt.END);
            var transaction = item.transaction();
            CharSequence tagText = transaction != null
                ? TextUtils.concat(transaction.kind.label + " · ", AmountStyle.amount(host, transaction.kind, host.money(transaction.amount)))
                : item.type == 2 ? label + " · Sent" : label;
            var footer = new LinearLayout(host);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            entry.addView(footer);
            var tag = host.text(footer, tagText, 12, host.MINT_INK, true);
            tag.setPadding(host.dp(9), host.dp(5), host.dp(9), host.dp(5));
            tag.setBackground(host.shape(host.PALE, 15));
            var tagSize = new LinearLayout.LayoutParams(-2, -2);
            tagSize.setMargins(0, host.dp(4), host.dp(8), 0);
            tag.setLayoutParams(tagSize);
            if (!host.selecting && item.type == 1 && "OTP".equals(label)) {
                host.control(footer, "Copy OTP", false, "chip", () -> host.copyOtpFromMessage(item.body));
            }
            if (!host.selecting) host.numberChips(entry, item, 3);
            entry.setOnClickListener(view -> {
                if (host.selecting) toggleMessageSelection(host, item);
                else host.showMessage(item);
            });
            entry.setOnLongClickListener(view -> {
                if (host.selecting) toggleMessageSelection(host, item);
                else {
                    host.selecting = true;
                    host.selectedMessages.add(CategoryReview.fingerprint(item));
                    host.renderedDestination = null;
                    host.render();
                }
                return true;
            });
            preview.setOnLongClickListener(view -> entry.performLongClick());
            name.setOnLongClickListener(view -> entry.performLongClick());
        }
        if (matching.size() > host.visible) {
            host.button(rows, "Load older messages", () -> {
                host.visible += MainActivity.OLDER_PAGE;
                if (!host.archiveReady && host.visible > host.pagedMessages.size() && host.pagedHasMore) host.loadNextInboxPage();
                else showRows(host, rows);
            });
        } else if (!host.archiveReady && host.pagedHasMore) {
            host.button(rows, "Load older messages", () -> {
                host.visible += MainActivity.OLDER_PAGE;
                host.loadNextInboxPage();
            });
        }
        if (matching.isEmpty()) emptyResults(host, rows, "No matching messages");
    }

    private static void emptyResults(MainActivity host, LinearLayout rows, String title) {
        var empty = host.card(rows, host.SURFACE);
        host.text(empty, title, 17, host.INK, true);
        host.text(empty, "Try a different search or filter.", 14, host.MUTED, false);
    }

    private static void showInboxFilters(MainActivity host) {
        var fields = host.column();
        fields.setPadding(host.dp(20), host.dp(4), host.dp(20), host.dp(12));
        var scroll = new ScrollView(host);
        scroll.addView(fields);
        var directionLabel = host.text(fields, "Direction", 14, host.INK, true);
        var direction = new Spinner(host, Spinner.MODE_DROPDOWN);
        direction.setId(View.generateViewId());
        directionLabel.setLabelFor(direction.getId());
        var choices = new ArrayAdapter<>(host, android.R.layout.simple_spinner_item,
            new String[]{"All messages", "Received", "Sent"});
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        direction.setAdapter(choices);
        direction.setMinimumHeight(host.dp(48));
        fields.addView(direction, new LinearLayout.LayoutParams(-1, host.dp(48)));
        direction.setSelection(host.inboxFilter.direction().ordinal());

        var contact = new EditText(host);
        contact.setHint(R.string.ui_text_sender_name_or_number_755e67);
        contact.setSingleLine();
        contact.setInputType(InputType.TYPE_CLASS_TEXT);
        contact.setText(host.inboxFilter.sender());
        fields.addView(contact, new LinearLayout.LayoutParams(-1, -2));

        var date = new FilterDates(host.inboxFilter.from(), host.inboxFilter.through());
        host.text(fields, "Date range", 14, host.INK, true);
        var buttons = new LinearLayout(host);
        fields.addView(buttons);
        var from = host.splitControl(buttons, dateTitle("Start date", date.from), date.from != null, () -> {});
        var through = host.splitControl(buttons, dateTitle("End date", date.through), date.through != null, () -> {});
        from.setOnClickListener(view -> chooseFilterDate(host, date.from, value -> {
            date.from = value;
            from.setText(dateTitle("Start date", value));
            host.styleControl(from, true, "chip");
        }));
        through.setOnClickListener(view -> chooseFilterDate(host, date.through, value -> {
            date.through = value;
            through.setText(dateTitle("End date", value));
            host.styleControl(through, true, "chip");
        }));
        host.control(fields, "Clear dates", false, "chip", () -> {
            date.from = null;
            date.through = null;
            from.setText(R.string.ui_text_start_date_816969);
            through.setText(R.string.ui_text_end_date_14303a);
            host.styleControl(from, false, "chip");
            host.styleControl(through, false, "chip");
        });
        var dateError = host.text(fields, "End date must be on or after the start date.", 13, host.EXPENSE_BAR, true);
        dateError.setVisibility(View.GONE);
        dateError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        var numbers = new CheckBox(host);
        numbers.setText(R.string.ui_text_contains_a_copyable_number_33e7c6);
        numbers.setChecked(host.inboxFilter.hasNumber());
        numbers.setMinimumHeight(host.dp(48));
        fields.addView(numbers);
        fields.setFocusableInTouchMode(true);

        var dialog = PrivacyDialog.builder(host).setTitle(R.string.ui_title_advanced_filters_0ac0c7).setView(scroll)
            .setNeutralButton(R.string.ui_button_reset_daee76, (view, choice) -> applyInboxFilters(host, InboxFilter.DEFAULT))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_apply_31e392, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (date.from != null && date.through != null && date.through.isBefore(date.from)) {
                dateError.setVisibility(View.VISIBLE);
                scroll.smoothScrollTo(0, dateError.getBottom());
                return;
            }
            dialog.dismiss();
            applyInboxFilters(host, new InboxFilter(InboxFilter.Direction.values()[direction.getSelectedItemPosition()],
                date.from, date.through, contact.getText().toString(), numbers.isChecked()));
        }));
        dialog.show();
    }

    private static String dateTitle(String hint, LocalDate value) {
        return value == null ? hint : value.format(DateTimeFormatter.ofPattern("d MMM yyyy"));
    }

    private static void chooseFilterDate(MainActivity host, LocalDate current, Consumer<LocalDate> result) {
        LocalDate initial = current == null ? LocalDate.now(host.zone) : current;
        new DatePickerDialog(host, (view, year, month, day) -> result.accept(LocalDate.of(year, month + 1, day)),
            initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth()).show();
    }

    private static void applyInboxFilters(MainActivity host, InboxFilter filters) {
        host.inboxFilter = filters;
        host.visible = MainActivity.RECENT_MESSAGES;
        host.renderedDestination = null;
        host.render();
    }

    private static void changeInboxView(MainActivity host, boolean conversations) {
        if (host.grouped == conversations) return;
        host.grouped = conversations;
        host.visible = MainActivity.RECENT_MESSAGES;
        clearSelection(host);
        host.renderedDestination = null;
        host.render();
    }

    static String conversationKey(MainActivity host, String address) {
        String phone = ContactNames.key(address, host.phoneRegion);
        return phone == null ? "sender:" + address.trim().toUpperCase(Locale.ROOT) : "phone:" + phone;
    }

    private static void showConversations(MainActivity host, LinearLayout rows, List<Ledger.Message> matching) {
        var conversations = new LinkedHashMap<String, List<Ledger.Message>>();
        var senderKeys = new HashMap<String, String>();
        for (var item : matching) {
            String key = senderKeys.computeIfAbsent(item.sender, s -> conversationKey(host, s));
            conversations.computeIfAbsent(key, ignored -> new ArrayList<>()).add(item);
        }
        if (conversations.isEmpty()) {
            emptyResults(host, rows, "No matching conversations");
            return;
        }
        host.rowsHeading(rows, "Recent conversations");
        int count = 0;
        var ordered = new ArrayList<>(conversations.values());
        ordered.sort(Comparator.comparing(thread -> !host.rules.on("pin", InboxRules.senderId(thread.get(0).sender))));
        for (var conversation : ordered) {
            if (count++ == host.visible) {
                host.button(rows, "Load older conversations", () -> { host.visible += MainActivity.OLDER_PAGE; showRows(host, rows); });
                break;
            }
            var latest = conversation.get(0);
            var entry = host.card(rows, host.SURFACE);
            entry.setBackground(host.touchShape(host.SURFACE, 16));
            var heading = new LinearLayout(host);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            entry.addView(heading);
            var name = host.text(heading, host.sender(latest), 17, host.INK, true);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            host.text(heading, MainActivity.MESSAGE_DATE.format(Instant.ofEpochMilli(latest.date).atZone(host.zone)),
                12, host.MUTED, false);
            var preview = host.text(entry, (latest.type == 2 ? "You: " : "") + latest.body, 15, host.INK, false);
            preview.setMaxLines(2);
            preview.setEllipsize(TextUtils.TruncateAt.END);
            int size = conversation.size();
            String key = InboxRules.senderId(latest.sender);
            host.text(entry, (host.rules.on("pin", key) ? "Pinned · " : "") + size + (size == 1 ? " message" : " messages")
                + (conversation.stream().anyMatch(host.rules::unread) ? " · Unread" : "")
                + (host.rules.on("mute", key) ? " · Muted" : ""), 13, host.PINE, true);
            entry.setOnLongClickListener(view -> { senderOptions(host, latest.sender); return true; });
            entry.setOnClickListener(view -> openConversation(host, latest.sender));
        }
    }

    static void clearSelection(MainActivity host) {
        host.selecting = false;
        host.selectedMessages.clear();
    }

    private static void updateSelectionControls(MainActivity host) {
        if (host.selectionCount == null) return;
        host.selectionCount.setText(host.selectedMessages.size() + " selected");
        host.deleteSelected.setEnabled(!host.selectedMessages.isEmpty());
        host.copySelected.setEnabled(!host.selectedMessages.isEmpty());
        host.selectShown.setEnabled(!host.shownMessages.isEmpty());
        host.selectShown.setText(allShownSelected(host) ? "Clear shown" : "Select shown");
    }

    private static boolean allShownSelected(MainActivity host) {
        if (host.shownMessages.isEmpty() || host.selectedMessages.size() < host.shownMessages.size()) return false;
        for (var item : host.shownMessages) {
            if (!host.selectedMessages.contains(CategoryReview.fingerprint(item))) return false;
        }
        return true;
    }

    private static void toggleShownSelection(MainActivity host) {
        Set<String> shown = new HashSet<>();
        for (var item : host.shownMessages) shown.add(CategoryReview.fingerprint(item));
        if (allShownSelected(host)) host.selectedMessages.removeAll(shown);
        else host.selectedMessages.addAll(shown);
        showRows(host, host.inboxRows);
    }

    private static void toggleMessageSelection(MainActivity host, Ledger.Message item) {
        String key = CategoryReview.fingerprint(item);
        if (!host.selectedMessages.add(key)) host.selectedMessages.remove(key);
        showRows(host, host.inboxRows);
    }

    private static void copySelectedMessages(MainActivity host) {
        if (host.selectedMessages.isEmpty()) return;
        var bodies = new ArrayList<String>();
        // Keep the same newest-first order as the inbox, including selected rows off screen.
        for (var item : host.messages) {
            if (host.selectedMessages.contains(CategoryReview.fingerprint(item))) bodies.add(item.body);
        }
        if (bodies.isEmpty()) return;
        copyMessageText(host, String.join("\n\n", bodies), bodies.size());
    }

    static void copyMessageText(MainActivity host, String body, int count) {
        SensitiveClipboard.copy(host, count == 1 ? "SMS message" : "SMS messages", body);
        host.toast(count == 1 ? "Message copied" : count + " messages copied");
    }

    private static void confirmDelete(MainActivity host) {
        if (host.busy || host.selectedMessages.isEmpty()) return;
        var keys = new HashSet<>(host.selectedMessages);
        String quantity = keys.size() + (keys.size() == 1 ? " message" : " messages");
        int payments = 0;
        for (var message : host.messages) {
            if (message.hasPeople() && keys.contains(CategoryReview.fingerprint(message))) {
                payments += message.people.repayments().size();
            }
        }
        String consequences = payments == 0 ? "" : "\n\nThis also removes " + payments
            + " recorded repayments on the selected expenses. Any linked credits that remain in Workbench return to their original classification.";
        PrivacyDialog.builder(host).setTitle("Delete " + quantity + "?")
            .setMessage("Workbench will remove these messages from its inbox and reports. Original texts stay in your phone’s SMS app." + consequences)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_delete_e2d0a5, (dialog, choice) -> deleteMessages(host, keys, quantity)).show();
    }

    private static void deleteMessages(MainActivity host, Set<String> keys, String quantity) {
        if (host.busy) {
            host.toast("A refresh is in progress. Try again in a moment.");
            return;
        }
        List<Ledger.Message> current = host.messages;
        boolean sample = host.demo;
        var deleted = new HashSet<>(host.deletedMessages);
        if (!sample) deleted.addAll(keys);
        host.run(() -> {
            var state = new Archive.State(Archive.excludeDeleted(current, keys), deleted);
            var data = host.new InboxData(state);
            if (!sample) host.save(state);
            return data;
        }, result -> {
            host.setInbox(result);
            clearSelection(host);
            if (host.threadSender != null) {
                String key = conversationKey(host, host.threadSender);
                if (host.messages.stream().noneMatch(item -> key.equals(conversationKey(host, item.sender)))) closeConversation(host);
                else host.render();
            } else host.render();
            host.toast("Deleted " + quantity + " from Workbench.");
        });
    }

    static String senderName(MainActivity host, String address) {
        String contact = !host.demo && host.contactNames != null ? host.contactNames.find(address) : null;
        return contact != null ? contact : address.isEmpty() ? "Unknown sender" : address;
    }

    static void openConversation(MainActivity host, String address) {
        clearSelection(host);
        if (host.threadSender == null) {
            host.parentInboxFilter = host.inboxFilter;
            host.parentSearch = host.query;
            host.parentCategory = host.filter;
        }
        host.threadSender = address;
        String threadKey = conversationKey(host, address);
        for (var message : host.messages) {
            if (host.rules.unread(message) && threadKey.equals(conversationKey(host, message.sender))) host.rules.read(message, true);
        }
        host.inboxFilter = InboxFilter.DEFAULT;
        host.page = "Inbox";
        host.query = "";
        host.filter = "All";
        host.visible = MainActivity.RECENT_MESSAGES;
        host.render();
    }

    private static void senderOptions(MainActivity host, String sender) {
        String id = InboxRules.senderId(sender);
        var props = new String[]{"pin", "mute", "hide"};
        var options = new String[]{
            host.rules.on("pin", id) ? "Unpin conversation" : "Pin conversation",
            host.rules.on("mute", id) ? "Unmute finance alerts" : "Mute finance alerts",
            host.rules.on("hide", id) ? "Show sender in inbox" : "Filter sender from inbox"
        };
        PrivacyDialog.builder(host).setTitle(senderName(host, sender)).setItems(options, (dialog, which) -> {
            String property = props[which];
            host.rules.set(property, id, !host.rules.on(property, id));
            host.render();
        }).setMessage(null).setNegativeButton(R.string.ui_button_workbench_only_7cadd6, null).show();
    }

    static void closeConversation(MainActivity host) {
        clearSelection(host);
        host.threadSender = null;
        host.inboxFilter = host.parentInboxFilter;
        host.query = host.parentSearch;
        host.filter = host.parentCategory;
        host.visible = MainActivity.RECENT_MESSAGES;
        host.render();
    }

    private static void composeSms(MainActivity host, String address) {
        var intent = new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", address, null));
        try { host.startActivity(intent); }
        catch (ActivityNotFoundException error) { host.toast("No SMS app is available."); }
    }

    static boolean canReadContacts(MainActivity host) {
        return host.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    static void connectContacts(MainActivity host) {
        if (canReadContacts(host)) {
            refreshContacts(host);
            return;
        }
        PrivacyDialog.builder(host).setTitle(R.string.ui_title_show_saved_contact_names_40cfa9)
            .setMessage(R.string.ui_text_workbench_matches_sms_numbers_to_phone_c_8683cb)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_continue_31fbef, (dialog, choice) ->
                host.requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, MainActivity.PHONE_CONTACTS)).show();
    }

    static void refreshContacts(MainActivity host) {
        if (!canReadContacts(host)) {
            if (host.contactNames != null) {
                host.contactNames = null;
                if (host.messagePage()) host.render();
            }
            return;
        }
        if (host.loadingContacts) return;
        host.loadingContacts = true;
        host.worker.execute(() -> {
            ContactNames loaded;
            try {
                loaded = ContactNames.read(host);
            } catch (RuntimeException error) {
                loaded = null;
            }
            ContactNames result = loaded;
            host.runOnUiThread(() -> {
                host.loadingContacts = false;
                if (host.isDestroyed()) return;
                ContactNames next = canReadContacts(host) ? result : null;
                boolean changed = next == null ? host.contactNames != null : !next.sameAs(host.contactNames);
                host.contactNames = next;
                if (changed && host.messagePage()) host.render();
            });
        });
    }
}
