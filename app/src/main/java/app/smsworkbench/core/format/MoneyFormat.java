package app.smsworkbench.core.format;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/** Single currency formatter for Indian rupee digit grouping across screens, widgets, and reports. */
public final class MoneyFormat {
    private MoneyFormat() {}

    public static String compactPaise(long paise) {
        return compact(BigDecimal.valueOf(paise, 2));
    }

    public static String compact(BigDecimal amount) {
        if (amount == null) return "—";
        boolean neg = amount.signum() < 0;
        BigDecimal abs = amount.abs();
        BigDecimal stripped = abs.stripTrailingZeros();
        int decimals = stripped.scale() > 0 ? 2 : 0;
        return (neg ? "−" : "") + "₹" + format(abs, decimals);
    }

    public static String wholePaise(long paise) {
        return whole(BigDecimal.valueOf(paise, 2));
    }

    public static String whole(BigDecimal amount) {
        if (amount == null) return "—";
        boolean neg = amount.signum() < 0;
        BigDecimal rounded = amount.abs().setScale(0, RoundingMode.HALF_UP);
        return (neg ? "−" : "") + "₹" + format(rounded, 0);
    }

    public static String longFormPaise(long paise) {
        return longFormPaise(BigInteger.valueOf(paise));
    }

    public static String longFormPaise(BigInteger paise) {
        if (paise == null) return "—";
        return longForm(new BigDecimal(paise, 2));
    }

    public static String longForm(BigDecimal amount) {
        if (amount == null) return "—";
        boolean neg = amount.signum() < 0;
        return (neg ? "−" : "") + "₹" + format(amount.abs(), 2);
    }

    public static String signedCompact(BigDecimal amount) {
        if (amount == null) return "—";
        if (amount.signum() == 0) return compact(BigDecimal.ZERO);
        return (amount.signum() > 0 ? "+" : "") + compact(amount);
    }

    public static String signedLongForm(BigDecimal amount) {
        if (amount == null) return "—";
        if (amount.signum() == 0) return longForm(BigDecimal.ZERO);
        return (amount.signum() > 0 ? "+" : "") + longForm(amount);
    }

    private static String format(BigDecimal positiveAmount, int fractionDigits) {
        String plain = positiveAmount.setScale(fractionDigits, RoundingMode.HALF_UP).toPlainString();
        int dot = plain.indexOf('.');
        String intPart = dot >= 0 ? plain.substring(0, dot) : plain;
        String fracPart = dot >= 0 ? plain.substring(dot) : "";
        int len = intPart.length();
        if (len <= 3) return intPart + fracPart;
        var sb = new StringBuilder(len + len / 2 + fracPart.length());
        int head = len - 3;
        for (int i = 0; i < head; i++) {
            sb.append(intPart.charAt(i));
            int remainingInHead = head - 1 - i;
            if (remainingInHead > 0 && remainingInHead % 2 == 0) {
                sb.append(',');
            }
        }
        sb.append(',').append(intPart, head, len).append(fracPart);
        return sb.toString();
    }
}
