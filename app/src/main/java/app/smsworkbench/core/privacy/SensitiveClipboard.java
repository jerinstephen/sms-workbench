package app.smsworkbench.core.privacy;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.PersistableBundle;

public final class SensitiveClipboard {
    private SensitiveClipboard() {}

    public static void copy(Context context, String label, String value) {
        var clip = ClipData.newPlainText(label, value);
        var extras = new PersistableBundle();
        extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
        clip.getDescription().setExtras(extras);
        context.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
    }
}
