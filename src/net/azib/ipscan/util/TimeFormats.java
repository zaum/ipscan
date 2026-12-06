package net.azib.ipscan.util;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Formats timestamps for the last seen column.
 *
 * <p>The "smart" format is relative, similar to the macOS Finder: recent values
 * are shown as "12 sec", "3 min" or "2 hours", older ones as a date.</p>
 */
public final class TimeFormats {
    public static final String SMART = "smart";

    private TimeFormats() {
    }

    public static String format(long millis, String pattern) {
        if (millis <= 0) return "";
        if (pattern == null || pattern.isEmpty() || SMART.equals(pattern)) {
            return formatSmart(millis);
        }
        try {
            var formatter = DateTimeFormatter.ofPattern(pattern, Locale.getDefault());
            return formatter.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
        }
        catch (IllegalArgumentException e) {
            return formatSmart(millis);
        }
    }

    static String formatSmart(long millis) {
        long seconds = Math.max(0, (System.currentTimeMillis() - millis) / 1000);
        if (seconds < 5) return "now";
        if (seconds < 60) return seconds + " sec";
        long minutes = seconds / 60;
        if (minutes < 60) return minutes + " min";
        long hours = minutes / 60;
        if (hours < 24) return hours + (hours == 1 ? " hour" : " hours");
        long days = hours / 24;
        if (days < 7) return days + (days == 1 ? " day" : " days");
        var formatter = DateTimeFormatter.ofPattern("dd/MM HH:mm", Locale.getDefault());
        return formatter.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }
}
