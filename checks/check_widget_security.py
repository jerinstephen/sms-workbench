"""Host regression checks for widget preference migration and authenticated dispatch.

Compile the production Java against minimal Android fakes; no device or app data is changed.
"""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/app/smsworkbench"
STUBS = {
    "android/content/Context.java": """
package android.content;
public class Context {
  public Context getApplicationContext() { return this; }
  public SharedPreferences getSharedPreferences(String name, int mode) { return preferences; }
  public static final int MODE_PRIVATE = 0;
  public final SharedPreferences preferences = new SharedPreferences();
}
""",
    "android/content/SharedPreferences.java": """
package android.content;
import java.util.*;
public class SharedPreferences {
  public final Map<String,Object> values = new HashMap<>();
  public boolean contains(String key) { return values.containsKey(key); }
  public boolean getBoolean(String key, boolean fallback) { return (boolean)values.getOrDefault(key,fallback); }
  public String getString(String key, String fallback) { return (String)values.getOrDefault(key,fallback); }
  public Editor edit() { return new Editor(); }
  public class Editor {
    public Editor putBoolean(String key, boolean value) { values.put(key,value); return this; }
    public Editor putString(String key, String value) { values.put(key,value); return this; }
    public Editor remove(String key) { values.remove(key); return this; }
    public void apply() {}
  }
}
""",
    "android/os/Bundle.java": """
package android.os;
public class Bundle {
  private boolean dispatched;
  public boolean getBoolean(String key) { return dispatched; }
  public void putBoolean(String key, boolean value) { dispatched = value; }
}
""",
    "android/widget/TextView.java": """
package android.widget;
public class TextView {
  public TextView(Object context) {}
  public void setText(String text) {}
  public void setTextColor(int color) {}
  public void setBackgroundColor(int color) {}
}
""",
    "app/smsworkbench/Fakes.java": """
package app.smsworkbench;
import android.content.*;
import android.os.Bundle;
import java.util.*;
class GateActivity extends Context {
  static boolean pin;
  boolean finished, unlocked;
  final List<Runnable> pending = new ArrayList<>();
  static boolean pinEnabled(Context context) { return pin; }
  protected void onCreate(Bundle state) {}
  protected void onResume() {}
  protected void onSaveInstanceState(Bundle state) {}
  void applyScreenshotPreference() {}
  Tokens themeTokens() { return new Tokens(); }
  void setContentView(Object view) {}
  void whenUnlocked(Runnable action) { if (!pin || unlocked) action.run(); else pending.add(action); }
  void unlock() { unlocked = true; for (var action : new ArrayList<>(pending)) action.run(); pending.clear(); }
  void finish() { finished = true; }
  boolean isFinishing() { return finished; }
  boolean isDestroyed() { return false; }
  Object getIntent() { return null; }
}
class Tokens { int ink() { return 0; } int background() { return 0; } }
class WidgetActionReceiver {
  static int calls;
  static void handleAuthenticatedAction(Context context, Object intent, Runnable finished) { calls++; finished.run(); }
}
class AppTasks { static boolean execute(Runnable work) { work.run(); return true; } }
class FinanceAlerts { static int privacyRefreshes; static void refreshPrivacy(Context context) { privacyRefreshes++; } }
class WidgetUpdater {
  static void updateAll(Context context) {}
  static void update(Context context, WidgetType type) {}
}
enum WidgetType { LOG_CASH_4X1, CATEGORY_LIMIT_2X2 }
""",
    "app/smsworkbench/WidgetSecurityCheck.java": """
package app.smsworkbench;
import android.content.*;
import android.os.Bundle;
public class WidgetSecurityCheck {
  static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
  public static void main(String[] args) {
    for (int mask = 0; mask < 9; mask++) {
      Context context = new Context();
      // Each legacy key can be absent, false, or true.
      int spending = mask % 3, cards = mask / 3;
      if (spending != 0) context.preferences.values.put("show_amounts", spending == 2);
      if (cards != 0) context.preferences.values.put("show_card_amounts", cards == 2);
      boolean expected = spending != 2 || cards != 2;
      check(WidgetPrivacy.hideAmountsSetting(context) == expected, "legacy migration " + mask);
      check(context.preferences.contains("hide_widget_amounts"), "migration persisted");
      context.preferences.values.put("show_amounts", true);
      context.preferences.values.put("show_card_amounts", true);
      check(WidgetPrivacy.hideAmountsSetting(context) == expected, "migration runs once");
      WidgetPrivacy.setHideAmounts(context, false);
      check(!WidgetPrivacy.hideAmountsSetting(context), "new explicit choice wins");
      WidgetPrivacy.setHideAmounts(context, true);
      check(FinanceAlerts.privacyRefreshes > 0, "hiding refreshes active notices");
      GateActivity.pin = true;
      check(WidgetPrivacy.hideAmounts(context), "PIN always masks amounts");
      GateActivity.pin = false;
    }
    GateActivity.pin = true;
    var activity = new WidgetActionActivity();
    activity.onCreate(null);
    activity.onResume();
    activity.onResume();
    check(WidgetActionReceiver.calls == 0, "no mutation before PIN unlock");
    activity.unlock();
    check(WidgetActionReceiver.calls == 1, "exactly one mutation after unlock");
    Bundle saved = new Bundle();
    activity.onSaveInstanceState(saved);
    var restored = new WidgetActionActivity();
    restored.onCreate(saved);
    restored.onResume();
    restored.unlock();
    check(WidgetActionReceiver.calls == 1, "rotation does not replay cash action");
    var canceled = new WidgetActionActivity();
    canceled.onCreate(null);
    canceled.onResume();
    canceled.finish();
    canceled.unlock();
    check(WidgetActionReceiver.calls == 1, "canceling does not mutate");
    GateActivity.pin = false;
    var noPin = new WidgetActionActivity();
    noPin.onCreate(null);
    noPin.onResume();
    check(WidgetActionReceiver.calls == 2, "no-PIN action still works");
    System.out.println("Widget privacy and authenticated dispatch checks passed");
  }
}
""",
}


class WidgetSecurityTest(unittest.TestCase):
    def test_privacy_migration_and_authenticated_activity(self):
        self.assertIsNotNone(shutil.which("javac"), "JDK required for widget security regression checks")
        with tempfile.TemporaryDirectory(prefix="widget-security-") as temp:
            root = Path(temp)
            for name, source in STUBS.items():
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(source, encoding="utf-8")
            sources = [str(p) for p in root.rglob("*.java")]
            sources += [str(JAVA / name) for name in ("WidgetPrivacy.java", "WidgetActionActivity.java")]
            compiled = subprocess.run(["javac", "-encoding", "UTF-8", "-d", temp, *sources], capture_output=True, text=True)
            self.assertEqual(compiled.returncode, 0, compiled.stderr)
            checked = subprocess.run(["java", "-ea", "-cp", temp, "app.smsworkbench.WidgetSecurityCheck"], capture_output=True, text=True)
            self.assertEqual(checked.returncode, 0, checked.stderr)

    def test_authenticated_activity_is_private(self):
        manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
        ns = "{http://schemas.android.com/apk/res/android}"
        activity = next(a for a in manifest.findall("./application/activity")
                        if a.get(ns + "name") == "app.smsworkbench.WidgetActionActivity")
        self.assertEqual(activity.get(ns + "exported"), "false")


if __name__ == "__main__":
    unittest.main()
