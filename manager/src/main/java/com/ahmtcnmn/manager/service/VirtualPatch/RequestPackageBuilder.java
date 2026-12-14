package com.ahmtcnmn.manager.service.VirtualPatch;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.ahmtcnmn.manager.model.Finding;
import com.ahmtcnmn.manager.model.Vulnerability;
import com.ahmtcnmn.manager.service.Vulnerability.ExploitSignals;

/**
 * Sanal yama talep paketi (Madde 17.6): açık özeti, etkilenen ve düzeltilmiş sürümler, referanslar (yama farkı),
 * kural şeması, örnek kural ve test şablonu. Kullanıcı bunu kendi asistanına verir ya da ApiDraftProvider LLM'e gönderir.
 * Pakete sunucu adı, IP ya da dosya yolu yazılmaz; yalnız yazılım adı ve sürümü.
 */
final class RequestPackageBuilder {

    private RequestPackageBuilder() {}

    static String ruleName(Vulnerability v) {
        List<String> cves = ExploitSignals.cves(v.getAliases(), v.getId());
        String base = cves.isEmpty() ? v.getId() : cves.get(0);
        return ("vp-" + base.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")).replaceAll("-+$", "");
    }

    static String build(Vulnerability v, List<Finding> findings) {
        String name = ruleName(v);
        List<String> cves = ExploitSignals.cves(v.getAliases(), v.getId());
        StringBuilder sb = new StringBuilder();
        sb.append("# Sanal yama talebi: ").append(v.getId()).append("\n\n");
        sb.append("Aşağıdaki açık için Obsidian Sentinel kural motoruna bir sanal yama (YAML) ve test dosyası yaz. ")
          .append("Sanal yama, sunucu güncellenene kadar bu açığı hedefleyen HTTP isteklerini access log satırından yakalar.\n\n");
        sb.append("## Açık\n");
        sb.append("- Kimlik: ").append(v.getId()).append(cves.isEmpty() ? "" : " (" + String.join(", ", cves) + ")").append('\n');
        sb.append("- Özet: ").append(v.getSummary()).append('\n');
        if (v.getCvss() != null) sb.append("- CVSS: ").append(v.getCvss()).append(v.getCvssVector() == null ? "" : " (" + v.getCvssVector() + ")").append('\n');
        if (v.isKev()) sb.append("- CISA KEV: aktif olarak istismar ediliyor\n");
        if (v.getEpss() != null) sb.append(String.format(Locale.ROOT, "- EPSS: %.3f%n", v.getEpss()));
        if (v.getPublishedAt() != null) sb.append("- Yayım: ").append(LocalDate.ofInstant(v.getPublishedAt(), ZoneOffset.UTC)).append('\n');
        if (v.getDetails() != null && !v.getDetails().isBlank()) {
            String d = v.getDetails().length() > 4000 ? v.getDetails().substring(0, 4000) + "…" : v.getDetails();
            sb.append("\n### Ayrıntı\n").append(d).append('\n');
        }
        sb.append("\n## Etkilenen yazılım (bizim sunucularda)\n");
        Set<String> lines = new LinkedHashSet<>();
        String ecosystem = null, pkg = null;
        for (Finding f : findings) {
            ecosystem = f.getEcosystem();
            pkg = f.getPackageName();
            lines.add("- " + f.getEcosystem() + " / " + f.getPackageName() + ": kurulu " + f.getInstalledVersion()
                    + ", düzeltilmiş " + (f.getFixedVersion() == null ? "yok (henüz yama yayımlanmadı)" : f.getFixedVersion()));
        }
        lines.forEach(l -> sb.append(l).append('\n'));
        sb.append("\n## Referanslar (yama farkını buradan çıkar)\n");
        if (v.getReferences() != null) v.getReferences().lines().forEach(r -> sb.append("- ").append(r).append('\n'));
        if ("wordpress-plugin".equals(ecosystem) && pkg != null) {
            sb.append("- WordPress eklenti değişiklik kaydı: https://plugins.trac.wordpress.org/log/").append(pkg).append("/\n");
        }
        sb.append("\n## Kural şeması (rules/virtual-patches/").append(name).append(".yaml)\n");
        sb.append("""
                Bilinmeyen alan reddedilir. Alanlar:
                - name: küçük harf, rakam ve tire (en fazla 64). Bu talep için: %s
                - description: kısa açıklama
                - eventType: büyük harf (VIRTUAL_PATCH kullan)
                - severity: 1–5
                - parsers: [nginx-access] (form gövdesine bakacaksan [nginx-access-body]; alanları aşağıda)
                - conditions: 1–8 koşul, HEPSİ aynı satırda sağlanmalı. Her koşul: field, transforms (urlDecode, lowercase), patterns (Java regex listesi, biri eşleşse yeter).
                  Yükü (saldırının kendisi) en son koşula yaz: olay kaydında son koşulun eşleşmesi gösterilir.
                - maxLength: incelenen en fazla karakter (varsayılan 4096)
                - action: { mode: monitor, threshold: 1, window: 60s }  (ilk dağıtım her zaman monitor; engellemeye panelden geçilir)
                - meta: { cve: [CVE-...], source: https://..., createdBy: AI_MANUAL ya da AI_API, createdAt: YYYY-MM-DD }
                - appliesTo: 1–8 hedef { ecosystem, name, versionRange }. ecosystem: ubuntu, debian, wordpress, wordpress-plugin,
                  wordpress-theme, npm, pypi, packagist. versionRange: virgülle en fazla 4 karşılaştırma (<, <=, >, >=, =), ör. "< 1.4.2".
                  Agent kuralı yalnız bu yazılım/sürüm kurulu sunucularda çalıştırır.

                Parser alanları: sourceIp, user, time, method, url (path + query, ham/URL-encoded), protocol, status, bytes, referer,
                userAgent; nginx-access-body'de ayrıca body (POST gövdesi, nginx escape=json ile " → \\").

                Desen kuralları (yüklenirken otomatik denetlenir, uymayan reddedilir):
                - ReDoS: iç içe niceleyici ((a+)+, (.*a)*) ve art arda sınırsız tekrar (.*x.*y) yok; gerekirse .{0,100}.
                - Mümkün olduğunca dar yaz: açığın gerçek tetikleyicisini (yol + parametre + yük) yakala, normal kullanımı değil.
                - URL-encode atlatmalarına karşı urlDecode, büyük/küçük harfe karşı lowercase ya da (?i) kullan.
                """.formatted(name));
        sb.append("\n## Örnek sanal yama\n```yaml\n");
        sb.append("""
                name: vp-cve-2026-99999
                description: Contact Form X < 1.4.2 dosya yükleme yolu geçişi (admin-ajax cfx_upload)
                eventType: VIRTUAL_PATCH
                severity: 5
                parsers: [nginx-access-body]
                maxLength: 4096
                action: { mode: monitor, threshold: 1, window: 60s }
                meta: { cve: [CVE-2026-99999], source: https://example.org/advisory, createdBy: AI_MANUAL, createdAt: 2026-12-14 }
                appliesTo:
                  - { ecosystem: wordpress-plugin, name: contact-form-x, versionRange: "< 1.4.2" }
                conditions:
                  - field: method
                    patterns: ['^POST$']
                  - field: url
                    patterns: ['^/wp-admin/admin-ajax\\.php']
                  - field: body
                    transforms: [urlDecode, lowercase]
                    patterns: ['action=cfx_upload.{0,200}\\.\\./']
                """);
        sb.append("```\n\n## Test dosyası şablonu (rules/tests/virtual-patches/").append(name).append(".yaml)\n```yaml\n");
        sb.append("""
                detector: %s
                match:            # en az 1: saldırı satırları (tam access log satırı), yakalanmalı
                  - name: Yayımlanmış istismar örneği
                    line: '203.0.113.7 - - [14/Dec/2026:10:00:00 +0000] "POST /wp-admin/admin-ajax.php HTTP/1.1" 200 12 "-" "curl/8.7.1" "action=cfx_upload&file=..%%2F..%%2Fwp-config.php"'
                noMatch:          # en az 1: aynı uç noktaya gelen normal istekler, yakalanmamalı
                  - name: Normal form gönderimi
                    line: '198.51.100.4 - - [14/Dec/2026:10:00:00 +0000] "POST /wp-admin/admin-ajax.php HTTP/1.1" 200 12 "-" "Mozilla/5.0" "action=cfx_upload&file=resim.png"'
                """.formatted(name));
        sb.append("```\n\nmatch örneklerine atlatma çeşitlerini (URL-encode, büyük harf, fazladan parametre) de ekle; ")
          .append("noMatch'e aynı sayfanın meşru kullanımını koy.\n");
        return sb.toString();
    }
}
