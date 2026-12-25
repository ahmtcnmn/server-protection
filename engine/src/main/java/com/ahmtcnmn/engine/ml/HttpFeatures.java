package com.ahmtcnmn.engine.ml;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * HTTP isteği feature'ları (Madde 11). Python karşılığı: ml/features.py — İKİSİ BİREBİR AYNI OLMALI;
 * HttpFeaturesTest, Python'un ürettiği altın dosyayla (test kaynaklarında ml/golden-features.tsv) karşılaştırır.
 *
 * URL bayt olarak işlenir: ham URL UTF-8 baytlarına çevrilir, %XX → bayt, + → boşluk, geçersiz % olduğu gibi kalır.
 * Bütün sayımlar bayt değerleri üzerinden yapılır (Java ve Python bozuk UTF-8'i farklı karaktere çevirebilir).
 * Saf ve durumsuz; sonuç float (ONNX girdisi float32).
 */
public final class HttpFeatures {

    /** Model dosyasında yazılı sürümle aynı olmalı; feature tanımı değişince artırılır. */
    public static final int VERSION = 1;

    public static final List<String> NAMES = List.of(
            "url_len", "path_len", "query_len", "param_count", "max_param_len", "path_depth",
            "digit_ratio", "letter_ratio", "upper_ratio", "special_ratio",
            "quote_count", "angle_count", "paren_semi_count", "pct_raw_count", "comment_count", "space_count",
            "entropy", "nonprint_count", "method_class", "ext_class");

    public static final int SIZE = 20;

    private static final Set<String> STATIC_EXT = Set.of("css", "js", "mjs", "map", "png", "jpg", "jpeg", "gif", "svg",
            "webp", "avif", "ico", "woff", "woff2", "ttf", "eot");
    private static final Set<String> SCRIPT_EXT = Set.of("php", "jsp", "asp", "aspx", "cgi", "pl", "py", "do", "action");
    private static final double LN2 = Math.log(2);

    private HttpFeatures() {}

    /**
     * Modelin girdisi: gövde varsa (sentinel_body, ya da CSIC POST) sorgu kısmına eklenir; POST parametreleri de görülsün.
     * ml/features.py request() ile aynı. "-" nginx'in boş gövde yazımı.
     */
    public static String request(String url, String body) {
        String u = url == null ? "" : url;
        if (body == null || body.isEmpty() || body.equals("-")) return u;
        return u + (u.indexOf('?') >= 0 ? "&" : "?") + body;
    }

    public static float[] of(String method, String url) {
        byte[] raw = (url == null ? "" : url).getBytes(StandardCharsets.UTF_8);
        int q = indexOf(raw, (byte) '?', 0);
        byte[] pathRaw = q < 0 ? raw : slice(raw, 0, q);
        byte[] queryRaw = q < 0 ? new byte[0] : slice(raw, q + 1, raw.length);
        byte[] d = decode(raw);
        byte[] path = decode(pathRaw);
        byte[] query = decode(queryRaw);

        int paramCount = 0;
        int maxParam = 0;
        int start = 0;
        for (int i = 0; i <= queryRaw.length; i++) {
            if (i == queryRaw.length || queryRaw[i] == '&') {
                if (i > start) {
                    paramCount++;
                    int eq = indexOf(queryRaw, (byte) '=', start);
                    int valueLen = (eq < 0 || eq >= i) ? 0 : decode(slice(queryRaw, eq + 1, i)).length;
                    maxParam = Math.max(maxParam, valueLen);
                }
                start = i + 1;
            }
        }

        int n = d.length;
        int digits = 0, uppers = 0, lowers = 0, quotes = 0, angles = 0, parens = 0, spaces = 0, nonprint = 0;
        int[] counts = new int[256];
        for (byte x : d) {
            int b = x & 0xFF;
            counts[b]++;
            if (b >= 0x30 && b <= 0x39) digits++;
            else if (b >= 0x41 && b <= 0x5A) uppers++;
            else if (b >= 0x61 && b <= 0x7A) lowers++;
            if (b == '\'' || b == '"') quotes++;
            if (b == '<' || b == '>') angles++;
            if (b == '(' || b == ')' || b == ';') parens++;
            if (b == ' ') spaces++;
            if (b < 0x20 || b >= 0x80) nonprint++;
        }
        int letters = uppers + lowers;
        double entropy = 0;
        if (n > 0) {
            for (int c : counts) {
                if (c > 0) {
                    double p = (double) c / n;
                    entropy -= p * (Math.log(p) / LN2);
                }
            }
        }
        int pctRaw = 0;
        for (byte x : raw) if (x == '%') pctRaw++;
        int comments = countNonOverlap(d, new byte[] {'-', '-'}) + counts['#'] + countNonOverlap(d, new byte[] {'/', '*'});

        int pathDepth = 0;
        start = 0;
        for (int i = 0; i <= path.length; i++) {
            if (i == path.length || path[i] == '/') {
                if (i > start) pathDepth++;
                start = i + 1;
            }
        }

        String m = method == null ? "" : method.toUpperCase(Locale.ROOT);
        int methodClass = switch (m) {
            case "GET" -> 0;
            case "POST" -> 1;
            case "HEAD" -> 2;
            default -> 3;
        };

        int slash = lastIndexOf(path, (byte) '/');
        byte[] last = slice(path, slash + 1, path.length);
        int dot = lastIndexOf(last, (byte) '.');
        int extClass;
        if (dot < 0) {
            extClass = 0;
        } else {
            String ext = new String(last, dot + 1, last.length - dot - 1, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
            extClass = STATIC_EXT.contains(ext) ? 1 : SCRIPT_EXT.contains(ext) ? 2 : 3;
        }

        return new float[] {
            n, path.length, query.length, paramCount, maxParam, pathDepth,
            n > 0 ? (float) ((double) digits / n) : 0f,
            n > 0 ? (float) ((double) letters / n) : 0f,
            letters > 0 ? (float) ((double) uppers / letters) : 0f,
            n > 0 ? (float) ((double) (n - digits - letters) / n) : 0f,
            quotes, angles, parens, pctRaw, comments, spaces,
            (float) entropy, nonprint, methodClass, extClass
        };
    }

    /** %XX → bayt, + → boşluk; geçersiz % olduğu gibi (ml/features.py decode ile aynı). */
    static byte[] decode(byte[] raw) {
        byte[] out = new byte[raw.length];
        int o = 0;
        for (int i = 0; i < raw.length; i++) {
            byte b = raw[i];
            if (b == '%' && i + 2 < raw.length && hex(raw[i + 1]) >= 0 && hex(raw[i + 2]) >= 0) {
                out[o++] = (byte) (hex(raw[i + 1]) * 16 + hex(raw[i + 2]));
                i += 2;
            } else {
                out[o++] = b == '+' ? (byte) ' ' : b;
            }
        }
        return slice(out, 0, o);
    }

    private static int hex(byte b) {
        if (b >= '0' && b <= '9') return b - '0';
        if (b >= 'a' && b <= 'f') return b - 'a' + 10;
        if (b >= 'A' && b <= 'F') return b - 'A' + 10;
        return -1;
    }

    /** Python bytes.count gibi çakışmasız sayım. */
    private static int countNonOverlap(byte[] data, byte[] sub) {
        int count = 0;
        for (int i = 0; i + sub.length <= data.length; ) {
            boolean match = true;
            for (int j = 0; j < sub.length; j++) {
                if (data[i + j] != sub[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                count++;
                i += sub.length;
            } else {
                i++;
            }
        }
        return count;
    }

    private static int indexOf(byte[] a, byte b, int from) {
        for (int i = from; i < a.length; i++) if (a[i] == b) return i;
        return -1;
    }

    private static int lastIndexOf(byte[] a, byte b) {
        for (int i = a.length - 1; i >= 0; i--) if (a[i] == b) return i;
        return -1;
    }

    private static byte[] slice(byte[] a, int from, int to) {
        byte[] r = new byte[to - from];
        System.arraycopy(a, from, r, 0, r.length);
        return r;
    }
}
