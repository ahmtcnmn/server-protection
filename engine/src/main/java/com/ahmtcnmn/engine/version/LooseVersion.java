package com.ahmtcnmn.engine.version;

import java.util.Locale;

/**
 * WordPress, npm ve Packagist için gevşek semver: baştaki "v" atılır, "+" sonrası (build) yok sayılır.
 * Ana kısım noktalarla bölünür; eksik parça 0 sayılır (5.9 = 5.9.0). İlk "-"den sonrası ön sürümdür (1.0.0-beta.2, 6.5-RC1)
 * ve ön sürüm, ön sürümsüz halinden küçüktür. Parçalar ikisi de sayıysa sayı olarak, değilse harf duyarsız metin olarak
 * karşılaştırılır; sayı, metinden küçüktür (semver kuralı).
 */
public final class LooseVersion {

    public static final VersionComparator COMPARATOR = LooseVersion::compare;

    private LooseVersion() {}

    public static int compare(String a, String b) {
        String[] x = split(a);
        String[] y = split(b);
        int c = compareIdentifiers(x[0].split("[._]"), y[0].split("[._]"), true);
        if (c != 0) return c;
        if (x[1] == null && y[1] == null) return 0;
        if (x[1] == null) return 1;
        if (y[1] == null) return -1;
        return compareIdentifiers(x[1].split("[.\\-_]"), y[1].split("[.\\-_]"), false);
    }

    /** [ana kısım, ön sürüm ya da null] */
    private static String[] split(String v) {
        String s = v.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("v")) s = s.substring(1);
        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);
        int dash = s.indexOf('-');
        if (dash >= 0) return new String[] {s.substring(0, dash), s.substring(dash + 1)};
        // 1.0rc1 gibi tiresiz ön sürüm: ana kısım rakam ve noktadan oluşur
        int k = 0;
        while (k < s.length() && (Character.isDigit(s.charAt(k)) || s.charAt(k) == '.')) k++;
        if (k > 0 && k < s.length() && Character.isLetter(s.charAt(k))) {
            return new String[] {s.substring(0, k), s.substring(k)};
        }
        return new String[] {s, null};
    }

    private static int compareIdentifiers(String[] x, String[] y, boolean padWithZero) {
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            if (i >= x.length) return padWithZero && allZero(y, i) ? 0 : -1;
            if (i >= y.length) return padWithZero && allZero(x, i) ? 0 : 1;
            int c = compareIdentifier(x[i], y[i]);
            if (c != 0) return c;
        }
        return 0;
    }

    private static boolean allZero(String[] parts, int from) {
        for (int i = from; i < parts.length; i++) {
            if (!parts[i].matches("0*")) return false;
        }
        return true;
    }

    private static int compareIdentifier(String a, String b) {
        boolean an = a.matches("\\d+");
        boolean bn = b.matches("\\d+");
        if (an && bn) {
            String sa = a.replaceFirst("^0+(?=.)", "");
            String sb = b.replaceFirst("^0+(?=.)", "");
            return sa.length() != sb.length() ? Integer.compare(sa.length(), sb.length()) : Integer.signum(sa.compareTo(sb));
        }
        if (an) return -1;
        if (bn) return 1;
        // "rc10" ve "rc2" gibi harf+sayı parçaları: önce harf kısmı, sonra sayı
        String[] pa = a.split("(?<=\\D)(?=\\d)", 2);
        String[] pb = b.split("(?<=\\D)(?=\\d)", 2);
        int c = Integer.signum(pa[0].compareTo(pb[0]));
        if (c != 0 || pa.length == 1 || pb.length == 1) return c != 0 ? c : Integer.compare(pa.length, pb.length);
        return compareIdentifier(pa[1], pb[1]);
    }
}
