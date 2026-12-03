package app.smsworkbench;

/** Logical widget identities, deep-link routes, and request codes (pure Java). */
enum WidgetType {
    PACE_4X2("pace", 4101),
    PACE_RING_2X2("pace_ring", 4102),
    QUICK_PACE_4X1("quick_pace", 4103),
    PAUSE_2X2("pause", 4104),
    WAITING_LIST_4X2("waiting_list", 4105),
    SAVED_BY_WAITING_2X2("saved_waiting", 4106),
    PLAN_4X2("plan", 4107),
    COMING_UP_4X2("coming_up", 4108),
    PAYDAY_COUNTDOWN_2X1("countdown", 4109),
    THIS_MONTH_4X2("this_month", 4110),
    CATEGORY_LIMIT_2X2("category_limit", 4111),
    LABEL_SPENDING_4X1("label_spending", 4112),
    WEEK_STREAK_4X2("week_streak", 4113),
    NEEDS_YOU_4X1("needs_you", 4114),
    LOG_CASH_4X1("log_cash", 4115),
    DAILY_LEGACY("activity", 4116),
    UPI_LEGACY("activity_upi", 4117),
    CARD_LEGACY("accounts", 4118),
    CREDIT_CARD_LEGACY("accounts_cc", 4119);

    static final String ROUTE_TODAY = "today";
    static final String ROUTE_ACTIVITY = "activity";
    static final String ROUTE_PLAN = "plan";
    static final String ROUTE_PAUSE = "pause";
    static final String ROUTE_WAITING = "waiting_list";
    static final String ROUTE_NEEDS_YOU = "needs_you";
    static final String ROUTE_SET_PACE = "set_pace";
    static final String ROUTE_BUDGETS = "budgets";
    static final String ROUTE_LABEL_SPENDING = "label_spending";
    static final String ROUTE_ACCOUNTS = "accounts";
    static final String ROUTE_INSIGHTS = "insights";
    static final String ROUTE_SETTINGS_WIDGETS = "settings_widgets";
    static final String ROUTE_DEDUCTIONS = "deductions";

    final String id;
    final int requestCode;

    WidgetType(String id, int requestCode) {
        this.id = id;
        this.requestCode = requestCode;
    }
}
