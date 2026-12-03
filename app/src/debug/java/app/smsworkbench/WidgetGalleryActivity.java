package app.smsworkbench;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RemoteViews;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

/**
 * Debug-only Home Widget visual verification gallery rendering real RemoteViews in minimum and larger
 * sizes across Normal, Past Pace, Needs You, Not Set Up, Empty, Hidden, Light/Dark/AMOLED, and 130% text scale.
 */
public final class WidgetGalleryActivity extends Activity {
    private enum FixtureMode {
        NORMAL("Normal"),
        PAST_PACE("Past Pace"),
        NEEDS_YOU("Needs You"),
        NOT_SET_UP("Not Set Up"),
        EMPTY("Empty"),
        HIDDEN("Hidden");
        final String label;
        FixtureMode(String label) { this.label = label; }
    }

    private FixtureMode mode = FixtureMode.NORMAL;
    private boolean lightTheme;
    private boolean largeText130;
    private boolean wideSize;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        render();
    }

    private void render() {
        Configuration config = new Configuration(getResources().getConfiguration());
        config.fontScale = largeText130 ? 1.3f : 1.0f;
        Context scaledCtx = createConfigurationContext(config);

        ThemeTokens tokens = ThemeTokens.resolve(
            lightTheme ? ThemePalette.ROSE : ThemePalette.ROSE,
            lightTheme ? "light" : "dark",
            !lightTheme,
            ThemePalette.ROSE.primary,
            ThemePalette.ROSE.secondary
        );

        var scroll = new ScrollView(scaledCtx);
        scroll.setBackgroundColor(tokens.background());
        var root = new LinearLayout(scaledCtx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(scaledCtx, 16);
        root.setPadding(pad, dp(scaledCtx, 28), pad, dp(scaledCtx, 36));
        scroll.addView(root);
        setContentView(scroll);

        var header = new TextView(scaledCtx);
        header.setText("Widget Gallery (Debug)");
        header.setTextSize(24);
        header.setTypeface(null, Typeface.BOLD);
        header.setTextColor(tokens.ink());
        root.addView(header);

        var controlScroll = new HorizontalScrollView(scaledCtx);
        controlScroll.setHorizontalScrollBarEnabled(false);
        var controls = new LinearLayout(scaledCtx);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controlScroll.addView(controls);
        var cLp = new LinearLayout.LayoutParams(-1, -2);
        cLp.topMargin = dp(scaledCtx, 10);
        cLp.bottomMargin = dp(scaledCtx, 14);
        controlScroll.setLayoutParams(cLp);
        root.addView(controlScroll);

        for (var m : FixtureMode.values()) {
            addChip(scaledCtx, controls, tokens, m.label, mode == m, () -> { mode = m; render(); });
        }
        addChip(scaledCtx, controls, tokens, lightTheme ? "Theme: Light" : "Theme: Dark", lightTheme, () -> {
            lightTheme = !lightTheme;
            render();
        });
        addChip(scaledCtx, controls, tokens, largeText130 ? "Font: 130%" : "Font: 100%", largeText130, () -> {
            largeText130 = !largeText130;
            render();
        });
        addChip(scaledCtx, controls, tokens, wideSize ? "Width: Wide" : "Width: Min", wideSize, () -> {
            wideSize = !wideSize;
            render();
        });

        boolean hidden = mode == FixtureMode.HIDDEN;
        var states = sampleStates(mode, hidden);
        var catLimit = sampleCategoryLimit(mode, hidden);

        int w4 = dp(scaledCtx, wideSize ? 340 : 250);
        int w2 = dp(scaledCtx, wideSize ? 180 : 120);
        int h2 = dp(scaledCtx, 126);
        int h1 = dp(scaledCtx, 64);

        addWidgetCard(scaledCtx, root, tokens, "Pace 4x2 (Wide)", w4, dp(scaledCtx, 136),
            PaceWidgetRenderer.buildPaceWide(scaledCtx, states.pace(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "Pace 2x2 Compact & Pace Ring 2x2", w2, h2,
            PaceWidgetRenderer.buildPaceRing(scaledCtx, states.pace(), tokens, WidgetType.PACE_RING_2X2));
        addWidgetCard(scaledCtx, root, tokens, "Quick Pace 4x1", w4, h1,
            PaceWidgetRenderer.buildQuickPace(scaledCtx, states.pace(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "Pause 2x2", w2, h2,
            PauseWidgetRenderer.buildPause(scaledCtx));
        addWidgetCard(scaledCtx, root, tokens, "Balance After Commitments (Expanded)", w4, dp(scaledCtx, 255),
            PlanWidgetRenderer.buildBalanceExpanded(scaledCtx, states.commitments(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "Balance After Commitments (Compact)", w2, dp(scaledCtx, 136),
            PlanWidgetRenderer.buildBalanceCompact(scaledCtx, states.commitments(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "W1 Week Streak 4x2", w4, h2,
            WeekStreakWidgetRenderer.buildWeekStreak(scaledCtx, states.weekStreak(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "W2 Saved by Waiting 2x2", w2, h2,
            PauseWidgetRenderer.buildSavedByWaiting(scaledCtx, states.savedByWaiting(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "W3 Waiting List 4x2", w4, dp(scaledCtx, 152),
            PauseWidgetRenderer.buildWaitingList(scaledCtx, states.waitingList(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "W4 Coming Up 4x2", w4, dp(scaledCtx, 144),
            PlanWidgetRenderer.buildComingUp(scaledCtx, states.comingUp(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "W5 This Month 4x2", w4, h2,
            InsightsWidgetRenderer.buildThisMonth(scaledCtx, states.thisMonth(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "W6 Category Limit 2x2", w2, h2,
            InsightsWidgetRenderer.buildCategoryLimit(scaledCtx, catLimit, tokens, 1));
        addWidgetCard(scaledCtx, root, tokens, "W7 Needs You 4x1", w4, h1,
            NeedsYouWidgetRenderer.buildNeedsYou(scaledCtx, states.needsYou(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "W8 Log Cash 4x1", w4, h1,
            LogCashWidgetRenderer.buildLogCash(scaledCtx, states.logCash(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "W9 Payday Countdown 2x1", w2, h1,
            PlanWidgetRenderer.buildCountdown(scaledCtx, states.countdown(), tokens));
        addWidgetCard(scaledCtx, root, tokens, "W10 Label Spending 4x1", w4, h1,
            InsightsWidgetRenderer.buildLabelSpending(scaledCtx, states.labelSpending(), tokens));
    }

    private void addChip(Context ctx, LinearLayout row, ThemeTokens tokens, String text, boolean active, Runnable tap) {
        var chip = new TextView(ctx);
        chip.setText(text);
        chip.setTextSize(12);
        chip.setTypeface(null, Typeface.BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setMinimumHeight(dp(ctx, 48));
        chip.setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8));
        var bg = new GradientDrawable();
        bg.setCornerRadius(dp(ctx, 22));
        bg.setColor(active ? WidgetTheme.roseColor(tokens) : tokens.chip());
        chip.setBackground(bg);
        chip.setTextColor(active ? WidgetTheme.onRoseColor(tokens) : tokens.ink());
        var lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(dp(ctx, 8));
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> tap.run());
        row.addView(chip);
    }

    private void addWidgetCard(Context ctx, LinearLayout parent, ThemeTokens tokens, String label, int widthPx, int heightPx, RemoteViews rv) {
        var title = new TextView(ctx);
        title.setText(label);
        title.setTextSize(12);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(tokens.muted());
        title.setPadding(0, dp(ctx, 10), 0, dp(ctx, 4));
        parent.addView(title);

        var box = new FrameLayout(ctx);
        View applied = rv.apply(ctx, box);
        box.addView(applied, new FrameLayout.LayoutParams(widthPx, heightPx));
        parent.addView(box, new LinearLayout.LayoutParams(-2, -2));
    }

    private static WidgetStateRepository.AllWidgetStates sampleStates(FixtureMode mode, boolean hidden) {
        boolean unset = mode == FixtureMode.NOT_SET_UP;
        boolean empty = mode == FixtureMode.EMPTY;
        boolean past = mode == FixtureMode.PAST_PACE;
        boolean needsYou = mode == FixtureMode.NEEDS_YOU;

        var pace = new WidgetStateRepository.PaceState(
            unset ? WidgetStateRepository.PaceStatus.NOT_SET_UP
                : (past ? WidgetStateRepository.PaceStatus.PAST_PACE
                : (needsYou ? WidgetStateRepository.PaceStatus.NEEDS_YOU : WidgetStateRepository.PaceStatus.NORMAL)),
            past ? -120_00L : 441_00L,
            1090_00L,
            past ? 1210_00L : 649_00L,
            past ? 120_00L : 0L,
            980_00L,
            27,
            needsYou ? 1 : 0,
            needsYou ? "1 Payment Needs You" : "",
            unset ? "Takes about a minute" : "EMI ₹42,889 in 4 days · set aside",
            past ? 1.0 : 0.60,
            hidden
        );

        var ny = new WidgetStateRepository.NeedsYouState(
            needsYou || mode == FixtureMode.NORMAL,
            NeedsYouResolver.Kind.SUGGESTED_TRANSFER.name(),
            hidden ? "A payment needs you" : "₹6,000 sent",
            hidden ? "Tap to review in Workbench" : "Deepak Navies · a transfer?",
            "fp_demo",
            "fp_credit_demo",
            6000_00L,
            "Transfer",
            "Spending",
            hidden
        );
        if (empty || unset) {
            ny = new WidgetStateRepository.NeedsYouState(false, "", "", "", "", "", 0L, "", "", hidden);
        }

        var waiting = empty ? new WidgetStateRepository.WaitingListState(List.of(), 0, 0, hidden)
            : new WidgetStateRepository.WaitingListState(
                List.of(
                    new WidgetStateRepository.WaitingRow("w1", "Noise-cancelling headphones", 4500_00L, "Decide in 6 hours"),
                    new WidgetStateRepository.WaitingRow("w2", "Running shoes", 2999_00L, "Decide tomorrow")
                ), 2, 0, hidden);

        var saved = empty
            ? new WidgetStateRepository.SavedByWaitingState(0L, 0, "", hidden)
            : new WidgetStateRepository.SavedByWaitingState(4500_00L, 3, "1 Nov", hidden);

        var plan = new WidgetStateRepository.PlanState(
            !unset,
            empty ? 0L : 42889_00L,
            empty ? 0L : 29435_00L,
            empty ? 0L : 5000_00L,
            1090_00L,
            27,
            "30 Dec",
            empty ? "" : "✓ EMI set aside · 7 Dec",
            true,
            hidden
        );

        var comingUp = empty
            ? new WidgetStateRepository.ComingUpState(false, List.of(), 0, hidden)
            : new WidgetStateRepository.ComingUpState(
                true,
                List.of(
                    new WidgetStateRepository.ComingUpRow("b1", "EMI", "7 Dec", 42889_00L, true),
                    new WidgetStateRepository.ComingUpRow("b2", "Card bill ••9084", "15 Dec", 1122_00L, false),
                    new WidgetStateRepository.ComingUpRow("b3", "Subscription", "20 Dec", 649_00L, false)
                ), 0, hidden);

        var countdown = new WidgetStateRepository.CountdownState(!unset, 27, "30 Dec", hidden);

        var month = empty
            ? new WidgetStateRepository.ThisMonthState(0L, "December", List.of(), 0L, hidden)
            : new WidgetStateRepository.ThisMonthState(
                22666_00L, "December",
                List.of(
                    new WidgetStateRepository.CategorySlice("Payments", "Payments", 21544_00L, 0),
                    new WidgetStateRepository.CategorySlice("Subscriptions", "Subs", 649_00L, 1),
                    new WidgetStateRepository.CategorySlice("Food", "Food", 473_00L, 2)
                ), 0L, hidden);

        var label = new WidgetStateRepository.LabelSpendingState(empty ? 0 : 12, hidden);

        LocalDate today = LocalDate.now();
        LocalDate mon = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var streakDays = List.of(
            new WidgetStateRepository.WeekStreakDay("M", mon.toString(), WidgetStateRepository.DayStreakKind.UNDER_PACE),
            new WidgetStateRepository.WeekStreakDay("T", mon.plusDays(1).toString(), WidgetStateRepository.DayStreakKind.UNDER_PACE),
            new WidgetStateRepository.WeekStreakDay("W", mon.plusDays(2).toString(), WidgetStateRepository.DayStreakKind.NO_SPEND),
            new WidgetStateRepository.WeekStreakDay("T", mon.plusDays(3).toString(), WidgetStateRepository.DayStreakKind.TODAY),
            new WidgetStateRepository.WeekStreakDay("F", mon.plusDays(4).toString(), WidgetStateRepository.DayStreakKind.OVER_PACE),
            new WidgetStateRepository.WeekStreakDay("S", mon.plusDays(5).toString(), WidgetStateRepository.DayStreakKind.FUTURE),
            new WidgetStateRepository.WeekStreakDay("S", mon.plusDays(6).toString(), WidgetStateRepository.DayStreakKind.FUTURE)
        );
        var week = new WidgetStateRepository.WeekStreakState(streakDays, empty ? 0 : 3, !unset, false, hidden);
        var cash = new WidgetStateRepository.LogCashState(new int[]{50, 100, 200}, empty ? 0L : 150_00L, hidden);
        var commitments = new WidgetStateRepository.BalanceAfterCommitmentsState(
            !unset && !empty,
            !unset && !empty,
            false,
            mode == FixtureMode.PAST_PACE,
            "Estimated",
            "December 2026",
            mode == FixtureMode.PAST_PACE ? -4_000_00L : 20_000_00L,
            50_000_00L,
            10_000_00L,
            15_000_00L,
            4_000_00L,
            1_000_00L,
            System.currentTimeMillis(),
            false,
            hidden
        );

        return new WidgetStateRepository.AllWidgetStates(
            pace, ny, waiting, saved, plan, comingUp, countdown, month, label, week, cash, System.currentTimeMillis(), commitments
        );
    }

    private static WidgetStateRepository.CategoryLimitState sampleCategoryLimit(FixtureMode mode, boolean hidden) {
        if (mode == FixtureMode.NOT_SET_UP) {
            return new WidgetStateRepository.CategoryLimitState("Food", "Food", false, 473_00L, 0L, 12, false, hidden);
        }
        if (mode == FixtureMode.PAST_PACE) {
            return new WidgetStateRepository.CategoryLimitState("Food", "Food", true, 2320_00L, 2000_00L, 12, true, hidden);
        }
        return new WidgetStateRepository.CategoryLimitState("Food", "Food", true, 473_00L, 2000_00L, 12, false, hidden);
    }

    private static int dp(Context ctx, int dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }
}
