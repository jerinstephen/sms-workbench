package app.smsworkbench;

enum FlowTypeSource {
    AUTO,
    USER;

    static FlowTypeSource fromStored(String raw) {
        if (USER.name().equalsIgnoreCase(raw)) return USER;
        return AUTO;
    }
}
