package com.ahmtcnmn.engine;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.ahmtcnmn.engine.spec.DetectorSpec;

/** Derlenmiş detector: koşulları sırayla dener; hepsi sağlanırsa son koşulun ilk eşleşen desenini döner. */
public final class CompiledDetector {

    /** YAML'daki transforms listesinde kullanılabilecek dönüşümler. */
    public enum Transform {
        URL_DECODE("urlDecode"),
        LOWERCASE("lowercase");

        private final String yamlName;

        Transform(String yamlName) {
            this.yamlName = yamlName;
        }

        public String yamlName() {
            return yamlName;
        }

        static Optional<Transform> fromYaml(String name) {
            for (Transform t : values()) {
                if (t.yamlName.equals(name)) return Optional.of(t);
            }
            return Optional.empty();
        }

        String apply(String value) {
            return switch (this) {
                case URL_DECODE -> urlDecode(value);
                case LOWERCASE -> value.toLowerCase(Locale.ROOT);
            };
        }

        private static String urlDecode(String value) {
            try {
                return URLDecoder.decode(value, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return value; // bozuk %-kodlaması: ham haliyle incele
            }
        }
    }

    /** Derlenmiş koşul: alan, dönüşümler, desenler (biri eşleşmesi yeter) ve hariç tutma desenleri (biri eşleşirse yok). */
    record Condition(String field, List<Transform> transforms, List<Pattern> patterns, List<Pattern> exclude) {}

    private final DetectorSpec spec;
    private final List<Condition> conditions;

    CompiledDetector(DetectorSpec spec, List<Condition> conditions) {
        this.spec = spec;
        this.conditions = conditions;
    }

    public String name() {
        return spec.name();
    }

    public DetectorSpec spec() {
        return spec;
    }

    public boolean appliesTo(String parser) {
        return spec.parsers().contains(parser);
    }

    /**
     * Bütün koşullar sağlanırsa eşleşme döner. Olayda son koşulun alanı ve eşleşmesi gösterilir
     * (kurallarda saldırı yükünün bulunduğu koşul en sona yazılır; öncekiler method/yol gibi daraltıcılardır).
     */
    public Optional<Detection> detect(ParsedLine line) {
        if (spec.model() != null) {
            return Optional.empty(); // model kuralının koşulları yalnız ön filtredir; tespiti ModelStage yapar
        }
        return match(line);
    }

    /** Model kuralının ön filtresi (Madde 11, 5d): koşul yoksa her satır, varsa yalnız bütün koşulları tutan satır skorlanır. */
    public boolean passes(ParsedLine line) {
        return conditions.isEmpty() || match(line).isPresent();
    }

    private Optional<Detection> match(ParsedLine line) {
        Detection last = null;
        for (Condition c : conditions) {
            String value = c.field() == null ? line.raw() : line.field(c.field());
            if (value == null) {
                return Optional.empty(); // alan bu satırda yok (opsiyonel grup eşleşmedi)
            }
            for (Transform t : c.transforms()) {
                value = t.apply(value);
            }
            if (value.length() > spec.maxLength()) {
                value = value.substring(0, spec.maxLength());
            }
            for (Pattern x : c.exclude()) {
                if (x.matcher(value).find()) {
                    return Optional.empty(); // hariç tutulan değer (ör. statik dosya)
                }
            }
            last = null;
            for (Pattern p : c.patterns()) {
                Matcher m = p.matcher(value);
                if (m.find()) {
                    last = new Detection(spec.name(), spec.eventType(), spec.severity(), c.field(), p.pattern(), m.group());
                    break;
                }
            }
            if (last == null) {
                return Optional.empty();
            }
        }
        return Optional.ofNullable(last);
    }
}
