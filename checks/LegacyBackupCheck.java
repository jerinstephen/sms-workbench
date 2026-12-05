package app.smsworkbench;

import java.nio.file.*;
import java.util.*;

/** Golden SWB1 fixture emitted by unmodified eb35fb6 sources, containing synthetic SMS only. */
public final class LegacyBackupCheck {
    static WorkbenchData fixture() throws Exception {
        byte[] encrypted = Base64.getDecoder().decode(new String(Files.readAllBytes(
            Path.of("checks/fixtures/0.29.36-backup.swb.b64")), java.nio.charset.StandardCharsets.UTF_8).trim());
        return WorkbenchData.decode(Vault.decrypt(encrypted, "synthetic-fixture-passphrase".toCharArray()));
    }
    public static void main(String[] args) throws Exception {
        var data = fixture();
        assert data.inbox().messages().size() == 1;
        var message = data.inbox().messages().get(0);
        assert message.sender.equals("HDFCBK");
        assert message.body.equals("INR 123.45 debited from a/c XX1234 via UPI to Fictional Shop Ref 123456789012");
        assert message.date == 1735689600000L && message.type == 1;
        assert data.daily().note(message).equals("Synthetic Legacy Fixture");
        var merged = new WorkbenchData(new Archive.State(List.of(), Set.of()), List.of()).merge(data);
        assert merged.inbox().messages().size() == 1;
        assert merged.daily().note(message).equals("Synthetic Legacy Fixture");
        assert merged.merge(data).inbox().messages().size() == 1;
        System.out.println("LegacyBackupCheck: ALL PASSED");
    }
}
