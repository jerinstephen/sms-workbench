package app.smsworkbench;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.test.platform.app.InstrumentationRegistry;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class MoneyWidgetRenderTest {
    private record Golden(MoneyWidgetState.Status status, long limit, String pill, String progress) {}
    private static final List<Golden> CASES = List.of(
        new Golden(MoneyWidgetState.Status.ON_TRACK, 3000000, "On Track", "−₹640 of ₹30,000 · ₹29,360 Left"),
        new Golden(MoneyWidgetState.Status.NEAR_LIMIT, 80000, "Near Limit", "−₹640 of ₹800 · ₹160 Left"),
        new Golden(MoneyWidgetState.Status.OVER_LIMIT, 60000, "Over Limit", "−₹640 of ₹600 · ₹40 Over"),
        new Golden(MoneyWidgetState.Status.NO_LIMIT_SET, 0, "No Limit", "\u2212\u20b9640 Spent \u00b7 Set Monthly Limit"),
        new Golden(MoneyWidgetState.Status.NO_CARD_FOUND, 100000, "On Track", "−₹220 of ₹1,000 · ₹780 Left"),
        new Golden(MoneyWidgetState.Status.EMPTY, 100000, "On Track", "−₹0 of ₹1,000 · ₹1,000 Left")
    );

    @Test public void goldenRemoteViews() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        var date = LocalDate.of(2026, 12, 6);
        long now = date.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
        var card = new Ledger.Message("HDFCBK", "INR 420.00 spent on HDFC Credit Card XX4321 at AMAZON", now, 1, false);
        var upi = new Ledger.Message("HDFCBK", "Amt Sent Rs.220.00 From HDFCBK A/C *6897 To Blue Tokai via UPI Ref 1001", now, 1, false);
        var id = CardAccounts.index(List.of(card), ZoneOffset.UTC, FinanceAdjustments.EMPTY).get(0).id();
        for (var golden : CASES) {
            boolean empty = golden.status() == MoneyWidgetState.Status.EMPTY;
            boolean noCard = golden.status() == MoneyWidgetState.Status.NO_CARD_FOUND;
            List<Ledger.Message> messages = empty ? List.of() : noCard ? List.of(upi) : List.of(card, upi);
            var ledger = SpendingLedger.build(messages, DailyLedger.EMPTY, FinanceAdjustments.EMPTY, null,
                null, null, true, ZoneOffset.UTC, now);
            for (boolean locked : new boolean[]{false, true}) {
                var state = MoneyWidgetState.build(ledger, noCard ? Map.of() : Map.of(id, 19),
                    new MoneyWidgetState.Settings("", golden.limit(), 0, golden.limit() == 60000 ? 900000 : 600000), 815611L, date, ZoneOffset.UTC, now, locked);
                assertEquals(locked ? MoneyWidgetState.Status.LOCKED : golden.status(), state.status());
                for (String mode : List.of("light", "dark")) {
                    var theme = ThemeTokens.resolve(ThemePalette.ROSE, mode, false, 0xFFF29BB5, 0xFF7FD1B0);
                    instrumentation.runOnMainSync(() -> {
                        var remote = WidgetRenderer.money(context, theme, state, 77);
                        var root = remote.apply(context, new FrameLayout(context));
                        float d = context.getResources().getDisplayMetrics().density;
                        int width = Math.round(280*d), height = Math.round(210*d);
                        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                        root.layout(0, 0, width, height);
                        assertEquals("Today · 6 Dec", label(root, R.id.money_header));
                        assertEquals(locked ? "Locked" : golden.pill(), label(root, R.id.money_pill));
                        assertEquals(locked ? "−₹•••" : empty ? "−₹0" : noCard ? "−₹220" : "−₹640", label(root, R.id.money_today));
                        assertEquals(locked ? "−₹••• Card · −₹••• UPI" :
                            (empty || noCard ? "−₹0" : "−₹420") + " Card · " + (empty ? "−₹0" : "−₹220") + " UPI",
                            label(root, R.id.money_split));
                        assertEquals(noCard ? "" : locked ? "−₹•••" : empty ? "−₹0" : "−₹420", label(root, R.id.money_unbilled));
                        assertEquals(noCard ? "No Credit Card Found" : "Unbilled Card Spend", label(root, R.id.money_since));
                        assertEquals(locked && golden.limit() == 0 ? "\u2212\u20b9\u2022\u2022\u2022 Spent \u00b7 Set Monthly Limit" : locked ? "−₹••• of ₹••• · ₹••• Left" : golden.progress(),
                            label(root, R.id.money_limit));
                        assertEquals(noCard ? "No Card" : "13 Days", label(root, R.id.money_bill));
                        assertEquals(locked ? MoneyWidgetState.MASK : "\u20b98,156.11", label(root, R.id.money_bank));
                        boolean low = !locked && golden.status() == MoneyWidgetState.Status.OVER_LIMIT;
                        assertEquals(low ? "Low Balance" : "Bank Balance", label(root, R.id.money_bank_label));
                        var alert = (FrameLayout) root.findViewById(R.id.money_alert);
                        assertEquals(low ? 1 : 0, alert.getChildCount());
                        if (low) assertTrue(((android.widget.ViewFlipper) alert.getChildAt(0)).isAutoStart());
                        int red = mode.equals("dark") ? 0xFFFF8A80 : 0xFFB3261E;
                        assertEquals(empty || locked ? theme.ink() : red, ((TextView)root.findViewById(R.id.money_today)).getCurrentTextColor());
                        assertEquals(theme.ink(), ((TextView)root.findViewById(R.id.money_bill)).getCurrentTextColor());
                        assertEquals(!locked && golden.limit() > 0, root.findViewById(R.id.money_track).getVisibility() == View.VISIBLE);
                        assertEquals(!locked && golden.status() == MoneyWidgetState.Status.OVER_LIMIT,
                            root.findViewById(R.id.money_tick).getVisibility() == View.VISIBLE);
                        assertTrue(root.findViewById(R.id.money_progress).getHeight() >= Math.round(48*d));
                        for (int field : new int[]{R.id.money_today, R.id.money_split, R.id.money_since, R.id.money_limit,
                                R.id.money_bill, R.id.money_bank}) {
                            TextView text = root.findViewById(field);
                            assertTrue("Clipped " + text.getText(), text.getLayout().getHeight() <= text.getHeight());
                        }
                        var bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                        root.draw(new Canvas(bitmap));
                        try (var out = context.openFileOutput("money-" + mode + "-" + state.status() + ".png", 0)) {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                        } catch (java.io.IOException e) { throw new AssertionError(e); }
                        bitmap.recycle();
                        if (!locked && golden.status() == MoneyWidgetState.Status.NO_LIMIT_SET) {
                            width = Math.round(370*d);
                            height = Math.round(340*d);
                            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                            root.layout(0, 0, width, height);
                            View hero = root.findViewById(R.id.money_today);
                            var heroBounds = new android.graphics.Rect(0, 0, hero.getWidth(), hero.getHeight());
                            ((android.view.ViewGroup) root).offsetDescendantRectToMyCoords(hero, heroBounds);
                            assertTrue("Large gap before today's total", heroBounds.top < height * .22);
                            var tall = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                            root.draw(new Canvas(tall));
                            try (var out = context.openFileOutput("money-" + mode + "-tall.png", 0)) {
                                tall.compress(Bitmap.CompressFormat.PNG, 100, out);
                            } catch (java.io.IOException e) { throw new AssertionError(e); }
                            tall.recycle();
                        }
                        width = Math.round(240*d);
                        height = Math.round(190*d);
                        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                        root.layout(0, 0, width, height);
                        View amount = root.findViewById(R.id.money_unbilled);
                        var bounds = new android.graphics.Rect(0, 0, amount.getWidth(), amount.getHeight());
                        ((android.view.ViewGroup) root).offsetDescendantRectToMyCoords(amount, bounds);
                        assertTrue("Small widget clips the card amount", bounds.bottom <= root.findViewById(R.id.money_progress).getTop());
                    });
                }
            }
        }
    }

    private static String label(View root, int id) {
        return ((TextView)root.findViewById(id)).getText().toString();
    }
}
