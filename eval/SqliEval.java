import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.ahmtcnmn.engine.CompiledDetector;
import com.ahmtcnmn.engine.Detection;
import com.ahmtcnmn.engine.LogEngine;
import com.ahmtcnmn.engine.RuleLoader;
import com.ahmtcnmn.engine.RuleSet;

/**
 * Değerlendirme setindeki her isteği Agent'ın motorundan (engine) ve repodaki rules/ klasöründen geçirir (Madde 16.3).
 * Agent'la aynı kod, aynı kurallar ve aynı parser sırası kullanıldığı için sonuç Agent'ın göreceğiyle aynıdır.
 *
 * Girdi: build_sqli_set.py'nin ürettiği TSV (id, split, label, source, url).
 * Çıktı: satır başına "id \t kural \t desen" (uyan her detector için bir satır); hiçbiri uymazsa "id \t NONE",
 * nginx satırı ayrışmazsa "id \t PARSE_ERROR".
 *
 * Kullanım: java -cp <engine.jar>:<snakeyaml.jar> SqliEval.java <rules klasörü> <set.tsv> <çıktı.tsv>
 */
public class SqliEval {

    // Agent'taki agent.log-parsers sırası
    private static final List<String> PARSERS = List.of("nginx-access-body", "nginx-access");

    public static void main(String[] args) throws Exception {
        RuleSet rules = RuleLoader.fromDirectory(Path.of(args[0]));
        try (BufferedReader in = Files.newBufferedReader(Path.of(args[1]), StandardCharsets.UTF_8);
             BufferedWriter out = Files.newBufferedWriter(Path.of(args[2]), StandardCharsets.UTF_8)) {
            // Kural başlıkları: rapor "tek istekte ban" kurallarını eşikten bulur (isimden değil)
            for (CompiledDetector d : rules.detectors()) {
                var s = d.spec();
                out.write("#RULE\t" + s.name() + "\t" + s.eventType() + "\t" + s.action().mode().name()
                        + "\t" + s.action().threshold() + "\t" + s.virtualPatch() + "\n");
            }
            in.readLine(); // başlık
            String row;
            while ((row = in.readLine()) != null) {
                String[] c = row.split("\t", 5);
                String id = c[0];
                String url = c[4].replace("\"", "\\x22"); // nginx $request'teki " karakterini böyle yazar
                String line = "203.0.113.7 - - [24/Dec/2026:12:00:00 +0000] \"GET " + url
                        + " HTTP/1.1\" 200 512 \"-\" \"Mozilla/5.0\"";
                LogEngine.Result result = LogEngine.process(rules, line, PARSERS);
                if (!result.parsedOk()) {
                    out.write(id + "\tPARSE_ERROR\n");
                } else if (result.detections().isEmpty()) {
                    out.write(id + "\tNONE\n");
                } else {
                    for (Detection d : result.detections()) {
                        out.write(id + "\t" + d.rule() + "\t" + d.pattern().replace("\t", " ") + "\n");
                    }
                }
            }
        }
    }
}
