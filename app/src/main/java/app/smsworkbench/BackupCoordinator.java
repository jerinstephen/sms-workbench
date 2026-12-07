package app.smsworkbench;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.util.Xml;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import org.xmlpull.v1.XmlPullParser;

/**
 * Handles SAF document picking, encrypted .swb backup/restore, scheduled backups,
 * statement CSV previews, and SMS XML imports on behalf of MainActivity.
 */
final class BackupCoordinator {
    static final int IMPORT = 10;
    static final int BACKUP = 11;
    static final int RESTORE = 12;
    static final int BACKUP_FOLDER = 19;
    static final int STATEMENT_CSV = 21;
    static final int FORECAST_MODEL = 22;

    interface Host {
        MainActivity activity();
        WorkbenchStore store();
        ZoneId zone();
        boolean isBusy();
        boolean isArchiveReady();
        boolean isDemo();
        List<Ledger.Message> currentMessages();
        java.util.Set<String> deletedMessages();
        <T> void runTask(MainActivity.Task<T> task, Consumer<T> done);
        MainActivity.InboxData importStatementEntries(List<Ledger.Message> entries) throws Exception;
        void onStatementImported(MainActivity.InboxData result);
        MainActivity.InboxData restoreBackupData(WorkbenchData backup) throws Exception;
        void onBackupRestored(MainActivity.InboxData result);
        MainActivity.InboxData mergeAndSaveArchive(Archive.State merged) throws Exception;
        void onMessagesMerged(MainActivity.InboxData result, String success, String destination);
        void render();
        void toast(String message);
        String money(java.math.BigDecimal amount);
    }

    private BackupCoordinator() {}

    static void chooseDocument(Host host, int action, boolean create) {
        if (host.isBusy()) { host.toast("Please Wait Until the Current Task Finishes."); return; }
        if (!host.isArchiveReady()) { host.toast("Loading Inbox… Please Try Again."); return; }
        Intent intent = new Intent(create ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(create ? "application/octet-stream" : "*/*");
        if (create) intent.putExtra(Intent.EXTRA_TITLE, "sms-workbench-" + LocalDate.now() + ".swb");
        host.activity().startActivityForResult(intent, action);
    }

    static boolean handleActivityResult(Host host, int action, Uri uri, int grantFlags) {
        if (action == BACKUP_FOLDER) {
            scheduleBackups(host, uri, grantFlags);
            return true;
        }
        if (action == STATEMENT_CSV) {
            previewStatement(host, uri);
            return true;
        }
        if (action == IMPORT) {
            ingest(host, () -> readXml(host.activity(), uri), "Messages loaded.", "No supported SMS messages found.", "Inbox");
            return true;
        }
        if (action == RESTORE || action == BACKUP) {
            promptPassphrase(host, action, uri);
            return true;
        }
        return false;
    }

    static void previewStatement(Host host, Uri uri) {
        var existing = host.currentMessages();
        host.runTask(() -> {
            try (var stream = host.activity().getContentResolver().openInputStream(uri)) {
                if (stream == null) throw new IOException("Cannot read statement.");
                return StatementCsv.preview(
                    new InputStreamReader(new ByteArrayInputStream(Archive.readBounded(stream)), StandardCharsets.UTF_8),
                    existing, host.zone()
                );
            }
        }, rows -> {
            boolean[] chosen = new boolean[rows.size()];
            for (int i = 0; i < rows.size(); i++) chosen[i] = rows.get(i).status().equals("Missing");
            String[] labels = new String[rows.size()];
            for (int i = 0; i < rows.size(); i++) {
                var r = rows.get(i);
                var m = r.entry();
                labels[i] = r.status() + " · " + DailyLedger.vendor(m) + " · " + host.money(m.transaction().amount)
                    + " · " + Instant.ofEpochMilli(m.date).atZone(host.zone()).toLocalDate();
            }
            PrivacyDialog.builder(host.activity()).setTitle(R.string.ui_title_statement_preview_select_missing_entries_33edfe)
                .setMultiChoiceItems(labels, chosen, (dialog, index, checked) -> {
                    if (checked && !rows.get(index).status().equals("Missing")) {
                        ((AlertDialog) dialog).getListView().setItemChecked(index, false);
                        chosen[index] = false;
                    }
                })
                .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                .setPositiveButton(R.string.ui_button_import_selected_c1a5a5, (dialog, w) -> {
                    var entries = new ArrayList<Ledger.Message>();
                    for (int i = 0; i < chosen.length; i++) {
                        if (chosen[i] && rows.get(i).status().equals("Missing")) entries.add(rows.get(i).entry());
                    }
                    if (!entries.isEmpty()) {
                        host.runTask(() -> host.importStatementEntries(entries), host::onStatementImported);
                    }
                }).show();
        });
    }

    static void scheduleBackups(Host host, Uri folder, int granted) {
        var activity = host.activity();
        var fields = new LinearLayout(activity);
        fields.setOrientation(LinearLayout.VERTICAL);
        var key = activity.secret("Backup passphrase (12+ characters)");
        var again = activity.secret("Repeat passphrase");
        fields.addView(key);
        fields.addView(again);
        activity.text(fields, "Workbench uses this passphrase to create and verify a new encrypted file in the chosen folder.",
            14, activity.themeTokens().muted(), false);
        var dialog = PrivacyDialog.builder(activity).setTitle(R.string.ui_title_enable_scheduled_backups_adcf06).setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_enable_5342e0, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String passphrase = key.getText().toString();
            if (passphrase.length() < 12 || !passphrase.contentEquals(again.getText())) {
                again.setError("Enter the same passphrase twice, with at least 12 characters.");
                return;
            }
            dialog.dismiss();
            host.runTask(() -> {
                int mode = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                if ((granted & mode) != mode) throw new IOException("Choose a folder that allows reading and writing.");
                activity.getContentResolver().takePersistableUriPermission(folder, mode);
                try {
                    ScheduledBackups.configure(activity, folder, passphrase);
                } catch (Exception error) {
                    activity.getContentResolver().releasePersistableUriPermission(folder, mode);
                    throw error;
                }
                return true;
            }, ignored -> {
                host.toast("Daily encrypted backups enabled.");
                host.render();
            });
        });
    }

    static void promptPassphrase(Host host, int action, Uri uri) {
        var activity = host.activity();
        boolean exporting = action == BACKUP;
        var fields = new LinearLayout(activity);
        fields.setOrientation(LinearLayout.VERTICAL);
        EditText first = activity.secret(exporting ? "New passphrase (12+ characters)" : "Backup passphrase");
        fields.addView(first);
        EditText confirm = activity.secret("Repeat passphrase");
        if (exporting) fields.addView(confirm);
        var dialog = PrivacyDialog.builder(activity).setTitle(exporting ? "Encrypt backup" : "Unlock backup")
            .setView(fields).setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_continue_31fbef, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String password = first.getText().toString();
            if (password.isEmpty() || (exporting && password.length() < 12)) {
                first.setError("Enter a passphrase of at least 12 characters for a new backup.");
                return;
            }
            if (exporting && !password.contentEquals(confirm.getText())) {
                confirm.setError("Passphrases differ.");
                return;
            }
            char[] key = password.toCharArray();
            dialog.dismiss();
            if (exporting) {
                host.runTask(() -> {
                    try {
                        byte[] file = Vault.encrypt(host.store().readForBackup().encode(), key);
                        try (var output = activity.getContentResolver().openOutputStream(uri, "wt")) {
                            if (output == null) throw new IOException("Could not open the destination.");
                            output.write(file);
                        }
                        return true;
                    } finally {
                        Arrays.fill(key, '\0');
                    }
                }, success -> host.toast("Encrypted backup saved."));
            } else {
                host.runTask(() -> {
                    try (var input = activity.getContentResolver().openInputStream(uri)) {
                        var backup = WorkbenchData.decode(Vault.decrypt(Archive.readBounded(input), key));
                        return host.restoreBackupData(backup);
                    } finally {
                        Arrays.fill(key, '\0');
                    }
                }, host::onBackupRestored);
            }
        }));
        dialog.show();
    }

    static void ingest(Host host, MainActivity.Task<List<Ledger.Message>> reader, String success, String empty, String destination) {
        ingestArchive(host, () -> new Archive.State(reader.run(), Collections.emptySet()), success, empty, destination);
    }

    static void ingestArchive(Host host, MainActivity.Task<Archive.State> reader, String success, String empty, String destination) {
        if (host.isBusy() || !host.isArchiveReady()) return;
        var source = new Archive.State(host.isDemo() ? Collections.emptyList() : host.currentMessages(), host.deletedMessages());
        host.runTask(() -> {
            var incoming = reader.run();
            if (BuildConfig.FINANCE_ONLY) incoming = BankSmsScope.filter(incoming);
            if (incoming.messages().isEmpty() && incoming.deleted().isEmpty()) throw new IOException(empty);
            var merged = Archive.merge(source, incoming);
            return host.mergeAndSaveArchive(merged);
        }, result -> host.onMessagesMerged(result, success, destination));
    }

    static List<Ledger.Message> readXml(MainActivity activity, Uri uri) throws Exception {
        byte[] bytes;
        try (var input = activity.getContentResolver().openInputStream(uri)) {
            bytes = Archive.readBounded(input);
        }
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
}
