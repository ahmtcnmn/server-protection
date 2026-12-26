package com.ahmtcnmn.engine;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Stream;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import com.ahmtcnmn.engine.CompiledDetector.Transform;
import com.ahmtcnmn.engine.spec.ActionSpec;
import com.ahmtcnmn.engine.spec.ActionSpec.Mode;
import com.ahmtcnmn.engine.spec.AppliesToSpec;
import com.ahmtcnmn.engine.spec.AppliesToSpec.Ecosystem;
import com.ahmtcnmn.engine.spec.AppliesToSpec.Op;
import com.ahmtcnmn.engine.spec.AppliesToSpec.VersionConstraint;
import com.ahmtcnmn.engine.spec.BucketSpec;
import com.ahmtcnmn.engine.spec.ConditionSpec;
import com.ahmtcnmn.engine.spec.DetectorSpec;
import com.ahmtcnmn.engine.spec.ModelSpec;
import com.ahmtcnmn.engine.spec.MetaSpec;
import com.ahmtcnmn.engine.spec.MetaSpec.CreatedBy;
import com.ahmtcnmn.engine.spec.ParserSpec;

/**
 * Kural dosyalarını okur, doğrular ve derler. Herhangi bir dosya geçersizse RuleValidationException fırlatır;
 * kısmi set dönmez (çalışan eski set yerinde kalsın).
 *
 * Klasör düzeni: parsers/*.yaml, detectors/*.yaml ve virtual-patches/*.yaml. Diğer klasörler (ör. tests/) yok sayılır.
 * Sanal yama, appliesTo ve meta'sı zorunlu bir detector'dır; adları detector'larla aynı ad alanını paylaşır.
 */
public final class RuleLoader {

    public static final String PARSERS_DIR = "parsers/";
    public static final String DETECTORS_DIR = "detectors/";
    public static final String VIRTUAL_PATCHES_DIR = "virtual-patches/";
    /** ML modelleri (Madde 11): &lt;ad&gt;.onnx (haritada base64) + &lt;ad&gt;.json (meta). */
    public static final String MODELS_DIR = "models/";
    /** Kural dosyası içeren klasörler; Agent diske yazarken de yalnız bunlara dokunur. */
    public static final List<String> RULE_DIRS = List.of(PARSERS_DIR, DETECTORS_DIR, VIRTUAL_PATCHES_DIR, MODELS_DIR);
    public static final int DEFAULT_MAX_LENGTH = 4096;

    // Agent'ın diske yazacağı yollar: klasör dışına çıkamaz (../, mutlak yol, alt klasör yok)
    private static final Pattern SAFE_PATH = Pattern.compile(
            "^((parsers|detectors|virtual-patches)/[A-Za-z0-9][A-Za-z0-9._-]{0,100}\\.ya?ml|models/[a-z0-9][a-z0-9-]{0,63}\\.(onnx|json))$");
    private static final Pattern MODEL_FILE = Pattern.compile("^models/([a-z0-9][a-z0-9-]{0,63})\\.(onnx|json)$");
    private static final int MAX_MODEL_BYTES = 4 * 1024 * 1024;
    private static final Set<String> MODEL_KEYS = Set.of("name", "threshold");
    private static final String PROFILE_SUFFIX = "-profile";
    /** v2 (Madde 11): IF + site profili, birleşik skor. Meta'da scoreType yoksa v1 (yalnız IF, skor &lt; eşik). */
    public static final String COMBINED = "combined-v1";
    private static final Pattern NAME = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final Pattern EVENT_TYPE = Pattern.compile("^[A-Z][A-Z0-9_]{0,63}$");
    // Java named group kuralı: harfle başlar, yalnız harf ve rakam
    private static final Pattern FIELD = Pattern.compile("^[a-zA-Z][a-zA-Z0-9]{0,63}$");

    private static final Set<String> PARSER_KEYS = Set.of("name", "description", "regex", "extract", "timeFormat");
    private static final Set<String> DETECTOR_KEYS = Set.of("name", "description", "eventType", "severity",
            "parsers", "field", "transforms", "maxLength", "patterns", "exclude", "conditions", "action", "meta", "appliesTo",
            "bucket", "model");
    private static final Set<String> CONDITION_KEYS = Set.of("field", "transforms", "patterns", "exclude");
    private static final Set<String> BUCKET_KEYS = Set.of("capacity", "leakspeed", "distinct", "blackhole");
    private static final int MAX_CAPACITY = 10_000;
    // leakspeed: sayı + birim (ms, s, m), ör. 500ms, 10s
    private static final Pattern LEAKSPEED = Pattern.compile("^([1-9][0-9]{0,5})(ms|s|m)$");
    private static final Duration MIN_LEAKSPEED = Duration.ofMillis(10);
    private static final Duration MAX_LEAKSPEED = Duration.ofHours(1);
    private static final Duration DEFAULT_BLACKHOLE = Duration.ofMinutes(5);
    private static final Set<String> META_KEYS = Set.of("cve", "source", "createdBy", "approvedBy", "createdAt");
    private static final int MAX_CONDITIONS = 8;
    private static final Pattern CVE = Pattern.compile("^CVE-\\d{4}-\\d{4,7}$");
    private static final Set<String> ACTION_KEYS = Set.of("mode", "threshold", "window", "skipTrusted");
    // window: sayı + birim (s, m, h), ör. 60s, 5m
    private static final Pattern WINDOW = Pattern.compile("^([1-9][0-9]{0,4})([smh])$");
    private static final Duration MAX_WINDOW = Duration.ofHours(24);
    private static final int MAX_THRESHOLD = 1000;
    private static final Set<String> APPLIES_TO_KEYS = Set.of("ecosystem", "name", "versionRange");
    private static final int MAX_APPLIES_TO = 8;
    private static final int MAX_CONSTRAINTS = 4;
    // npm'deki @kapsam/ad dahil paket adları
    private static final Pattern PACKAGE_NAME = Pattern.compile("^[A-Za-z0-9@][A-Za-z0-9@._/+-]{0,127}$");
    // ör. "< 2.19.26"; sürüm dpkg (1:2.4.52-1ubuntu4.6, 1.0~rc1) ve semver (1.2.3-beta+5) yazımlarını kapsar
    private static final Pattern CONSTRAINT = Pattern.compile("^(<=|>=|<|>|=)\\s*([0-9A-Za-z][0-9A-Za-z.:~+_-]{0,63})$");

    private RuleLoader() {}

    /** rulesDir altındaki kural klasörlerindeki (RULE_DIRS) .yaml/.yml dosyalarını yükler. */
    public static RuleSet fromDirectory(Path rulesDir) {
        return fromFiles(readDirectory(rulesDir));
    }

    /**
     * Kural dosyalarını okur (doğrulamadan): "parsers/x.yaml" → içerik. Manager bu haritayı Agent'lara olduğu gibi
     * gönderir; Agent fromFiles ile aynı seti (aynı sürümle) kurar.
     */
    public static Map<String, String> readDirectory(Path rulesDir) {
        if (!Files.isDirectory(rulesDir)) {
            throw new RuleValidationException("Kural klasörü bulunamadı: " + rulesDir.toAbsolutePath());
        }
        Map<String, String> files = new TreeMap<>();
        for (String sub : RULE_DIRS) {
            Path dir = rulesDir.resolve(sub);
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> paths = Files.list(dir)) {
                for (Path p : paths.sorted().toList()) {
                    String rel = sub + p.getFileName();
                    if (sub.equals(MODELS_DIR) ? MODEL_FILE.matcher(rel).matches() : isYaml(p)) {
                        files.put(rel, toMapContent(rel, Files.readAllBytes(p)));
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException("Kural klasörü okunamadı: " + dir, e);
            }
        }
        return files;
    }

    /**
     * Diskteki dosya baytları → kural haritasındaki içerik: .onnx base64 metin (harita ve sürüm özeti metin tabanlı),
     * diğerleri UTF-8. Agent diske yazarken toDiskBytes ile geri çevirir.
     */
    public static String toMapContent(String path, byte[] bytes) {
        return path.endsWith(".onnx") ? Base64.getEncoder().encodeToString(bytes) : new String(bytes, StandardCharsets.UTF_8);
    }

    /** Kural haritasındaki içerik → diske yazılacak baytlar (toMapContent'in tersi). */
    public static byte[] toDiskBytes(String path, String content) {
        return path.endsWith(".onnx") ? Base64.getDecoder().decode(content) : content.getBytes(StandardCharsets.UTF_8);
    }

    /** Kural dosyası yolu güvenli mi: yalnız bir kural klasörünün (RULE_DIRS) altında, düz bir .yaml/.yml dosya adı. */
    public static boolean isRuleFilePath(String path) {
        return SAFE_PATH.matcher(path).matches();
    }

    /**
     * Dosya yolu → içerik. Yol bir kural klasörünün altında olmalı (ör. "parsers/x.yaml"); diğerleri yok sayılır.
     * (Manager'dan gelen kural seti de bu yolla yüklenir.)
     */
    public static RuleSet fromFiles(Map<String, String> files) {
        Map<String, String> sorted = new TreeMap<>();
        files.forEach((path, content) -> {
            String p = path.replace('\\', '/');
            boolean model = MODEL_FILE.matcher(p).matches();
            if (model || (RULE_DIRS.stream().anyMatch(p::startsWith) && !p.startsWith(MODELS_DIR) && isYaml(Path.of(p)))) {
                sorted.put(p, content);
            }
        });
        Map<String, byte[]> profiles = new TreeMap<>();
        Map<String, String> scoreTypes = new TreeMap<>();
        Map<String, byte[]> models = loadModels(sorted, profiles, scoreTypes);

        Map<String, CompiledParser> parsers = new LinkedHashMap<>();
        List<Map.Entry<String, String>> detectorFiles = new ArrayList<>();
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (e.getKey().startsWith(MODELS_DIR)) {
                continue;
            }
            if (e.getKey().startsWith(PARSERS_DIR)) {
                CompiledParser parser = compileParser(e.getKey(), e.getValue());
                if (parsers.putIfAbsent(parser.name(), parser) != null) {
                    throw new RuleValidationException(e.getKey() + ": '" + parser.name() + "' adında başka bir parser var");
                }
            } else {
                detectorFiles.add(e);
            }
        }

        List<CompiledDetector> detectors = new ArrayList<>();
        Set<String> detectorNames = new LinkedHashSet<>();
        for (Map.Entry<String, String> e : detectorFiles) {
            CompiledDetector detector = compileDetector(e.getKey(), e.getValue(), parsers, scoreTypes);
            if (!detectorNames.add(detector.name())) {
                throw new RuleValidationException(e.getKey() + ": '" + detector.name() + "' adında başka bir detector ya da sanal yama var");
            }
            detectors.add(detector);
        }
        return new RuleSet(parsers, detectors, version(sorted), models, profiles);
    }

    // ---------------------------------------------------------------- parser

    private static CompiledParser compileParser(String file, String content) {
        Fields f = new Fields(file, loadYaml(file, content), PARSER_KEYS);
        String name = f.name();
        String regexSource = f.requiredString("regex");
        Pattern regex = compile(file, "regex", regexSource);

        Set<String> fieldNames = new LinkedHashSet<>(regex.namedGroups().keySet());
        if (fieldNames.isEmpty()) {
            throw new RuleValidationException(file + ": regex en az bir named group içermeli, ör. (?<sourceIp>\\S+)");
        }

        Map<String, Pattern> extract = new LinkedHashMap<>();
        Map<String, String> extractSpec = f.stringMap("extract");
        for (Map.Entry<String, String> e : extractSpec.entrySet()) {
            checkField(file, "extract", e.getKey());
            Pattern p = compile(file, "extract." + e.getKey(), e.getValue());
            if (p.matcher("").groupCount() < 1) {
                throw new RuleValidationException(file + ": extract." + e.getKey() + " en az bir grup içermeli; ilk grup alan değeri olur");
            }
            extract.put(e.getKey(), p);
            fieldNames.add(e.getKey());
        }

        String timeFormatSource = f.optionalString("timeFormat");
        DateTimeFormatter timeFormat = null;
        if (timeFormatSource != null) {
            if (!fieldNames.contains("time")) {
                throw new RuleValidationException(file + ": timeFormat verilmiş ama 'time' alanı yok");
            }
            try {
                timeFormat = DateTimeFormatter.ofPattern(timeFormatSource, Locale.ENGLISH);
            } catch (IllegalArgumentException e) {
                throw new RuleValidationException(file + ": geçersiz timeFormat '" + timeFormatSource + "': " + e.getMessage());
            }
        }

        ParserSpec spec = new ParserSpec(name, f.optionalString("description"), regexSource, extractSpec, timeFormatSource);
        return new CompiledParser(spec, regex, Map.copyOf(extract), timeFormat, Set.copyOf(fieldNames));
    }

    // ---------------------------------------------------------------- detector

    /**
     * models/&lt;ad&gt;.onnx + &lt;ad&gt;.json çiftlerini doğrular (Manager modeli ÇALIŞTIRMADAN): base64 çözülür, boyut
     * en fazla 4 MB, meta'daki sha256 dosyayla aynı, featureVersion engine'inkiyle (HttpFeatures.VERSION) aynı.
     */
    private static Map<String, byte[]> loadModels(Map<String, String> files, Map<String, byte[]> profiles,
                                                  Map<String, String> scoreTypes) {
        Map<String, byte[]> models = new TreeMap<>();
        for (Map.Entry<String, String> e : files.entrySet()) {
            Matcher m = MODEL_FILE.matcher(e.getKey());
            if (!m.matches()) continue;
            String name = m.group(1);
            String metaPath = MODELS_DIR + name + ".json";
            if (m.group(2).equals("json") && name.endsWith(PROFILE_SUFFIX)) {
                String owner = name.substring(0, name.length() - PROFILE_SUFFIX.length());
                if (!files.containsKey(MODELS_DIR + owner + ".onnx")) {
                    throw new RuleValidationException(e.getKey() + ": profilin modeli yok (" + owner + ".onnx)");
                }
                continue; // modelin meta'sıyla birlikte doğrulanır
            }
            if (m.group(2).equals("json")) {
                if (!files.containsKey(MODELS_DIR + name + ".onnx")) {
                    throw new RuleValidationException(e.getKey() + ": modelin kendisi yok (" + name + ".onnx)");
                }
                continue;
            }
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(e.getValue());
            } catch (IllegalArgumentException ex) {
                throw new RuleValidationException(e.getKey() + ": model içeriği base64 değil");
            }
            if (bytes.length == 0 || bytes.length > MAX_MODEL_BYTES) {
                throw new RuleValidationException(e.getKey() + ": model boyutu 1 bayt ile 4 MB arasında olmalı: " + bytes.length);
            }
            String metaContent = files.get(metaPath);
            if (metaContent == null) {
                throw new RuleValidationException(e.getKey() + ": meta dosyası yok (" + metaPath + ")");
            }
            Map<?, ?> meta = loadYaml(metaPath, metaContent);
            if (!(meta.get("featureVersion") instanceof Integer fv) || fv != com.ahmtcnmn.engine.ml.HttpFeatures.VERSION) {
                throw new RuleValidationException(metaPath + ": featureVersion " + meta.get("featureVersion")
                        + " bu engine'in feature sürümüyle (" + com.ahmtcnmn.engine.ml.HttpFeatures.VERSION + ") aynı değil; model yeniden eğitilmeli");
            }
            String sha = sha256Hex(bytes);
            if (!sha.equals(meta.get("sha256"))) {
                throw new RuleValidationException(metaPath + ": sha256 model dosyasıyla uyuşmuyor (dosya " + sha.substring(0, 12) + "…)");
            }
            String scoreType = meta.get("scoreType") instanceof String st ? st : "iforest";
            if (!scoreType.equals("iforest") && !scoreType.equals(COMBINED)) {
                throw new RuleValidationException(metaPath + ": bilinmeyen scoreType '" + scoreType + "'");
            }
            if (scoreType.equals(COMBINED)) {
                if (!(meta.get("profile") instanceof Map<?, ?> pm) || !(pm.get("sha256") instanceof String psha)) {
                    throw new RuleValidationException(metaPath + ": " + COMBINED + " modelinde profile.sha256 zorunlu");
                }
                String ppath = MODELS_DIR + name + PROFILE_SUFFIX + ".json";
                String pcontent = files.get(ppath);
                if (pcontent == null) {
                    throw new RuleValidationException(metaPath + ": site profili yok (" + ppath + ")");
                }
                byte[] pbytes = pcontent.getBytes(StandardCharsets.UTF_8);
                if (pbytes.length > MAX_MODEL_BYTES) {
                    throw new RuleValidationException(ppath + ": profil en fazla 4 MB olabilir: " + pbytes.length);
                }
                if (!sha256Hex(pbytes).equals(psha)) {
                    throw new RuleValidationException(ppath + ": sha256 meta'dakiyle uyuşmuyor");
                }
                profiles.put(name, pbytes);
            }
            scoreTypes.put(name, scoreType);
            models.put(name, bytes);
        }
        return models;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static CompiledDetector compileDetector(String file, String content, Map<String, CompiledParser> parsers,
                                                    Map<String, String> modelTypes) {
        Set<String> modelNames = modelTypes.keySet();
        Fields f = new Fields(file, loadYaml(file, content), DETECTOR_KEYS);
        String name = f.name();

        String eventType = f.requiredString("eventType");
        if (!EVENT_TYPE.matcher(eventType).matches()) {
            throw new RuleValidationException(file + ": eventType büyük harf ve alt çizgi olmalı (ör. SQL_INJECTION): " + eventType);
        }

        int severity = f.integer("severity", null);
        if (severity < 1 || severity > 5) {
            throw new RuleValidationException(file + ": severity 1 ile 5 arasında olmalı: " + severity);
        }

        List<String> parserNames = f.stringList("parsers");
        if (parserNames.isEmpty()) {
            throw new RuleValidationException(file + ": parsers boş olamaz");
        }
        for (String p : parserNames) {
            if (!parsers.containsKey(p)) {
                throw new RuleValidationException(file + ": tanımsız parser '" + p + "'");
            }
        }

        int maxLength = f.integer("maxLength", DEFAULT_MAX_LENGTH);
        if (maxLength < 16 || maxLength > 65536) {
            throw new RuleValidationException(file + ": maxLength 16 ile 65536 arasında olmalı: " + maxLength);
        }

        // Kısa biçim (field + transforms + patterns) ya da conditions: ikisi birden olmaz
        boolean shortForm = f.has("field") || f.has("transforms") || f.has("patterns") || f.has("exclude");
        ModelSpec model = null;
        if (f.has("model")) {
            if (shortForm) {
                throw new RuleValidationException(file + ": model kuralında field/patterns kısa biçimi yazılmaz; ön filtre için conditions kullanın");
            }
            Fields m = f.nested("model", MODEL_KEYS);
            String modelName = m.requiredString("name");
            if (!modelNames.contains(modelName)) {
                throw new RuleValidationException(file + ": model.name '" + modelName + "' için " + MODELS_DIR + modelName
                        + ".onnx yok (var olanlar: " + modelNames + ")");
            }
            double threshold = m.decimal("threshold");
            if (COMBINED.equals(modelTypes.get(modelName))) {
                // birleşik skor: z-skorlarının en büyüğü; anomali = skor > eşik
                if (threshold <= 0 || threshold > 100) {
                    throw new RuleValidationException(file + ": birleşik model için model.threshold 0 ile 100 arasında olmalı: " + threshold);
                }
            } else if (threshold < -1 || threshold > 1) {
                throw new RuleValidationException(file + ": model.threshold -1 ile 1 arasında olmalı: " + threshold);
            }
            for (String p : parserNames) {
                if (!parsers.get(p).fieldNames().containsAll(Set.of("method", "url"))) {
                    throw new RuleValidationException(file + ": model kuralı için '" + p + "' parser'ı method ve url alanlarını üretmeli");
                }
            }
            model = new ModelSpec(modelName, threshold);
        }
        List<Fields> conditionFields;
        if (model != null && !f.has("conditions")) {
            conditionFields = List.of();
        } else if (f.has("conditions")) {
            // model kuralında conditions ön filtredir: yalnız tutan satırlar skorlanır (ör. statik dosyalar hariç, 5d)
            if (shortForm) {
                throw new RuleValidationException(file + ": conditions varken field/transforms/patterns/exclude yazılmaz; "
                        + "hepsini conditions içine taşıyın");
            }
            conditionFields = f.nestedList("conditions", CONDITION_KEYS);
            if (conditionFields.isEmpty() || conditionFields.size() > MAX_CONDITIONS) {
                throw new RuleValidationException(file + ": conditions 1 ile " + MAX_CONDITIONS + " koşul içermeli");
            }
        } else {
            conditionFields = List.of(f);
        }

        List<ConditionSpec> conditionSpecs = new ArrayList<>();
        List<CompiledDetector.Condition> conditions = new ArrayList<>();
        for (int i = 0; i < conditionFields.size(); i++) {
            Fields c = conditionFields.get(i);
            String where = shortForm ? "" : "conditions[" + i + "].";
            String field = c.optionalString("field");
            for (String p : parserNames) {
                CompiledParser parser = parsers.get(p);
                if (field != null && !parser.fieldNames().contains(field)) {
                    throw new RuleValidationException(file + ": '" + p + "' parser'ı '" + field + "' alanını üretmiyor "
                            + "(var olanlar: " + parser.fieldNames() + ")");
                }
            }

            List<Transform> transforms = new ArrayList<>();
            for (String t : c.stringList("transforms")) {
                transforms.add(Transform.fromYaml(t).orElseThrow(() -> new RuleValidationException(
                        file + ": bilinmeyen transform '" + t + "' (urlDecode, lowercase)")));
            }

            List<String> patternSources = c.stringList("patterns");
            if (patternSources.isEmpty()) {
                throw new RuleValidationException(file + ": " + where + "patterns boş olamaz");
            }
            List<Pattern> patterns = new ArrayList<>();
            for (int j = 0; j < patternSources.size(); j++) {
                String key = where + "patterns[" + j + "]";
                Pattern pattern = compile(file, key, patternSources.get(j));
                PatternSafety.check(file, key, pattern, maxLength);
                patterns.add(pattern);
            }
            List<String> excludeSources = c.stringList("exclude");
            List<Pattern> exclude = new ArrayList<>();
            for (int j = 0; j < excludeSources.size(); j++) {
                String key = where + "exclude[" + j + "]";
                Pattern pattern = compile(file, key, excludeSources.get(j));
                PatternSafety.check(file, key, pattern, maxLength);
                exclude.add(pattern);
            }
            conditionSpecs.add(new ConditionSpec(field, c.stringList("transforms"), List.copyOf(patternSources),
                    List.copyOf(excludeSources)));
            conditions.add(new CompiledDetector.Condition(field, List.copyOf(transforms), List.copyOf(patterns),
                    List.copyOf(exclude)));
        }

        ActionSpec action = action(file, f.nested("action", ACTION_KEYS));
        BucketSpec bucket = f.has("bucket") ? bucket(file, f.nested("bucket", BUCKET_KEYS), parserNames, parsers) : null;

        MetaSpec meta = f.has("meta") ? meta(file, f.nested("meta", META_KEYS)) : null;

        List<AppliesToSpec> appliesTo = new ArrayList<>();
        if (f.has("appliesTo")) {
            List<Fields> entries = f.nestedList("appliesTo", APPLIES_TO_KEYS);
            if (entries.isEmpty() || entries.size() > MAX_APPLIES_TO) {
                throw new RuleValidationException(file + ": appliesTo 1 ile " + MAX_APPLIES_TO + " yazılım içermeli");
            }
            for (int i = 0; i < entries.size(); i++) {
                appliesTo.add(appliesTo(file, "appliesTo[" + i + "]", entries.get(i)));
            }
        }

        boolean virtualPatch = file.startsWith(VIRTUAL_PATCHES_DIR);
        if (virtualPatch) {
            if (action.skipTrusted()) {
                throw new RuleValidationException(file + ": sanal yamada action.skipTrusted yazılamaz (kesin saldırı, güvenilir IP de banlanır)");
            }
            if (appliesTo.isEmpty()) {
                throw new RuleValidationException(file + ": sanal yamada appliesTo zorunlu (hangi yazılımın hangi sürümleri için)");
            }
            if (meta == null || (meta.cve().isEmpty() && meta.source() == null)) {
                throw new RuleValidationException(file + ": sanal yamada meta zorunlu ve cve ya da source içermeli (hangi açık için)");
            }
        }

        DetectorSpec spec = new DetectorSpec(name, f.optionalString("description"), eventType, severity,
                List.copyOf(parserNames), List.copyOf(conditionSpecs), maxLength, action, meta, virtualPatch, List.copyOf(appliesTo),
                bucket, model);
        return new CompiledDetector(spec, List.copyOf(conditions));
    }

    private static BucketSpec bucket(String file, Fields b, List<String> parserNames, Map<String, CompiledParser> parsers) {
        int capacity = b.integer("capacity", null);
        if (capacity < 1 || capacity > MAX_CAPACITY) {
            throw new RuleValidationException(file + ": bucket.capacity 1 ile " + MAX_CAPACITY + " arasında olmalı: " + capacity);
        }
        String leakSource = b.requiredString("leakspeed");
        Matcher m = LEAKSPEED.matcher(leakSource);
        if (!m.matches()) {
            throw new RuleValidationException(file + ": bucket.leakspeed sayı ve birim olmalı (ör. 500ms, 10s, 1m): " + leakSource);
        }
        long amount = Long.parseLong(m.group(1));
        Duration leak = switch (m.group(2)) {
            case "ms" -> Duration.ofMillis(amount);
            case "s" -> Duration.ofSeconds(amount);
            default -> Duration.ofMinutes(amount);
        };
        if (leak.compareTo(MIN_LEAKSPEED) < 0 || leak.compareTo(MAX_LEAKSPEED) > 0) {
            throw new RuleValidationException(file + ": bucket.leakspeed 10ms ile 1 saat arasında olmalı: " + leakSource);
        }
        String distinct = b.optionalString("distinct");
        if (distinct != null) {
            for (String p : parserNames) {
                if (!parsers.get(p).fieldNames().contains(distinct)) {
                    throw new RuleValidationException(file + ": bucket.distinct: '" + p + "' parser'ı '" + distinct
                            + "' alanını üretmiyor (var olanlar: " + parsers.get(p).fieldNames() + ")");
                }
            }
        }
        Duration blackhole = DEFAULT_BLACKHOLE;
        String bhSource = b.optionalString("blackhole");
        if (bhSource != null) {
            Matcher w = WINDOW.matcher(bhSource);
            if (!w.matches()) {
                throw new RuleValidationException(file + ": bucket.blackhole sayı ve birim olmalı (ör. 60s, 5m, 1h): " + bhSource);
            }
            long n = Long.parseLong(w.group(1));
            blackhole = switch (w.group(2)) {
                case "s" -> Duration.ofSeconds(n);
                case "m" -> Duration.ofMinutes(n);
                default -> Duration.ofHours(n);
            };
            if (blackhole.compareTo(MAX_WINDOW) > 0) {
                throw new RuleValidationException(file + ": bucket.blackhole en fazla 24 saat olabilir: " + bhSource);
            }
        }
        return new BucketSpec(capacity, leak, distinct, blackhole);
    }

    private static AppliesToSpec appliesTo(String file, String where, Fields a) {
        String ecosystemSource = a.requiredString("ecosystem");
        Ecosystem ecosystem = Arrays.stream(Ecosystem.values()).filter(e -> e.yamlName().equals(ecosystemSource)).findFirst()
                .orElseThrow(() -> new RuleValidationException(file + ": " + where + ".ecosystem bilinmiyor: " + ecosystemSource
                        + " (geçerli: " + Arrays.stream(Ecosystem.values()).map(Ecosystem::yamlName).toList() + ")"));

        String name = a.requiredString("name");
        if (!PACKAGE_NAME.matcher(name).matches()) {
            throw new RuleValidationException(file + ": " + where + ".name geçersiz paket adı: " + name);
        }

        String range = a.requiredString("versionRange");
        String[] parts = range.split(",", -1);
        if (parts.length > MAX_CONSTRAINTS) {
            throw new RuleValidationException(file + ": " + where + ".versionRange en fazla " + MAX_CONSTRAINTS + " koşul içerebilir: " + range);
        }
        List<VersionConstraint> constraints = new ArrayList<>();
        for (String part : parts) {
            Matcher m = CONSTRAINT.matcher(part.strip());
            if (!m.matches()) {
                throw new RuleValidationException(file + ": " + where + ".versionRange virgülle ayrılmış karşılaştırmalar olmalı "
                        + "(ör. \"< 2.19.26\" ya da \">= 1.0, < 1.4.2\"): " + range);
            }
            String symbol = m.group(1);
            Op op = Arrays.stream(Op.values()).filter(o -> o.symbol().equals(symbol)).findFirst().orElseThrow();
            constraints.add(new VersionConstraint(op, m.group(2)));
        }
        return new AppliesToSpec(ecosystem, name, range, List.copyOf(constraints));
    }

    private static MetaSpec meta(String file, Fields m) {
        List<String> cves = m.stringList("cve");
        for (String cve : cves) {
            if (!CVE.matcher(cve).matches()) {
                throw new RuleValidationException(file + ": meta.cve CVE-YYYY-NNNN biçiminde olmalı: " + cve);
            }
        }

        String source = m.optionalString("source");
        if (source != null && (!source.startsWith("https://") || source.length() > 512 || source.contains(" "))) {
            throw new RuleValidationException(file + ": meta.source https:// ile başlayan, boşluksuz ve en fazla 512 karakterlik bir bağlantı olmalı");
        }

        String createdBySource = m.optionalString("createdBy");
        CreatedBy createdBy = null;
        if (createdBySource != null) {
            createdBy = Arrays.stream(CreatedBy.values()).filter(c -> c.name().equals(createdBySource)).findFirst()
                    .orElseThrow(() -> new RuleValidationException(file + ": meta.createdBy MANUAL, AI_MANUAL ya da AI_API olmalı: "
                            + createdBySource));
        }

        String approvedBy = m.optionalString("approvedBy");
        if (approvedBy != null && approvedBy.length() > 64) {
            throw new RuleValidationException(file + ": meta.approvedBy en fazla 64 karakter olabilir");
        }

        return new MetaSpec(List.copyOf(cves), source, createdBy, approvedBy, m.date("createdAt"));
    }

    private static ActionSpec action(String file, Fields a) {
        String modeSource = a.requiredString("mode");
        Mode mode = Arrays.stream(Mode.values()).filter(m -> m.yamlName().equals(modeSource)).findFirst()
                .orElseThrow(() -> new RuleValidationException(file + ": action.mode block, monitor ya da simulate olmalı: " + modeSource));

        int threshold = a.integer("threshold", null);
        if (threshold < 1 || threshold > MAX_THRESHOLD) {
            throw new RuleValidationException(file + ": action.threshold 1 ile " + MAX_THRESHOLD + " arasında olmalı: " + threshold);
        }

        String windowSource = a.requiredString("window");
        Matcher m = WINDOW.matcher(windowSource);
        if (!m.matches()) {
            throw new RuleValidationException(file + ": action.window sayı ve birim olmalı (ör. 60s, 5m, 1h): " + windowSource);
        }
        long amount = Long.parseLong(m.group(1));
        Duration window = switch (m.group(2)) {
            case "s" -> Duration.ofSeconds(amount);
            case "m" -> Duration.ofMinutes(amount);
            default -> Duration.ofHours(amount);
        };
        if (window.compareTo(MAX_WINDOW) > 0) {
            throw new RuleValidationException(file + ": action.window en fazla 24 saat olabilir: " + windowSource);
        }
        return new ActionSpec(mode, threshold, window, a.bool("skipTrusted", false));
    }

    // ---------------------------------------------------------------- yardımcılar

    private static boolean isYaml(Path p) {
        String n = p.getFileName().toString();
        return n.endsWith(".yaml") || n.endsWith(".yml");
    }

    private static Pattern compile(String file, String key, String source) {
        try {
            return Pattern.compile(source);
        } catch (PatternSyntaxException e) {
            throw new RuleValidationException(file + ": " + key + " geçersiz regex: " + e.getDescription() + " → " + source);
        }
    }

    private static void checkField(String file, String key, String field) {
        if (!FIELD.matcher(field).matches()) {
            throw new RuleValidationException(file + ": " + key + " alan adı harfle başlamalı ve yalnız harf/rakam içermeli: " + field);
        }
    }

    /** Güvenli YAML: yalnız düz map/list/string/sayı; Java nesnesi oluşturan etiketler (!!java...) reddedilir. */
    static Map<?, ?> loadYaml(String file, String content) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(10);
        options.setCodePointLimit(1024 * 1024);
        Object doc;
        try {
            doc = new Yaml(new SafeConstructor(options)).load(content);
        } catch (YAMLException e) {
            throw new RuleValidationException(file + ": YAML okunamadı: " + e.getMessage(), e);
        }
        if (!(doc instanceof Map<?, ?> map)) {
            throw new RuleValidationException(file + ": dosya bir YAML nesnesi (anahtar: değer) olmalı");
        }
        return map;
    }

    private static String version(Map<String, String> sortedFiles) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sortedFiles.forEach((path, content) -> {
                sha.update(path.getBytes(StandardCharsets.UTF_8));
                sha.update((byte) 0);
                sha.update(content.replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8));
                sha.update((byte) 0);
            });
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** YAML map'inden tip kontrollü okuma; bilinmeyen anahtar (yazım hatası) reddedilir. */
    private static final class Fields {
        private final String file;
        private final Map<?, ?> map;

        Fields(String file, Map<?, ?> map, Set<String> allowed) {
            this.file = file;
            this.map = map;
            for (Object key : map.keySet()) {
                if (!(key instanceof String k) || !allowed.contains(k)) {
                    throw new RuleValidationException(file + ": bilinmeyen alan '" + key + "' (geçerli alanlar: " + new java.util.TreeSet<>(allowed) + ")");
                }
            }
        }

        String name() {
            String name = requiredString("name");
            if (!NAME.matcher(name).matches()) {
                throw new RuleValidationException(file + ": name küçük harf, rakam ve tire olmalı: " + name);
            }
            return name;
        }

        String requiredString(String key) {
            String v = optionalString(key);
            if (v == null) {
                throw new RuleValidationException(file + ": '" + key + "' zorunlu");
            }
            return v;
        }

        String optionalString(String key) {
            Object v = map.get(key);
            if (v == null) return null;
            if (!(v instanceof String s)) {
                throw new RuleValidationException(file + ": '" + key + "' metin olmalı");
            }
            return s.isBlank() ? null : s;
        }

        boolean bool(String key, boolean defaultValue) {
            Object v = map.get(key);
            if (v == null) return defaultValue;
            if (!(v instanceof Boolean b)) {
                throw new RuleValidationException(file + ": '" + key + "' true ya da false olmalı");
            }
            return b;
        }

        double decimal(String key) {
            Object v = map.get(key);
            if (v == null) throw new RuleValidationException(file + ": '" + key + "' zorunlu");
            if (!(v instanceof Number n)) throw new RuleValidationException(file + ": '" + key + "' sayı olmalı");
            return n.doubleValue();
        }

        int integer(String key, Integer defaultValue) {
            Object v = map.get(key);
            if (v == null) {
                if (defaultValue == null) throw new RuleValidationException(file + ": '" + key + "' zorunlu");
                return defaultValue;
            }
            if (!(v instanceof Integer i)) {
                throw new RuleValidationException(file + ": '" + key + "' tam sayı olmalı");
            }
            return i;
        }

        List<String> stringList(String key) {
            Object v = map.get(key);
            if (v == null) return List.of();
            if (!(v instanceof List<?> list)) {
                throw new RuleValidationException(file + ": '" + key + "' liste olmalı");
            }
            List<String> result = new ArrayList<>();
            for (Object item : list) {
                if (!(item instanceof String s) || s.isEmpty()) {
                    throw new RuleValidationException(file + ": '" + key + "' yalnız boş olmayan metinler içermeli");
                }
                result.add(s);
            }
            return result;
        }

        boolean has(String key) {
            return map.get(key) != null;
        }

        /** Nesne listesi (ör. conditions); her öğenin anahtarları bilinmeyen alana karşı denetlenir. */
        List<Fields> nestedList(String key, Set<String> allowed) {
            Object v = map.get(key);
            if (!(v instanceof List<?> list)) {
                throw new RuleValidationException(file + ": '" + key + "' liste olmalı");
            }
            List<Fields> result = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                if (!(list.get(i) instanceof Map<?, ?> m)) {
                    throw new RuleValidationException(file + ": '" + key + "[" + i + "]' anahtar: değer listesi olmalı");
                }
                result.add(new Fields(file + " (" + key + "[" + i + "])", m, allowed));
            }
            return result;
        }

        /** YYYY-MM-DD tarihi. YAML tırnaksız tarihi kendisi Date'e çevirir; tırnaklı yazılırsa metin gelir. */
        LocalDate date(String key) {
            Object v = map.get(key);
            if (v == null) return null;
            if (v instanceof Date d) {
                return d.toInstant().atZone(ZoneOffset.UTC).toLocalDate();
            }
            if (v instanceof String s) {
                try {
                    return LocalDate.parse(s);
                } catch (DateTimeParseException e) {
                    // aşağıda
                }
            }
            throw new RuleValidationException(file + ": '" + key + "' YYYY-MM-DD biçiminde tarih olmalı: " + v);
        }

        /** Zorunlu iç içe nesne (ör. action); kendi anahtarları da bilinmeyen alana karşı denetlenir. */
        Fields nested(String key, Set<String> allowed) {
            Object v = map.get(key);
            if (v == null) {
                throw new RuleValidationException(file + ": '" + key + "' zorunlu");
            }
            if (!(v instanceof Map<?, ?> m)) {
                throw new RuleValidationException(file + ": '" + key + "' anahtar: değer listesi olmalı");
            }
            return new Fields(file + " (" + key + ")", m, allowed);
        }

        Map<String, String> stringMap(String key) {
            Object v = map.get(key);
            if (v == null) return Map.of();
            if (!(v instanceof Map<?, ?> m)) {
                throw new RuleValidationException(file + ": '" + key + "' anahtar: değer listesi olmalı");
            }
            Map<String, String> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!(e.getKey() instanceof String k) || !(e.getValue() instanceof String val)) {
                    throw new RuleValidationException(file + ": '" + key + "' içindeki anahtar ve değerler metin olmalı");
                }
                result.put(k, val);
            }
            return result;
        }
    }
}
