package app.smsworkbench;

import java.time.*;
import java.util.*;

final class MindfulGoals {
    record Challenge(String kind, LocalDate start, int targetDays) {
        String label() {
            return switch (kind) {
                case "weekend" -> "Weekend no-spend";
                case "week" -> "7-day no-spend";
                default -> "1-day no-spend";
            };
        }
    }

    static int noSpendStreak(List<Ledger.Message> financialMessages, LocalDate today, ZoneId zone) {
        var spendDays = new HashSet<LocalDate>();
        for (var m : financialMessages) {
            var tx = m.transaction();
            if (tx != null && tx.kind == FinanceSms.Kind.EXPENSE && tx.amount.signum() > 0) {
                spendDays.add(Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate());
            }
        }
        if (spendDays.contains(today)) return 0;
        int streak = 0;
        for (int i = 0; i < 60; i++) {
            if (spendDays.contains(today.minusDays(i))) break;
            streak++;
        }
        return streak;
    }

    static int challengeCompletedDays(Challenge challenge, List<Ledger.Message> financialMessages, LocalDate today, ZoneId zone) {
        if (challenge == null || today.isBefore(challenge.start())) return 0;
        var spendDays = new HashSet<LocalDate>();
        for (var m : financialMessages) {
            var tx = m.transaction();
            if (tx != null && tx.kind == FinanceSms.Kind.EXPENSE && tx.amount.signum() > 0) {
                spendDays.add(Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate());
            }
        }
        int done = 0;
        for (int i = 0; i < challenge.targetDays(); i++) {
            LocalDate day = challenge.start().plusDays(i);
            if (day.isAfter(today)) break;
            if (spendDays.contains(day)) return 0;
            done++;
        }
        return done;
    }

    static String milestoneLabel(long goalPaise, long skippedPaise, int streakDays) {
        if (goalPaise > 0 && skippedPaise >= goalPaise) return "Goal reached through mindful skips";
        if (streakDays >= 7) return "7-day calm streak reached";
        if (streakDays >= 3) return "3-day calm streak reached";
        if (goalPaise > 0 && skippedPaise * 2 >= goalPaise) return "Halfway to your savings goal via skips";
        return "";
    }
}
