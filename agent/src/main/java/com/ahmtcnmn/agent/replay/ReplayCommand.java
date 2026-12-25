package com.ahmtcnmn.agent.replay;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

import com.ahmtcnmn.engine.CompiledDetector;
import com.ahmtcnmn.engine.CompiledParser;
import com.ahmtcnmn.engine.Detection;
import com.ahmtcnmn.engine.ParsedLine;
import com.ahmtcnmn.engine.RuleLoader;
import com.ahmtcnmn.engine.RuleSet;
import com.ahmtcnmn.engine.ml.ModelStage;
import com.ahmtcnmn.engine.scenario.BanSimulator;
import com.ahmtcnmn.engine.scenario.BucketStage;
import com.ahmtcnmn.engine.scenario.IpList;
import com.ahmtcnmn.engine.scenario.ThresholdCounter;
import com.ahmtcnmn.engine.spec.ActionSpec;

/**
 * Replay (çevrimdışı test) modu, Madde 9: eski bir log dosyası baştan okunur, canlı sistemin vereceği kararlar
 * simüle edilir. Spring başlatılmaz: Manager'a bağlanmak, ufw çalıştırmak ya da ağa çıkmak yapı gereği mümkün değil.
 *
 * Zincir canlıyla aynı: parser (sırayla, ilk uyan) → detector'lar → BucketStage (Agent'ın kova aşaması, Madde 5a)
 * → ThresholdCounter (Manager'ın kullandığı sınıf)
 * → BanSimulator (DecisionService kuralları). Zaman log satırından alınır. Banlı IP'nin sonraki istekleri canlıda
 * ufw'ye takılacağı için tespite girmez, "engellenirdi" diye sayılır. Canlıdaki ~1 sn'lik tespit→ban gecikmesi
 * simüle edilmez (o arada geçen istekler burada engellenmiş sayılır).
 *
 * Kullanım: java -jar agent.jar --replay access.log[,access2.log.gz] [--rules DIR] [--parsers a,b]
 *           [--ban-duration 1h] [--allowlist 127.0.0.1,::1] [--labels labels.tsv] [--report replay-report.json]
 *           [--virtual-patches all|none]
 */
public final class ReplayCommand {

    static final String FLAG = "--replay";
    private static final int MAX_LINE = 32 * 1024; // LogLineHandler ile aynı
    private static final int SAMPLES = 10;

    record Options(List<Path> files, Path rulesDir, List<String> parsers, Duration banDuration, String allowlist,
                   Path labels, Path report, boolean virtualPatches) {}

    private ReplayCommand() {}

    public static boolean requested(String[] args) {
        return Arrays.asList(args).contains(FLAG);
    }

    /** Çıkış kodu: 0 tamam, 2 kullanım ya da kural hatası, 1 okuma hatası. */
    public static int run(String[] args, PrintStream out) {
        Options o;
        try {
            o = parse(args);
        } catch (IllegalArgumentException e) {
            out.println("HATA: " + e.getMessage());
            out.println("Kullanım: java -jar agent.jar --replay <log[,log2.gz]> [--rules DIR] [--parsers a,b] "
                    + "[--ban-duration 1h] [--allowlist IP/CIDR,...] [--labels dosya] [--report dosya] [--virtual-patches all|none]");
            return 2;
        }
        RuleSet rules;
        try {
            rules = RuleLoader.fromDirectory(o.rulesDir());
            for (String p : o.parsers()) {
                if (rules.parser(p).isEmpty()) throw new IllegalArgumentException("kural setinde parser yok: " + p);
            }
        } catch (RuntimeException e) {
            out.println("HATA: kurallar yüklenemedi (" + o.rulesDir() + "): " + e.getMessage());
            return 2;
        }
        try {
            Report r = new Replay(o, rules).run();
            r.print(out, o);
            Files.writeString(o.report(), r.toJson(o), StandardCharsets.UTF_8);
            out.println("Rapor: " + o.report().toAbsolutePath());
            return 0;
        } catch (IOException e) {
            out.println("HATA: " + e.getMessage());
            return 1;
        }
    }

    static Options parse(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) continue;
            String key = a, value;
            int eq = a.indexOf('=');
            if (eq > 0) {
                key = a.substring(0, eq);
                value = a.substring(eq + 1);
            } else {
                if (i + 1 >= args.length || args[i + 1].startsWith("--")) throw new IllegalArgumentException(a + " değer ister");
                value = args[++i];
            }
            m.put(key, value);
        }
        String files = m.get(FLAG);
        if (files == null || files.isBlank()) throw new IllegalArgumentException("--replay log dosyası ister");
        List<Path> paths = new ArrayList<>();
        for (String f : files.split(",")) {
            Path p = Path.of(f.trim());
            if (!Files.isRegularFile(p)) throw new IllegalArgumentException("dosya yok: " + p);
            paths.add(p);
        }
        Path rules = m.containsKey("--rules") ? Path.of(m.get("--rules"))
                : Files.isDirectory(Path.of("/opt/sentinel/rules")) ? Path.of("/opt/sentinel/rules") : Path.of("../rules");
        List<String> parsers = Arrays.stream(m.getOrDefault("--parsers", "nginx-access-body,nginx-access").split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
        Duration ban = duration(m.getOrDefault("--ban-duration", "1h"));
        String allow = m.getOrDefault("--allowlist", "127.0.0.1,::1");
        IpList.parse(allow); // erken doğrulama
        Path labels = m.containsKey("--labels") ? Path.of(m.get("--labels")) : null;
        if (labels != null && !Files.isRegularFile(labels)) throw new IllegalArgumentException("etiket dosyası yok: " + labels);
        String vp = m.getOrDefault("--virtual-patches", "all");
        if (!vp.equals("all") && !vp.equals("none")) throw new IllegalArgumentException("--virtual-patches all ya da none");
        return new Options(paths, rules, parsers, ban, allow, labels, Path.of(m.getOrDefault("--report", "replay-report.json")),
                vp.equals("all"));
    }

    /** 30s, 5m, 1h, 2d */
    static Duration duration(String v) {
        if (!v.matches("\\d+[smhd]")) throw new IllegalArgumentException("süre 30s/5m/1h/2d biçiminde olmalı: " + v);
        long n = Long.parseLong(v.substring(0, v.length() - 1));
        Duration d = switch (v.charAt(v.length() - 1)) {
            case 's' -> Duration.ofSeconds(n);
            case 'm' -> Duration.ofMinutes(n);
            case 'h' -> Duration.ofHours(n);
            default -> Duration.ofDays(n);
        };
        if (d.isZero()) throw new IllegalArgumentException("süre sıfır olamaz");
        return d;
    }

    // ------------------------------------------------------------------ replay

    private static final class Replay {
        private final Options o;
        private final RuleSet rules;
        private final ThresholdCounter counter = new ThresholdCounter();
        private final BucketStage bucketStage = new BucketStage();
        private final ModelStage modelStage = new ModelStage();
        private final BanSimulator bans;
        private final Report r = new Report();
        private final Map<Long, Boolean> labels;

        Replay(Options o, RuleSet rules) throws IOException {
            this.o = o;
            this.rules = rules;
            this.bans = new BanSimulator(o.banDuration(), IpList.parse(o.allowlist()));
            this.labels = o.labels() == null ? null : readLabels(o.labels());
        }

        Report run() throws IOException {
            List<CompiledDetector> detectors = rules.detectors().stream()
                    .filter(d -> o.virtualPatches() || !d.spec().virtualPatch()).toList();
            Instant last = null;
            long lineNo = 0;
            for (Path file : o.files()) {
                try (BufferedReader in = reader(file)) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        lineNo++;
                        r.lines++;
                        if (line.length() > MAX_LINE) line = line.substring(0, MAX_LINE);
                        ParsedLine p = parse(line);
                        if (p == null) {
                            r.parseErrors++;
                            if (r.parseErrorSamples.size() < SAMPLES) r.parseErrorSamples.add(lineNo + ": " + cut(line, 200));
                            continue;
                        }
                        Instant at = p.time();
                        if (at == null) {
                            r.missingTime++;
                            at = last != null ? last : Instant.EPOCH;
                        }
                        last = at;
                        if (r.firstTime == null || at.isBefore(r.firstTime)) r.firstTime = at;
                        if (r.lastTime == null || at.isAfter(r.lastTime)) r.lastTime = at;

                        String ip = p.field("sourceIp");
                        boolean blocked = bans.blocks(ip, at);
                        if (blocked) r.blockedRequests++;

                        List<Detection> found = new ArrayList<>();
                        for (CompiledDetector d : detectors) {
                            if (d.appliesTo(p.parser())) d.detect(p).ifPresent(found::add);
                        }
                        found.addAll(modelStage.apply(rules, p)); // ML kuralları (Madde 11)
                        // bucket'lı kurallar (Madde 5a): canlıdaki gibi yalnız kova taşınca olay; banlı IP'nin isteği
                        // canlıda sunucuya ulaşmadığı için kovaya da dökülmez
                        if (!blocked) found = bucketStage.apply(rules, p, found, at);
                        boolean instant = false, anyBlock = false;
                        for (Detection d : found) {
                            ActionSpec action = d.rule() == null ? null : actionOf(d.rule());
                            boolean block = action != null && action.mode() == ActionSpec.Mode.BLOCK;
                            anyBlock |= block;
                            instant |= block && action.threshold() == 1;
                            if (blocked) continue; // canlıda istek sunucuya ulaşmazdı: olay da üretilmezdi
                            r.events.merge(d.rule(), 1L, Long::sum);
                            if (r.eventSamples.computeIfAbsent(d.rule(), k -> new ArrayList<>()).size() < 3) {
                                r.eventSamples.get(d.rule()).add(lineNo + ": " + cut(d.matched(), 80));
                            }
                            Optional<ThresholdCounter.Hit> hit = counter.record(d.rule(), ip, action, at);
                            if (hit.isPresent()) {
                                r.hits.merge(d.rule(), 1L, Long::sum);
                                bans.onHit(hit.get(), at).ifPresent(b -> (b.simulated() ? r.simBansByRule : r.bansByRule)
                                        .merge(b.rule(), 1L, Long::sum));
                            }
                        }
                        if (labels != null) r.score(labels.get(lineNo), instant, anyBlock);
                    }
                }
            }
            if (modelStage.lastError() != null) r.parseErrorSamples.add("MODEL: " + modelStage.lastError());
            r.bans = bans.bans();
            r.allowlistedHits = bans.allowlistedHits();
            if (labels != null) r.unlabeled = Math.max(0, r.lines - r.parseErrors - labels.size());
            return r;
        }

        private final Map<String, ActionSpec> actions = new HashMap<>();

        private ActionSpec actionOf(String rule) {
            return actions.computeIfAbsent(rule, k -> rules.detectors().stream()
                    .filter(d -> d.name().equals(k)).findFirst().map(d -> d.spec().action()).orElse(null));
        }

        private ParsedLine parse(String line) {
            for (String name : o.parsers()) {
                CompiledParser parser = rules.parser(name).orElseThrow();
                Optional<ParsedLine> p = parser.parse(line);
                if (p.isPresent()) return p.get();
            }
            return null;
        }
    }

    private static BufferedReader reader(Path file) throws IOException {
        InputStream in = Files.newInputStream(file);
        if (file.toString().endsWith(".gz")) in = new GZIPInputStream(in);
        // Bozuk UTF-8 baytları hata vermez, yerine � konur (nginx log'unda ikili çöp istekler olur)
        return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    /** Satır no (1'den, tüm dosyalar ardışık) → saldırı mı. Biçim: "no<TAB>etiket", etiket attack/normal ya da 1/0. */
    static Map<Long, Boolean> readLabels(Path file) throws IOException {
        Map<Long, Boolean> m = new HashMap<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            String[] p = s.split("[\t,; ]+");
            if (p.length < 2) continue;
            long no;
            try {
                no = Long.parseLong(p[0]);
            } catch (NumberFormatException e) {
                continue; // başlık satırı
            }
            String l = p[1].toLowerCase();
            m.put(no, l.equals("attack") || l.equals("1") || l.equals("saldiri") || l.equals("sqli"));
        }
        return m;
    }

    static String cut(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    // ------------------------------------------------------------------ rapor

    static final class Report {
        long lines, parseErrors, missingTime, blockedRequests, allowlistedHits, unlabeled;
        Instant firstTime, lastTime;
        final List<String> parseErrorSamples = new ArrayList<>();
        final Map<String, Long> events = new TreeMap<>();
        final Map<String, Long> hits = new TreeMap<>();
        final Map<String, Long> bansByRule = new TreeMap<>();
        final Map<String, Long> simBansByRule = new TreeMap<>(); // simulate modundaki kurallar (Madde 8)
        final Map<String, List<String>> eventSamples = new TreeMap<>();
        List<BanSimulator.Ban> bans = List.of();
        // etiketli ölçüm: [TP, FP, FN, TN]
        final long[] instantCm = new long[4];
        final long[] blockCm = new long[4];
        boolean scored;

        void score(Boolean attack, boolean instant, boolean anyBlock) {
            if (attack == null) return;
            scored = true;
            add(instantCm, attack, instant);
            add(blockCm, attack, anyBlock);
        }

        private static void add(long[] cm, boolean attack, boolean predicted) {
            cm[attack ? (predicted ? 0 : 2) : (predicted ? 1 : 3)]++;
        }

        static double[] prf(long[] cm) {
            double p = cm[0] + cm[1] == 0 ? 0 : (double) cm[0] / (cm[0] + cm[1]);
            double r = cm[0] + cm[2] == 0 ? 0 : (double) cm[0] / (cm[0] + cm[2]);
            double f = p + r == 0 ? 0 : 2 * p * r / (p + r);
            return new double[] {p, r, f};
        }

        long bannedIps() {
            Set<String> s = new HashSet<>();
            bans.stream().filter(b -> !b.simulated()).forEach(b -> s.add(b.ip()));
            return s.size();
        }

        long realBans() {
            return bans.stream().filter(b -> !b.simulated()).count();
        }

        void print(PrintStream out, Options o) {
            out.println("== Replay (Madde 9): " + o.files().size() + " dosya, kurallar " + o.rulesDir()
                    + ", ban süresi " + o.banDuration().toMinutes() + " dk");
            out.printf("Satır: %d | ayrıştırılan: %d | ayrıştırılamayan: %d (%.1f%%)%s%n", lines, lines - parseErrors,
                    parseErrors, lines == 0 ? 0 : 100.0 * parseErrors / lines,
                    missingTime > 0 ? " | zamansız: " + missingTime : "");
            if (firstTime != null) out.println("Dönem: " + firstTime + " – " + lastTime);
            if (lines > 0 && parseErrors * 2 > lines) {
                out.println("UYARI: satırların yarısından fazlası ayrıştırılamadı; --parsers log biçimine uymuyor olabilir");
            }
            out.println("Kural          olay    eşik    ban  simüle");
            Set<String> names = new java.util.TreeSet<>(events.keySet());
            for (String n : names) {
                out.printf("  %-24s %7d %6d %6d %6d%n", n, events.get(n), hits.getOrDefault(n, 0L),
                        bansByRule.getOrDefault(n, 0L), simBansByRule.getOrDefault(n, 0L));
            }
            out.printf("Ban: %d (%d farklı IP) | simüle ban: %d | engellenecek istek: %d | allowlist yüzünden ban yok: %d%n",
                    realBans(), bannedIps(), bans.size() - realBans(), blockedRequests, allowlistedHits);
            if (scored) {
                double[] a = prf(instantCm), b = prf(blockCm);
                out.printf("Etiketli: anında P %.3f R %.3f F1 %.3f | eşikli P %.3f R %.3f F1 %.3f%n", a[0], a[1], a[2], b[0], b[1], b[2]);
            }
        }

        String toJson(Options o) {
            Json j = new Json();
            j.open();
            j.field("files", o.files().stream().map(Path::toString).toList());
            j.field("rulesDir", o.rulesDir().toString());
            j.field("parsers", o.parsers());
            j.field("banDurationSeconds", o.banDuration().toSeconds());
            j.field("allowlist", o.allowlist());
            j.field("virtualPatches", o.virtualPatches());
            j.field("lines", lines);
            j.field("parsed", lines - parseErrors);
            j.field("parseErrors", parseErrors);
            j.field("parseErrorSamples", parseErrorSamples);
            j.field("missingTime", missingTime);
            j.field("firstTime", firstTime == null ? null : firstTime.toString());
            j.field("lastTime", lastTime == null ? null : lastTime.toString());
            Map<String, Object> perRule = new LinkedHashMap<>();
            for (String n : events.keySet()) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("events", events.get(n));
                e.put("thresholdHits", hits.getOrDefault(n, 0L));
                e.put("bans", bansByRule.getOrDefault(n, 0L));
                e.put("simulatedBans", simBansByRule.getOrDefault(n, 0L));
                e.put("samples", eventSamples.getOrDefault(n, List.of()));
                perRule.put(n, e);
            }
            j.field("rules", perRule);
            j.field("bannedIps", bannedIps());
            j.field("blockedRequests", blockedRequests);
            j.field("allowlistedHits", allowlistedHits);
            List<Object> bl = new ArrayList<>();
            for (BanSimulator.Ban b : bans) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("ip", b.ip());
                e.put("rule", b.rule());
                e.put("at", b.at().toString());
                e.put("until", b.until().toString());
                e.put("events", b.events());
                e.put("blockedAfter", b.blockedAfter());
                e.put("simulated", b.simulated());
                bl.add(e);
            }
            j.field("bans", bl);
            if (scored) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("instant", metrics(instantCm));
                m.put("threshold", metrics(blockCm));
                m.put("unlabeledLines", unlabeled);
                j.field("labeled", m);
            }
            j.close();
            return j.toString();
        }

        private static Map<String, Object> metrics(long[] cm) {
            double[] v = prf(cm);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("tp", cm[0]);
            m.put("fp", cm[1]);
            m.put("fn", cm[2]);
            m.put("tn", cm[3]);
            m.put("precision", Math.round(v[0] * 1000) / 1000.0);
            m.put("recall", Math.round(v[1] * 1000) / 1000.0);
            m.put("f1", Math.round(v[2] * 1000) / 1000.0);
            return m;
        }
    }

    /** Bağımlılıksız küçük JSON yazıcı (Agent'ı Spring'siz çalıştırdığımız için Jackson bean'ine güvenmiyoruz). */
    static final class Json {
        private final StringBuilder sb = new StringBuilder();
        private boolean first = true;

        void open() { sb.append("{\n"); first = true; }
        void close() { sb.append("\n}\n"); }

        void field(String name, Object value) {
            if (!first) sb.append(",\n");
            first = false;
            sb.append("  ").append(str(name)).append(": ");
            value(value);
        }

        private void value(Object v) {
            if (v == null) sb.append("null");
            else if (v instanceof String s) sb.append(str(s));
            else if (v instanceof Number || v instanceof Boolean) sb.append(v);
            else if (v instanceof Map<?, ?> m) {
                sb.append('{');
                boolean f = true;
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (!f) sb.append(", ");
                    f = false;
                    sb.append(str(String.valueOf(e.getKey()))).append(": ");
                    value(e.getValue());
                }
                sb.append('}');
            } else if (v instanceof Iterable<?> it) {
                sb.append('[');
                boolean f = true;
                for (Object o : it) {
                    if (!f) sb.append(", ");
                    f = false;
                    value(o);
                }
                sb.append(']');
            } else sb.append(str(v.toString()));
        }

        static String str(String s) {
            StringBuilder b = new StringBuilder("\"");
            for (char c : s.toCharArray()) {
                switch (c) {
                    case '"' -> b.append("\\\"");
                    case '\\' -> b.append("\\\\");
                    case '\n' -> b.append("\\n");
                    case '\r' -> b.append("\\r");
                    case '\t' -> b.append("\\t");
                    default -> {
                        if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                        else b.append(c);
                    }
                }
            }
            return b.append('"').toString();
        }

        @Override
        public String toString() { return sb.toString(); }
    }
}
