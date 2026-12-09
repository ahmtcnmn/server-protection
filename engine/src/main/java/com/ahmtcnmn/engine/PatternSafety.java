package com.ahmtcnmn.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * ReDoS kontrolü: deseni, geri izlemeyi (backtracking) patlatan tipik girdilerle dener ve regex motorunun kaç karakter
 * okuduğunu sayar. Yapay zekânın yazdığı sanal yama desenleri için (Madde 17.0); her kural yüklenirken bütün desenlere uygulanır.
 *
 * Süre yerine okuma sayısı ölçülür: aynı Java sürümünde her makinede aynı sonucu verir. Böylece Manager'ın kabul ettiği
 * bir seti yavaş bir sunucudaki Agent reddetmez. Sınır girdi uzunluğunun READS_PER_CHAR katı:
 * doğrusal desenler ve .{0,100} gibi sınırlı tekrarlar geçer; 4 KB girdide karesel (.*a.*=) ve üstel ((.*a){12}) desenler kalır.
 * Bu bir sezgisel kontrol: geçen desen kesin güvenli değildir ama bilinen felaket kalıpları yakalanır.
 */
final class PatternSafety {

    /** Girdinin karakteri başına izin verilen en fazla okuma. */
    static final int READS_PER_CHAR = 512;

    // Saldırı yüklerinde ve URL'lerde sık geçen karakterler/parçalar; tekrar edilip sonuna eşleşmeyi bozan bir karakter eklenir
    private static final List<String> UNITS = List.of(
            "a", "A", "0", " ", "\t", "'", "\"", "%", "%2", "/", "\\", ".", "-", "=", "&", "<", ">", "(", ")", ";",
            "a ", "a=", "a/", "a.", "0.", "../", "%27", "%20", "<a", "--", "/*", "or ", "1=1 ");
    private static final String[] TAILS = {"!", "\n", "\u0000"};

    private PatternSafety() {}

    /**
     * Desenin denendiği thread'in yığın boyutu. Yığın taşması thread'e göre değişir (ana thread 8 MB, diğerleri ~1 MB);
     * kontrol her yerde aynı sonucu versin ve Agent'ın thread'lerinden daha katı olsun diye sabit ve küçük tutulur.
     */
    static final long STACK_BYTES = 512 * 1024;

    /** Desen bir girdide okuma sınırını aşarsa ya da yığını taşırırsa açıklayıcı mesajla RuleValidationException fırlatır. */
    static void check(String file, String key, Pattern pattern, int maxLength) {
        RuntimeException[] failure = new RuntimeException[1];
        Thread t = new Thread(null, () -> failure[0] = run(file, key, pattern, maxLength), "redos-check", STACK_BYTES);
        t.start();
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuleValidationException(file + ": " + key + " kontrolü yarıda kesildi");
        }
        if (failure[0] != null) throw failure[0];
    }

    private static RuntimeException run(String file, String key, Pattern pattern, int maxLength) {
        for (String input : inputs(maxLength)) {
            Counted text = new Counted(input, (long) READS_PER_CHAR * input.length());
            try {
                pattern.matcher(text).find();
            } catch (BudgetExceeded e) {
                String sample = input.length() > 12 ? input.substring(0, 12) + "…" : input;
                return new RuleValidationException(file + ": " + key + " çok yavaş (ReDoS riski): " + input.length()
                        + " karakterlik '" + sample.replace("\n", "\\n") + "' girdisinde karakter başına "
                        + READS_PER_CHAR + " okumayı aştı. İç içe niceleyicilerden ((a+)+, (.*a)*) ve art arda sınırsız "
                        + "tekrardan (.*x.*y) kaçının; gerekirse .{0,100} gibi sınırlı tekrar kullanın → " + pattern.pattern());
            } catch (StackOverflowError e) {
                return new RuleValidationException(file + ": " + key + " uzun girdide yığın taşmasına yol açtı (ReDoS riski); "
                        + "(a|b)* gibi alternatifli tekrar yerine [ab]* kullanın → " + pattern.pattern());
            }
        }
        return null;
    }

    static List<String> inputs(int maxLength) {
        List<String> result = new ArrayList<>();
        for (String unit : UNITS) {
            String body = unit.repeat(Math.max(1, (maxLength - 1) / unit.length()));
            for (String tail : TAILS) {
                result.add(body + tail);
            }
        }
        return result;
    }

    private static final class BudgetExceeded extends RuntimeException {
        BudgetExceeded() {
            super(null, null, false, false);
        }
    }

    /** Okunan karakterleri sayan metin; sınır aşılınca regex motorunu durdurur. subSequence sayacı paylaşır. */
    private static final class Counted implements CharSequence {
        private final CharSequence text;
        private final long[] reads;
        private final long limit;

        Counted(CharSequence text, long limit) {
            this(text, new long[1], limit);
        }

        private Counted(CharSequence text, long[] reads, long limit) {
            this.text = text;
            this.reads = reads;
            this.limit = limit;
        }

        @Override
        public char charAt(int index) {
            if (++reads[0] > limit) throw new BudgetExceeded();
            return text.charAt(index);
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Counted(text.subSequence(start, end), reads, limit);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }
}
