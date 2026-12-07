package app.smsworkbench.core.logging;

/** Contexts must be fixed developer tags; no exception messages, stack traces or user values. */
public final class SafeLog {
    private SafeLog() {}

    // Keep pure-Java parsers testable; WorkbenchApplication binds this to Android Log at startup.
    public static java.util.function.BiConsumer<String, String> sink =
        (context, type) -> System.err.println("SmsWorkbench " + context + ": " + type);

    public static void failure(String context, Throwable error) {
        sink.accept(context, error.getClass().getSimpleName());
    }
}
