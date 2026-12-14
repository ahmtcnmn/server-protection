package com.ahmtcnmn.engine.version;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PyPI sürümleri (PEP 440): [N!]N(.N)*[{a|b|rc}N][.postN][.devN][+yerel].
 * Sıra: 1.0.dev1 &lt; 1.0a1 &lt; 1.0b2 &lt; 1.0rc1 &lt; 1.0 &lt; 1.0.post1. PEP 440'a uymayan sürümde gevşek semver'e düşer.
 */
public final class Pep440Version {

    public static final VersionComparator COMPARATOR = Pep440Version::compare;

    private static final Pattern PEP440 = Pattern.compile(
            "^v?(?:(\\d+)!)?(\\d+(?:\\.\\d+)*)"
            + "(?:[-_.]?(a|b|c|rc|alpha|beta|pre|preview)[-_.]?(\\d*))?"
            + "(?:-(\\d+)|[-_.]?(?:post|rev|r)[-_.]?(\\d*))?"
            + "(?:[-_.]?dev[-_.]?(\\d*))?"
            + "(?:\\+[a-z0-9.]+)?$");

    private Pep440Version() {}

    private record Key(long epoch, long[] release, int preKind, long pre, long post, long dev) {}

    public static int compare(String a, String b) {
        Key x = parse(a);
        Key y = parse(b);
        if (x == null || y == null) return LooseVersion.compare(a, b);
        int c = Long.compare(x.epoch, y.epoch);
        if (c != 0) return c;
        int n = Math.max(x.release.length, y.release.length);
        for (int i = 0; i < n; i++) {
            c = Long.compare(i < x.release.length ? x.release[i] : 0, i < y.release.length ? y.release[i] : 0);
            if (c != 0) return c;
        }
        c = Integer.compare(x.preKind, y.preKind);
        if (c != 0) return c;
        c = Long.compare(x.pre, y.pre);
        if (c != 0) return c;
        c = Long.compare(x.post, y.post);
        if (c != 0) return c;
        return Long.compare(x.dev, y.dev);
    }

    // preKind: yalnız dev (ön sürümden de önce) = -1, a = 1, b = 2, rc = 3, son sürüm = 4
    // post yok = -1; dev yok = Long.MAX_VALUE (aynı sürümün dev'inden büyük)
    private static Key parse(String v) {
        Matcher m = PEP440.matcher(v.trim().toLowerCase(Locale.ROOT));
        if (!m.matches()) return null;
        String[] parts = m.group(2).split("\\.");
        long[] release = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            release[i] = parseLong(parts[i]);
        }
        boolean hasPre = m.group(3) != null;
        boolean hasPost = m.group(5) != null || m.group(6) != null;
        boolean hasDev = m.group(7) != null;
        int preKind;
        if (hasPre) {
            preKind = switch (m.group(3)) {
                case "a", "alpha" -> 1;
                case "b", "beta" -> 2;
                default -> 3;
            };
        } else {
            preKind = hasDev && !hasPost ? -1 : 4;
        }
        long pre = hasPre ? parseLong(m.group(4)) : 0;
        long post = m.group(5) != null ? parseLong(m.group(5)) : m.group(6) != null ? parseLong(m.group(6)) : -1;
        long dev = hasDev ? parseLong(m.group(7)) : Long.MAX_VALUE;
        return new Key(m.group(1) == null ? 0 : parseLong(m.group(1)), release, preKind, pre, post, dev);
    }

    private static long parseLong(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }
}
