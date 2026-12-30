package dev.speedymr.collectionstracker.util;

import java.util.Locale;

/** Number, duration and tier formatting helpers. */
public final class Format {
    private Format() {
    }

    public static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    public static String compact(long value) {
        return compact((double) value);
    }

    public static String compact(double value) {
        double absolute = Math.abs(value);
        if (absolute < 1000.0) {
            return absolute >= 100.0 || value == Math.rint(value)
                    ? String.format(Locale.ROOT, "%.0f", value)
                    : String.format(Locale.ROOT, "%.1f", value);
        }
        String[] units = {"K", "M", "B", "T", "Q"};
        double scaled = value;
        int unit = -1;
        while (Math.abs(scaled) >= 1000.0 && unit < units.length - 1) {
            scaled /= 1000.0;
            unit++;
        }
        double magnitude = Math.abs(scaled);
        String pattern = magnitude >= 100.0 ? "%.0f" : magnitude >= 10.0 ? "%.1f" : "%.2f";
        return trimZeros(String.format(Locale.ROOT, pattern, scaled)) + units[unit];
    }

    private static String trimZeros(String input) {
        if (!input.contains(".")) {
            return input;
        }
        String result = input;
        while (result.endsWith("0")) {
            result = result.substring(0, result.length() - 1);
        }
        if (result.endsWith(".")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    public static String rate(double perMinute) {
        if (perMinute <= 0.0001 || Double.isNaN(perMinute) || Double.isInfinite(perMinute)) {
            return "0.0/min";
        }
        if (perMinute < 100.0) {
            return String.format(Locale.ROOT, "%.1f/min", perMinute);
        }
        if (perMinute < 10_000.0) {
            return String.format(Locale.ROOT, "%,.0f/min", perMinute);
        }
        return compact(perMinute) + "/min";
    }

    public static String rateShort(double perMinute) {
        if (perMinute <= 0.0001 || Double.isNaN(perMinute) || Double.isInfinite(perMinute)) {
            return "0";
        }
        if (perMinute < 100.0) {
            return String.format(Locale.ROOT, "%.1f", perMinute);
        }
        return compact(perMinute);
    }

    public static String duration(double seconds) {
        if (seconds < 0.0 || Double.isNaN(seconds) || Double.isInfinite(seconds)) {
            return "--";
        }
        if (seconds < 1.0) {
            return "<1s";
        }
        long total = (long) Math.ceil(seconds);
        long days = total / 86_400L;
        total %= 86_400L;
        long hours = total / 3_600L;
        total %= 3_600L;
        long minutes = total / 60L;
        long secs = total % 60L;
        if (days > 0L) {
            return days + "d " + hours + "h";
        }
        if (hours > 0L) {
            return hours + "h " + minutes + "m";
        }
        if (minutes > 0L) {
            return minutes + "m " + secs + "s";
        }
        return secs + "s";
    }

    public static String eta(double seconds) {
        if (seconds < 0.0) {
            return "--";
        }
        if (seconds > 86_400.0 * 365.0) {
            return ">1y";
        }
        return duration(seconds);
    }

    public static String percent(float fraction) {
        float clamped = Math.max(0.0F, Math.min(100.0F, fraction * 100.0F));
        if (clamped >= 99.95F) {
            return "100%";
        }
        return String.format(Locale.ROOT, "%.1f%%", clamped);
    }

    public static String roman(int number) {
        if (number <= 0) {
            return "0";
        }
        if (number > 3999) {
            return Integer.toString(number);
        }
        int[] values = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] numerals = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder builder = new StringBuilder();
        int remaining = number;
        for (int i = 0; i < values.length; i++) {
            while (remaining >= values[i]) {
                remaining -= values[i];
                builder.append(numerals[i]);
            }
        }
        return builder.toString();
    }

    public static String tier(int tier) {
        return tier <= 0 ? "Tier 0" : "Tier " + roman(tier);
    }

    public static String ago(long thenMs, long nowMs) {
        if (thenMs <= 0L) {
            return "never";
        }
        long seconds = Math.max(0L, (nowMs - thenMs) / 1000L);
        if (seconds < 5L) {
            return "just now";
        }
        if (seconds < 60L) {
            return seconds + "s ago";
        }
        long minutes = seconds / 60L;
        if (minutes < 60L) {
            return minutes + "m ago";
        }
        long hours = minutes / 60L;
        if (hours < 24L) {
            return hours + "h ago";
        }
        return (hours / 24L) + "d ago";
    }

    public static String capitalize(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(input.charAt(0)) + input.substring(1).toLowerCase(Locale.ROOT);
    }
}
