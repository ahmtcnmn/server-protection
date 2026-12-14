package com.ahmtcnmn.engine.version;

/**
 * Debian sürüm karşılaştırması (deb-version(7), dpkg lib/dpkg/version.c ile aynı algoritma):
 * [epoch:]upstream[-revision]. Parçalar sırayla rakam olmayan / rakam bloklarına bölünür; rakam olmayan blokta
 * '~' her şeyden küçük (boş metinden de), harfler harf olmayanlardan küçüktür; rakam blokları sayı olarak karşılaştırılır.
 */
public final class DpkgVersion {

    public static final VersionComparator COMPARATOR = DpkgVersion::compare;

    private DpkgVersion() {}

    public static int compare(String a, String b) {
        Parts x = parse(a);
        Parts y = parse(b);
        int c = Long.compare(x.epoch, y.epoch);
        if (c != 0) return c;
        c = compareFragment(x.upstream, y.upstream);
        if (c != 0) return c;
        return compareFragment(x.revision, y.revision);
    }

    private record Parts(long epoch, String upstream, String revision) {}

    private static Parts parse(String v) {
        String s = v.trim();
        long epoch = 0;
        int colon = s.indexOf(':');
        if (colon > 0) {
            try {
                epoch = Long.parseLong(s.substring(0, colon));
            } catch (NumberFormatException e) {
                epoch = 0;
            }
            s = s.substring(colon + 1);
        }
        int dash = s.lastIndexOf('-');
        if (dash >= 0) {
            return new Parts(epoch, s.substring(0, dash), s.substring(dash + 1));
        }
        return new Parts(epoch, s, "");
    }

    // dpkg'deki order(): ~ < boş < harfler < diğer işaretler
    private static int order(char c) {
        if (Character.isDigit(c)) return 0;
        if (Character.isLetter(c)) return c;
        if (c == '~') return -1;
        return c + 256;
    }

    private static int compareFragment(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() || j < b.length()) {
            int firstDiff = 0;
            while ((i < a.length() && !Character.isDigit(a.charAt(i))) || (j < b.length() && !Character.isDigit(b.charAt(j)))) {
                int ac = i < a.length() ? order(a.charAt(i)) : 0;
                int bc = j < b.length() ? order(b.charAt(j)) : 0;
                if (ac != bc) return Integer.compare(ac, bc);
                i++;
                j++;
            }
            while (i < a.length() && a.charAt(i) == '0') i++;
            while (j < b.length() && b.charAt(j) == '0') j++;
            while (i < a.length() && Character.isDigit(a.charAt(i)) && j < b.length() && Character.isDigit(b.charAt(j))) {
                if (firstDiff == 0) firstDiff = a.charAt(i) - b.charAt(j);
                i++;
                j++;
            }
            if (i < a.length() && Character.isDigit(a.charAt(i))) return 1;
            if (j < b.length() && Character.isDigit(b.charAt(j))) return -1;
            if (firstDiff != 0) return Integer.signum(firstDiff);
        }
        return 0;
    }
}
