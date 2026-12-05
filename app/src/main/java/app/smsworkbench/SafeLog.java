package app.smsworkbench;

/** Contexts must be fixed developer tags; no exception messages, stack traces or user values. */
final class SafeLog {
    // Keep pure-Java parsers testable; WorkbenchApplication binds this to Android Log at startup.
    static java.util.function.BiConsumer<String, String> sink =
        (context, type) -> System.err.println("SmsWorkbench " + context + ": " + type);
    static void failure(String context, Throwable error) {
        sink.accept(context, error.getClass().getSimpleName());
    }
}
