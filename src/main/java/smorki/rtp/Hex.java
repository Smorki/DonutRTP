package smorki.rtp;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.ChatColor;

public final class Hex {
    private static final char SECTION = '§';
    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");
    private static final Pattern COLOR_PATTERN = Pattern.compile("(?i)(&|§)[0-9a-fk-or]");

    private Hex() {
    }

    public static String translateAllColorCodes(String message) {
        if (message == null) {
            return null;
        }

        Matcher matcher = HEX_PATTERN.matcher(message);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String hex = matcher.group(1);
            StringBuilder replacement = new StringBuilder(14).append(SECTION).append('x');
            for (int index = 0; index < hex.length(); index++) {
                replacement.append(SECTION).append(hex.charAt(index));
            }
            matcher.appendReplacement(result, replacement.toString());
        }
        matcher.appendTail(result);

        return ChatColor.translateAlternateColorCodes('&', result.toString());
    }

    public static String stripColorCodes(String message) {
        if (message == null) {
            return null;
        }

        String withoutHex = HEX_PATTERN.matcher(message).replaceAll("");
        return COLOR_PATTERN.matcher(withoutHex).replaceAll("");
    }
}
