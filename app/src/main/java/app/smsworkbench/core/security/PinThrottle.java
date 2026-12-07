package app.smsworkbench.core.security;

/** Wall-clock-independent policy; a reboot conservatively restarts the outstanding delay. */
public final class PinThrottle {
    private PinThrottle() {}

    public record State(int failures, int boot, long deadline, long delay) {}

    public static long delay(int failures) {
        return switch (failures) {
            case 0, 1, 2 -> 0;
            case 3 -> 30_000;
            case 4 -> 60_000;
            case 5 -> 300_000;
            case 6 -> 900_000;
            default -> 3_600_000;
        };
    }

    public static State resume(State state, int boot, long elapsed) {
        return state.boot() == boot ? state
            : new State(state.failures(), boot, elapsed + state.delay(), state.delay());
    }

    public static long remaining(State state, long elapsed) { return Math.max(0, state.deadline() - elapsed); }

    public static State failure(State state, int boot, long elapsed) {
        int failures = Math.min(100, state.failures() + 1);
        long delay = delay(failures);
        return new State(failures, boot, elapsed + delay, delay);
    }
}
