package com.ahmtcnmn.manager.Libs;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Olay kaydında Basic Auth kullanıcı adını maskeler (Madde 18c). Denenen kullanıcı adı saldırganın seçtiği bir metindir
 * ve insanlar bazen parolayı kullanıcı adı kutusuna yazar: DB'ye ve panele yalnız ilk karakter + "***" gider.
 * '-' ve boş (kullanıcı yok) olduğu gibi kalır. rawData'da nginx satırının kullanıcı alanı aynı biçimde değişir.
 */
public final class LogMasking {

    // nginx parser'larıyla aynı sınır: kullanıcı adı ilk ' [<zaman>] "' dizisine kadar
    private static final Pattern NGINX_USER = Pattern.compile(
            "^(\\S+ \\S+ )(.*?)( \\[\\d{2}/[A-Za-z]{3}/\\d{4}:\\d{2}:\\d{2}:\\d{2} [+-]\\d{4}\\] \")");

    private LogMasking() {}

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
