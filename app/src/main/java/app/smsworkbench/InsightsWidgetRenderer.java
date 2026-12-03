package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

/** Maps W5 This Month (4x2), W6 Category Limit (2x2), and W10 Label Spending (4x1) states to RemoteViews. */
final class InsightsWidgetRenderer {
    private static final int RC_LABEL_START = 4601;

    private InsightsWidgetRenderer() {}

    static void updateInsightsFamily(
            Context context,
            AppWidgetManager manager,
            WidgetStateLoader.LoadedData loaded,
            Set<WidgetType> filter
    ) {
        if (manager == null || loaded == null) return;
        ThemeTokens tokens = WidgetTheme.tokens(context);
        var states = loaded.states();

        if (filter.contains(WidgetType.THIS_MONTH_4X2)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, SpendingWidget.class);
            if (ids.length > 0) {
                manager.updateAppWidget(ids, buildThisMonth(context, states.thisMonth(), tokens));
            }
        }

        if (filter.contains(WidgetType.CATEGORY_LIMIT_2X2)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, CategoryBudgetWidget.class);
            for (int id : ids) {
                String catId = WidgetPrivacy.categoryForWidget(context, id);
                var catState = WidgetStateRepository.buildCategoryLimit(loaded.input(), catId);
                manager.updateAppWidget(id, buildCategoryLimit(context, catState, tokens, id));
            }
        }

        if (filter.contains(WidgetType.LABEL_SPENDING_4X1)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, LabelSpendingWidget.class);
            if (ids.length > 0) {
                manager.updateAppWidget(ids, buildLabelSpending(context, states.labelSpending(), tokens));
            }
        }
    }

    static RemoteViews buildThisMonth(
            Context context,
            WidgetStateRepository.ThisMonthState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_this_month);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.THIS_MONTH_4X2, WidgetType.ROUTE_INSIGHTS,
                WidgetType.THIS_MONTH_4X2.requestCode, null));

        views.setTextViewText(R.id.month_eyebrow, state.monthLabel() + " So Far");
        views.setTextColor(R.id.month_eyebrow, tokens.muted());
        views.setTextColor(R.id.month_note, tokens.muted());
        views.setTextViewText(R.id.month_total, WidgetStateRepository.formatMoney(state.totalPaise(), state.hidden()));
        views.setTextColor(R.id.month_total, tokens.ink());

        var segs = new ArrayList<WidgetBitmaps.Segment>(4);
        int[] sliceColors = {
            WidgetTheme.lavenderColor(tokens),
            WidgetTheme.roseColor(tokens),
            WidgetTheme.okColor(tokens)
        };
        for (int i = 0; i < state.topSlices().size() && i < sliceColors.length; i++) {
            var s = state.topSlices().get(i);
            if (s.amountPaise() > 0L) segs.add(new WidgetBitmaps.Segment(s.amountPaise(), sliceColors[i]));
        }
        boolean hasOther = state.otherPaise() > 0L;
        if (hasOther) segs.add(new WidgetBitmaps.Segment(state.otherPaise(), 0));
        views.setImageViewBitmap(R.id.month_stacked_bar,
            WidgetBitmaps.stackedBar(context, 220, 12, segs, hasOther, tokens));

        bindSlice(views, state.topSlices(), 0, state.hidden(), tokens, R.id.month_slice_1, R.id.month_slice_1_text);
        bindSlice(views, state.topSlices(), 1, state.hidden(), tokens, R.id.month_slice_2, R.id.month_slice_2_text);
        bindSlice(views, state.topSlices(), 2, state.hidden(), tokens, R.id.month_slice_3, R.id.month_slice_3_text);
        return views;
    }

    private static void bindSlice(
            RemoteViews views,
            java.util.List<WidgetStateRepository.CategorySlice> slices,
            int index,
            boolean hidden,
            ThemeTokens tokens,
            int rowId,
            int textId
    ) {
        if (index >= slices.size()) {
            views.setViewVisibility(rowId, View.GONE);
            return;
        }
        var slice = slices.get(index);
        views.setViewVisibility(rowId, View.VISIBLE);
        views.setTextViewText(textId, slice.name() + " " + WidgetStateRepository.formatMoney(slice.amountPaise(), hidden));
        views.setTextColor(textId, tokens.muted());
    }

    static RemoteViews buildCategoryLimit(
            Context context,
            WidgetStateRepository.CategoryLimitState state,
            ThemeTokens tokens,
            int appWidgetId
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_category_limit);
        int req = WidgetType.CATEGORY_LIMIT_2X2.requestCode + Math.max(0, appWidgetId % 500);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.CATEGORY_LIMIT_2X2, WidgetType.ROUTE_BUDGETS, req, state.categoryId()));

        String shortMonth = LocalDate.now().getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
        views.setTextViewText(R.id.cat_limit_eyebrow, state.categoryName() + " · " + shortMonth);
        views.setTextColor(R.id.cat_limit_eyebrow, tokens.muted());

        boolean hidden = state.hidden();
        boolean dark = tokens.dark();

        if (!state.hasLimit()) {
            views.setTextViewText(R.id.cat_limit_hero, WidgetStateRepository.formatMoney(state.spentPaise(), hidden));
            views.setTextColor(R.id.cat_limit_hero, tokens.ink());
            views.setTextViewText(R.id.cat_limit_sub, "Set a Limit");
            views.setTextColor(R.id.cat_limit_sub, WidgetTheme.roseColor(tokens));
            showSingleProgressBar(views, dark, false, 0);
            views.setTextViewText(R.id.cat_limit_footer, "Tap to choose monthly limit");
            views.setTextColor(R.id.cat_limit_footer, tokens.muted());
            return views;
        }

        if (state.overLimit()) {
            long over = Math.max(0L, state.spentPaise() - state.limitPaise());
            views.setTextViewText(R.id.cat_limit_hero, WidgetStateRepository.formatMoney(over, hidden));
            views.setTextColor(R.id.cat_limit_hero, WidgetTheme.amberText(tokens));
            views.setTextViewText(R.id.cat_limit_sub,
                "past " + WidgetStateRepository.formatMoney(state.limitPaise(), hidden) + " limit");
            views.setTextColor(R.id.cat_limit_sub, WidgetTheme.amberText(tokens));
            showSingleProgressBar(views, dark, true, 1000);
        } else {
            long left = Math.max(0L, state.limitPaise() - state.spentPaise());
            int progress = state.limitPaise() <= 0L ? 0
                : (int) Math.min(1000L, Math.round(1000.0 * state.spentPaise() / state.limitPaise()));
            views.setTextViewText(R.id.cat_limit_hero, WidgetStateRepository.formatMoney(left, hidden));
            views.setTextColor(R.id.cat_limit_hero, tokens.ink());
            views.setTextViewText(R.id.cat_limit_sub,
                "left of " + WidgetStateRepository.formatMoney(state.limitPaise(), hidden));
            views.setTextColor(R.id.cat_limit_sub, tokens.muted());
            showSingleProgressBar(views, dark, false, progress);
        }

        views.setTextViewText(R.id.cat_limit_footer,
            WidgetStateRepository.formatMoney(state.spentPaise(), hidden) + " spent");
        views.setTextColor(R.id.cat_limit_footer, tokens.muted());
        return views;
    }

    private static void showSingleProgressBar(RemoteViews views, boolean dark, boolean amber, int progress) {
        int activeId = dark
            ? (amber ? R.id.cat_limit_progress_amber : R.id.cat_limit_progress_ok)
            : (amber ? R.id.cat_limit_progress_amber_light : R.id.cat_limit_progress_ok_light);
        int[] all = {
            R.id.cat_limit_progress_ok,
            R.id.cat_limit_progress_amber,
            R.id.cat_limit_progress_ok_light,
            R.id.cat_limit_progress_amber_light
        };
        for (int id : all) {
            if (id == activeId) {
                views.setViewVisibility(id, View.VISIBLE);
                views.setProgressBar(id, 1000, Math.max(0, Math.min(1000, progress)), false);
            } else {
                views.setViewVisibility(id, View.GONE);
            }
        }
    }

    static RemoteViews buildLabelSpending(
            Context context,
            WidgetStateRepository.LabelSpendingState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_label_spending);
        int count = state.unlabelledGroupCount();

        if (count <= 0) {
            WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
                WidgetRenderer.deepLink(context, WidgetType.LABEL_SPENDING_4X1, WidgetType.ROUTE_ACTIVITY,
                    WidgetType.LABEL_SPENDING_4X1.requestCode, null));
            views.setTextViewText(R.id.label_title, "All labelled ✓");
            views.setTextColor(R.id.label_title, WidgetTheme.okColor(tokens));
            views.setTextViewText(R.id.label_sub, "Your categories are up to date");
            views.setTextColor(R.id.label_sub, tokens.muted());
            views.setViewVisibility(R.id.label_start_btn, View.GONE);
            return views;
        }

        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.LABEL_SPENDING_4X1, WidgetType.ROUTE_LABEL_SPENDING,
                WidgetType.LABEL_SPENDING_4X1.requestCode, null));
        String formattedCount = NumberFormat.getIntegerInstance(new Locale("en", "IN")).format(count);
        views.setTextViewText(R.id.label_title,
            formattedCount + (count == 1 ? " group to label" : " groups to label"));
        views.setTextColor(R.id.label_title, tokens.ink());
        views.setTextViewText(R.id.label_sub, "2 minutes sorts the biggest few");
        views.setTextColor(R.id.label_sub, tokens.muted());

        views.setViewVisibility(R.id.label_start_btn, View.VISIBLE);
        views.setInt(R.id.label_start_btn, "setBackgroundResource", R.drawable.widget_btn_rose);
        views.setTextColor(R.id.label_start_btn, WidgetTheme.onRoseColor(tokens));
        views.setOnClickPendingIntent(R.id.label_start_btn,
            WidgetRenderer.deepLink(context, WidgetType.LABEL_SPENDING_4X1, WidgetType.ROUTE_LABEL_SPENDING,
                RC_LABEL_START, null));
        return views;
    }
}
