package com.ahmtcnmn.manager.Libs;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * SHA-512 crypt ($6$, Ulrich Drepper'in tanımı; glibc/libxcrypt crypt() ile aynı çıktı). Madde 18c: Basic Auth
 * parolası Manager'da yalnız bu hash olarak tutulur ve Agent'a hash gider; nginx auth_basic_user_file'ı crypt() ile
 * doğrular. Varsayılan 5000 tur (rounds= öneki yazılmaz), 16 karakter rastgele tuz.
 */
public final class Sha512Crypt {

    private static final String B64 = "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int ROUNDS = 5000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int[][] ORDER = {
            {0, 21, 42}, {22, 43, 1}, {44, 2, 23}, {3, 24, 45}, {25, 46, 4}, {47, 5, 26}, {6, 27, 48},
            {28, 49, 7}, {50, 8, 29}, {9, 30, 51}, {31, 52, 10}, {53, 11, 32}, {12, 33, 54}, {34, 55, 13},
            {56, 14, 35}, {15, 36, 57}, {37, 58, 16}, {59, 17, 38}, {18, 39, 60}, {40, 61, 19}, {62, 20, 41}};

    private Sha512Crypt() {}

    /** Rastgele tuzla hash: "$6$<16 tuz>$<86 karakter>". */
    public static String hash(String password) {
        char[] salt = new char[16];
        for (int i = 0; i < salt.length; i++) salt[i] = B64.charAt(RANDOM.nextInt(64));
        return hash(password, new String(salt));
    }

    /** Verilen tuzla hash (test vektörleri için); tuz en fazla 16 karakter kullanılır. */
    public static String hash(String password, String salt) {
        byte[] p = password.getBytes(StandardCharsets.UTF_8);
        byte[] s = (salt.length() > 16 ? salt.substring(0, 16) : salt).getBytes(StandardCharsets.US_ASCII);

        MessageDigest md = sha512();
        md.update(p); md.update(s); md.update(p);
        byte[] b = md.digest();

        md.update(p); md.update(s);
        for (int n = p.length; n > 0; n -= 64) md.update(b, 0, Math.min(n, 64));
        for (int n = p.length; n > 0; n >>= 1) {
            if ((n & 1) != 0) md.update(b); else md.update(p);
        }
        byte[] c = md.digest();

        for (int i = 0; i < p.length; i++) md.update(p);
        byte[] pSeq = repeat(md.digest(), p.length);

        for (int i = 0; i < 16 + (c[0] & 0xff); i++) md.update(s);
        byte[] sSeq = repeat(md.digest(), s.length);

        for (int i = 0; i < ROUNDS; i++) {
            if ((i & 1) != 0) md.update(pSeq); else md.update(c);
            if (i % 3 != 0) md.update(sSeq);
            if (i % 7 != 0) md.update(pSeq);
            if ((i & 1) != 0) md.update(c); else md.update(pSeq);
            c = md.digest();
        }

        StringBuilder out = new StringBuilder("$6$").append(new String(s, StandardCharsets.US_ASCII)).append('$');
        for (int[] o : ORDER) b64(out, c[o[0]], c[o[1]], c[o[2]], 4);
        b64(out, (byte) 0, (byte) 0, c[63], 2);
        Arrays.fill(pSeq, (byte) 0);
        return out.toString();
    }

    /** Biçim kontrolü: Agent'a giden ve nginx dosyasına yazılan değer yalnız bu biçimde olabilir. */
    public static boolean isValidHash(String h) {
        return h != null && h.matches("^\\$6\\$[./0-9A-Za-z]{1,16}\\$[./0-9A-Za-z]{86}$");
    }

    private static void b64(StringBuilder out, byte b2, byte b1, byte b0, int n) {
        int w = ((b2 & 0xff) << 16) | ((b1 & 0xff) << 8) | (b0 & 0xff);
        for (int i = 0; i < n; i++) {
            out.append(B64.charAt(w & 0x3f));
            w >>>= 6;
        }
    }

    private static byte[] repeat(byte[] digest, int len) {
        byte[] r = new byte[len];
        for (int i = 0; i < len; i++) r[i] = digest[i % digest.length];
        return r;
    }

    private static MessageDigest sha512() {
        try {
            return MessageDigest.getInstance("SHA-512");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
