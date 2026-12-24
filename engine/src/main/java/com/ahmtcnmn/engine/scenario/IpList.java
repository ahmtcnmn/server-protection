package com.ahmtcnmn.engine.scenario;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * IP ve CIDR listesi (Replay'in allowlist'i ve agent.never-block için). Yalnız IP yazımı kabul edilir:
 * InetAddress'e hostname gitmez, DNS sorgusu yapılmaz.
 */
public final class IpList implements Predicate<String> {

    private static final Pattern IP_CHARS = Pattern.compile("^[0-9a-fA-F:.]{2,45}$");
    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    private record Range(byte[] network, int prefix) {}

    private final List<Range> ranges;

    private IpList(List<Range> ranges) {
        this.ranges = ranges;
    }

    /** "127.0.0.1,::1,10.0.0.0/8" gibi virgüllü liste; geçersiz giriş IllegalArgumentException. */
    public static IpList parse(String csv) {
        List<Range> ranges = new ArrayList<>();
        if (csv != null) {
            for (String part : csv.split(",")) {
                String v = part.trim();
                if (v.isEmpty()) continue;
                int slash = v.indexOf('/');
                String host = slash >= 0 ? v.substring(0, slash) : v;
                byte[] addr = toBytes(host);
                if (addr == null) throw new IllegalArgumentException("Geçersiz IP ya da CIDR: " + v);
                int prefix = slash >= 0 ? Integer.parseInt(v.substring(slash + 1)) : addr.length * 8;
                if (prefix < 0 || prefix > addr.length * 8) throw new IllegalArgumentException("Geçersiz prefix: " + v);
                ranges.add(new Range(addr, prefix));
            }
        }
        return new IpList(List.copyOf(ranges));
    }

    @Override
    public boolean test(String ip) {
        byte[] addr = toBytes(ip);
        if (addr == null) return false;
        for (Range r : ranges) {
            if (r.network().length == addr.length && samePrefix(r.network(), addr, r.prefix())) return true;
        }
        return false;
    }

    private static boolean samePrefix(byte[] a, byte[] b, int bits) {
        int full = bits / 8;
        for (int i = 0; i < full; i++) {
            if (a[i] != b[i]) return false;
        }
        int rest = bits % 8;
        if (rest == 0) return true;
        int mask = 0xFF << (8 - rest) & 0xFF;
        return (a[full] & mask) == (b[full] & mask);
    }

    private static byte[] toBytes(String ip) {
        if (ip == null) return null;
        String v = ip.trim();
        // IPv6 ':' içerir; değilse noktalı IPv4 olmalı ("beef" gibi hex kelime hostname sayılıp DNS'e gitmesin)
        if (!IP_CHARS.matcher(v).matches() || (!v.contains(":") && !IPV4.matcher(v).matches())) return null;
        try {
            return InetAddress.getByName(v).getAddress();
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
