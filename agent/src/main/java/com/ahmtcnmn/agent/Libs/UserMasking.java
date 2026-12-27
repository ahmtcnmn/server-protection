package com.ahmtcnmn.agent.Libs;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * nginx satırındaki Basic Auth kullanıcı adını maskeler (Madde 18d; Manager'daki LogMasking ile aynı): denenen ad
 * saldırganın metnidir ve bazen yanlışlıkla parola. Agent log'una ve Manager'a ilk karakter + "***" gider.
 */
public final class UserMasking {

    private static final Pattern NGINX_USER = Pattern.compile(
            "^(\\S+ \\S+ )(.*?)( \\[\\d{2}/[A-Za-z]{3}/\\d{4}:\\d{2}:\\d{2}:\\d{2} [+-]\\d{4}\\] \")");

    private UserMasking() {}

    public static String maskUser(String user) {
        if (user == null || user.isEmpty() || user.equals("-")) return user;
        return user.codePoints().limit(1).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append) + "***";
    }

    public static String maskRawLine(String raw) {
        if (raw == null) return null;
        Matcher m = NGINX_USER.matcher(raw);
        if (!m.lookingAt()) return raw;
        String masked = maskUser(m.group(2));
        if (masked.equals(m.group(2))) return raw;
        return m.group(1) + masked + raw.substring(m.end(2));
    }
}
