# 🛡️ Obsidian Sentinel

Sunucu loglarını canlı izleyip saldırıları tespit eden ve saldırganın IP'sini **otomatik olarak firewall'da (ufw) engelleyen** bir Manager–Agent güvenlik sistemi. Kurallar koddan bağımsız YAML dosyalarıdır; regex kurallarının yanında siteye özel bir makine öğrenmesi modeli, açıklı yazılımlar için sanal yama ve panelden yönetilen giriş koruması vardır.

- **Agent:** İzlenen sunucuda (Ubuntu + ufw) çalışır. Logları okur, kurallara uyan istekleri Manager'a bildirir, ban kararlarını ufw ile uygular, yazılım envanterini çıkarır, giriş korumasını nginx'e yazar. Port açmaz.
- **Manager:** Merkezdir. Olayları saklar, kuralın eşiği aşılınca süreli ban kararı verir, kuralları ve ayarları Agent'lara dağıtır, zafiyet kaynaklarını eşleştirir, panel için API sunar.
- **Panel:** Agent'lar, olaylar, engeller, simülasyon, allowlist ve kısmi güven, giriş koruması, kurallar, yazılımlar, zafiyetler ve sanal yamalar için web arayüzü.

## Nasıl çalışır

```
Saldırgan ──► nginx ──► access.log ──► AGENT ── olay ──► MANAGER (MySQL)
                                         ▲                   │ kuralın eşiği aşıldı → alert + süreli ban kararı
                                         │                   ▼
                        ufw insert 1 deny ◄── decision stream (Agent sorar, long-polling)
```

1. Agent log satırını **parser** ile alanlara ayırır (IP, kullanıcı, method, url, status, POST gövdesi) ve **detector** kurallarını ilgili alana uygular. Bir kural desenlere, birden çok koşula, bir **kovaya** (leaky bucket: "kısa sürede 15'ten fazla farklı 404") ya da bir **ML modelinin skoruna** bakabilir.
2. Eşleşme olursa olay kural, yakalanan metin ve maskelenmiş alanlarla Manager'a gider (parola, token ve Basic Auth kullanıcı adı maskelenir).
3. Manager kuralın `action` bloğuna göre karar verir: `block` (eşik aşılınca süreli ban), `simulate` (ban kararı üretir ama uygulamaz; yeni kuralı canlı trafikte denemek için) ya da `monitor` (yalnız kayıt). Allowlist'teki IP'ler hiç banlanmaz.
4. Agent'lar kararları **decision stream** ile çeker: IP'yi ufw kural listesinin en başına `sentinel:<ip>` yorumuyla ekler ve açık bağlantılarını keser. Saldırı isteğinden ban'a ≈1 sn.
5. Süre dolunca ya da panelden "Unblock" denince Manager kararı kapatır, Agent ufw kuralını kaldırır.

**Tasarım notları**
- **Bağlantıyı hep Agent başlatır:** heartbeat 30 sn, kararlar long-polling ile. NAT/firewall arkasındaki sunucuda port açmak gerekmez.
- **Kuyruk:** Manager'a ulaşılamazsa olaylar Agent'taki H2 kuyruğunda bekler. Geç gelen olaylar kaydedilir ama eşiğe sayılmaz (saatler önceki saldırı için şimdi ban verilmesin).
- **Kurallar Manager'dan dağıtılır:** Manager `rules/` klasörünü dakikada bir okur ve doğrular. Sürümü farklı Agent yeni seti çeker. Hatalı set hiçbir Agent'a gitmez; Agent kendi motoruyla yeniden doğrular, reddederse eski setle devam eder.
- **Kararların sahibi Manager:** Agent uyguladığı kararları H2'de tutar ve ufw'yi yeniden başlayınca eşitler. Yalnız `sentinel:` yorumlu ufw kurallarına dokunur.
- **Son emniyet:** `agent.never-block` listesindeki IP'ler, Manager istese bile Agent tarafından engellenmez.
- **Kimlik doğrulama:** Agent ↔ Manager HTTPS + API key (SHA-256 ile saklanır), panel JWT + refresh token (parolalar BCrypt). Agent yalnız Manager'ın kendi sertifikasına güvenir.

## Özellikler

| Özellik | Kısaca |
|---|---|
| Kural motoru (`engine/`) | YAML parser ve detector'lar, çoklu koşul ve `exclude`, ReDoS denetimi, leaky bucket, her kural için zorunlu test dosyası |
| Süreli ban ve allowlist | Otomatik ve elle ban, CIDR destekli süreli allowlist, global ya da tek Agent kapsamı |
| Simülasyon | `mode: simulate` ya da global gözlem modu: "bu kural kimi banlardı" panelde görünür, ufw değişmez |
| Replay | `java -jar agent.jar --replay <log>`: geçmiş log'u canlıdakiyle aynı kod ve eşiklerle oynatır; etiketli veriyle precision/recall |
| ML anomali tespiti | Siteye özel model: Isolation Forest + site profili (3-gram, yol/parametre uzunluğu), ONNX ile Agent'ta çalışır |
| Envanter ve zafiyetler | Agent dpkg, lockfile ve WordPress eklentilerini çıkarır; Manager OSV, Wordfence ve EPSS ile eşleştirip P1–P3 önceliklendirir |
| Sanal yama | Açıklı sürüme özel kural (`rules/virtual-patches/`), yazılım güncellenince kendiliğinden emekli olur |
| Giriş koruması | Panelden yönetilen nginx Basic Auth: sabit IP'ler parolasız, yanlış parola ×3 → ban, doğru girişten sonra süreli kısmi güven |

## Ölçüm sonuçları

| Ölçüm | Sonuç |
|---|---|
| SQLi kuralları, kilitli test seti (HttpParams + CSIC) | anında F1 0,51 → 0,93; eşikli F1 0,99; yanlış alarm 0 |
| Anomali tespiti, CSIC 2010 test bölümü | yakalama regex %11,3 → regex + ML %50,1; yanlış alarm %0,31; precision 0,99 |
| Saldırı isteğinden ban'a | ≈8 sn → ≈1 sn (long-polling) |
| Sanal yama, gerçek açıklı eklenti (CVE-2024-1071) | 10 normal istekte 0 yanlış alarm, 6/6 saldırı yakalandı; eklenti güncellenince 4 dk 6 sn'de emekli |
| 4 aylık gerçek VDS log'u (Replay) | `http-404-scan` 88 simüle banın hepsi tarayıcı; gerçek Googlebot ve Bingbot hiç banlanmadı |
| Agent belleği (VDS, 1 saat) | ≈262 MiB (heap 128 MB sınırı, port açmadan) |

Ölçüm araçları `eval/` (SQLi seti) ve `ml/` (model eğitimi, CSIC ölçümü) altında; ham veriler repoya girmez.

Ayrıntılı raporlar: [Lab ve ölçüm raporu](docs/lab-ve-olcum-raporu.md) (envanter, sanal yama, SQLi seti, long-polling, bellek, tarama, ML ve giriş koruması testleri) ve [ML anomali raporu](docs/ml-anomali-raporu.md) (v1 → v2, kararlar, hatalar, sınırlar).

## Teknolojiler

| Bileşen | Teknolojiler |
|---|---|
| Manager | Java 21, Spring Boot 4.1, Spring Security + JWT, MySQL, Bucket4j (rate limit) |
| Agent | Java 21, Spring Boot 4.1 (web sunucusu kapalı), Apache Commons IO (Tailer), H2, ONNX Runtime, ufw |
| Kural motoru | Saf Java, SnakeYAML |
| Panel | React 19, TypeScript, Vite, Tailwind CSS, Axios |
| ML | Python 3.12, scikit-learn, skl2onnx (yalnız eğitim; çalışma anında Python yok) |

## Çalıştırma (yerel)

Gereksinimler: Java 21, MySQL, Node.js 18+.

```bash
# 0) Ortak kural motoru: Agent ve Manager'dan önce bir kez (engine değişince tekrar) kurulur
cd engine && ./mvnw install

# 1) Manager → https://localhost:8443
mysql -u root -p -e "CREATE DATABASE manager;"
cd manager && ./mvnw spring-boot:run

# 2) Panel → http://localhost:5173 (admin hesabıyla giriş)
cd frontend && npm install && npm run dev

# 3) Agent → test log dosyalarını izler, kuralları repo kökündeki rules/ klasöründen okur
touch /tmp/test-access.log /tmp/test-db.log /tmp/test-system.log
cd agent && ./mvnw spring-boot:run
```

**Yeni Agent kaydı:** Panelde *Agents → Add agent*. API key yalnız bir kez gösterilir; Agent'taki `manager.api-key` ayarına yazılır.

**Yerel test:** Agent'ın izlediği dosyaya bir saldırı satırı ekleyin:

```bash
echo '1.2.3.4 - - [01/Jan/2026:00:00:00 +0000] "GET /login?id=1%20UNION%20SELECT%201 HTTP/1.1" 200 0 "-" "curl"' >> /tmp/test-access.log
```

Agent satırı yakalar, Manager ban kararı verir. Gerçek engelleme yalnız ufw olan Linux sunucuda çalışır; Mac'te ufw komutu başarısız olur ve bu beklenen davranıştır.

## Tespit kuralları (`rules/`)

```
rules/parsers/          Log formatı → alanlar (nginx-access, nginx-access-body, raw-line)
rules/detectors/        Tespit kuralları
rules/virtual-patches/  Belirli yazılım sürümlerine özel kurallar (appliesTo + meta zorunlu)
rules/models/           ML modelleri (.onnx + meta + site profili; siteye özel olanlar repoya girmez)
rules/tests/            Her kural için "yakalamalı / yakalamamalı" örnekleri
```

| Kural | Ne yakalar | Eylem |
|---|---|---|
| `sqli-strong`, `sqli-medium`, `sqli-comment` | URL ve gövdede SQL injection (kesinlik kademeli) | block, eşik 1–3 |
| `scan-rce` | Komut çalıştırma ve path traversal denemeleri | block, anında |
| `scan-sensitive-files` | `.env`, `.git`, anahtar ve yedek dosyası taraması | block, 5 dk'da 2 |
| `http-404-scan` | Kısa sürede çok sayıda farklı var olmayan yol (kova) | block |
| `login-bruteforce`, `login-probe-anon` | Basic Auth'ta yanlış parola / kullanıcı adsız deneme | block, 10 dk'da 3 (panelden ayarlanır) / 10 |
| `anomaly-http` | Sitenin normal trafiğine benzemeyen istekler (ML, kova) | simulate |
| `db-auth-failure`, `system-suspicious` | Veritabanı ve sistem loglarında şüpheli satır | monitor |

```yaml
# rules/detectors/http-404-scan.yaml (kısaltılmış)
name: http-404-scan
eventType: HTTP_SCAN
parsers: [nginx-access-body, nginx-access]
conditions:
  - field: url
    patterns: ['^/']
    exclude: ['(?i)^/(favicon\.ico|robots\.txt)($|\?)']   # tarayıcının kendiliğinden istedikleri
  - field: status
    patterns: ['^404$']
bucket: { capacity: 15, leakspeed: 10s, distinct: url, blackhole: 5m }
action: { mode: block, threshold: 1, window: 60s, skipTrusted: true }
```

- `action.mode`: `block` | `simulate` | `monitor`; `threshold` ve `window` eşik. `skipTrusted: true` olan kural, doğru giriş yapmış (kısmi güvenilir) IP'yi banlamaz; SQLi, `scan-rce` ve sanal yamalarda bu alan yoktur.
- Kural değişikliği için Manager'ın `rules/` klasöründeki dosyayı düzenlemek yeterli: Manager dakikada bir yükler, Agent'lar sıradaki heartbeat'te alır. Yeni bir kural yayına almadan önce `mode: simulate` ile canlıda ya da Replay ile geçmiş log'da denenebilir.
- Her kuralın `rules/tests/` altında test dosyası zorunludur; `cd engine && ./mvnw test` hepsini çalıştırır.

## Önemli ayarlar

| Ayar | Nerede | Açıklama |
|---|---|---|
| `security.ban-duration` | Manager | Otomatik ban süresi (`30s`, `5m`, `1h`) |
| `security.whitelisted-ips` | Manager | Silinemeyen allowlist girişleri; diğerleri panelden |
| `security.rules-dir` | Manager | Dağıtılan kuralların klasörü |
| `vulnerabilities.p1-epss`, `vulnerabilities.p2-cvss` | Manager | Bulgu önceliği eşikleri |
| `manager.base-url`, `manager.api-key` | Agent | Manager adresi ve Agent'ın anahtarı (sunucudaki override dosyasında) |
| `agent.log-file-path` | Agent | İzlenen access log'ları (virgülle birden çok site) |
| `agent.log-parsers` | Agent | Access log parser'ları, sırayla denenir (`nginx-access-body,nginx-access`) |
| `agent.rules-dir` | Agent | Manager'dan gelen kuralların yazıldığı klasör |
| `agent.never-block` | Agent | Agent'ın asla engellemeyeceği IP'ler (son emniyet) |
| `agent.mask-keys` | Agent | Olaylarda değeri maskelenen anahtarlar (password, token, card…) |
| `agent.inventory.web-roots` | Agent | WordPress/lockfile envanteri için taranacak web kökleri |
| `agent.login-protection.*` | Agent | Giriş koruması (aşağıda); varsayılan kapalı |

Gizli değerler (JWT anahtarı, API key, DB parolası, admin parolası) repoya yazılmaz; sunucudaki override dosyasında ya da ortam değişkeninde tutulur.

## Sunucuya kurulum (Agent)

Agent'ın engelleme yapabilmesi için ufw olan bir Linux sunucuda çalışması gerekir.

1. Jar'ı üretin (`cd engine && ./mvnw install`, sonra `cd agent && ./mvnw package -DskipTests`) ve sunucuda `/opt/sentinel/agent.jar` olarak kopyalayın.
2. Aynı klasöre, jar'daki ayarları ezen bir `application.properties` koyun (`manager.base-url`, `manager.api-key`, `agent.log-file-path`, `agent.rules-dir=/opt/sentinel/rules` vb.). Kurallar ilk heartbeat'te Manager'dan gelir.
3. Agent'ı root olarak bir `systemd` servisi şeklinde çalıştırın (`SuccessExitStatus=143`). Root olmayan kullanıcıyla çalışacaksa yalnız ufw ve ss için sudo izni verin.
4. Manager NAT arkasındaki bir bilgisayardaysa ters SSH tüneli açın (`ssh -N -R 8443:localhost:8443 …`). Manager sertifikası `CN=localhost` olduğu için `manager.base-url` `https://localhost:8443` kalmalıdır.
5. POST gövdesini de taramak için nginx'te `sentinel_body` log biçimini tanımlayın (biçim `rules/parsers/nginx-access-body.yaml` dosyasının başında).

### Giriş koruması (isteğe bağlı)

Panelde *Login Protection* sayfasından site, kullanıcı ve sabit IP eklenir; Agent ayarı sıradaki heartbeat'te nginx'e yazar. Agent önce `nginx -t` çalıştırır; test geçmezse eski dosyaları geri koyar ve reload etmez. Sitenin kendi `location`/PHP ayarına dokunmaz: http seviyesinde `geo` + `map` ile korunan yolu belirler, server seviyesinde `auth_basic $değişken` kullanır. Korunan yola düz HTTP ile gelen istek parola sorulmadan HTTPS'e yönlendirilir.

```properties
# aaPanel örneği (Ubuntu nginx için yollar /etc/nginx/... ve grup www-data)
agent.login-protection.enabled=true
agent.login-protection.http-conf=/www/server/panel/vhost/nginx/0_sentinel_login.conf
agent.login-protection.server-conf=/www/server/panel/vhost/nginx/extension/{site}/sentinel-login.conf
agent.login-protection.dir=/www/server/pass/sentinel
agent.login-protection.nginx=/www/server/nginx/sbin/nginx
agent.login-protection.vhost-file=/www/server/panel/vhost/nginx/{site}.conf
agent.login-protection.log-file=/www/wwwlogs/{site}.log
agent.login-protection.htpasswd-group=www
```

- `server-conf` dosyası sitenin server bloğuna include edilmelidir. aaPanel her sitede `extension/<site>/*.conf` klasörünü zaten include ettiği için ek ayar gerekmez; başka kurulumda vhost'a bir kez `include <yol>;` eklenir. Satır yoksa panel `NO INCLUDE` gösterir.
- Parolalar Manager'da yalnız SHA-512 crypt (`$6$`) olarak tutulur; htpasswd dosyası `0640 root:<htpasswd-group>`.
- Yalnız HTTPS sitelerde ve paneline yalnız yöneticinin girdiği sitelerde kullanın (müşteri girişi olan sitelerde ortak parola uygun değil).

### Siteye özel ML modeli (isteğe bağlı)

Model, sitenin kendi normal trafiğiyle Python'da eğitilir ve ONNX olarak `rules/models/` altına konur; Manager modeli çalıştırmadan doğrular (boyut, SHA-256, feature sürümü) ve Agent'lara dağıtır. Eğitim ve ölçüm adımları `ml/README.md` dosyasında. Site profili gerçek ziyaretçi isteklerinden üretildiği için siteye özel model ve kuralı repoya girmez (`.gitignore`).

## Proje yapısı

```
engine/     Kural motoru (saf Java): YAML okuyucu, parser, detector, kova, ML skoru, envanter sürüm karşılaştırma
rules/      Tespit kuralları       parsers/, detectors/, virtual-patches/, models/, tests/
agent/      Agent (Spring Boot)    watcher/, client/, service/IpService/, inventory/, loginprotection/, replay/
manager/    Manager (Spring Boot)  controller/, service/, security/, model/
frontend/   Panel (React + TS)     pages/, api/, components/, hooks/
ml/         Model eğitimi ve ölçümü (Python)
docs/       Lab ve ML raporları
eval/       SQLi değerlendirme seti ve aracı
```

## Bilinen kısıtlar

- Yalnız log'a yazılanı görür: multipart (dosya yükleme) gövdesi ve istek başlıkları taranmaz.
- Sayaçlar bellekte: Manager yeniden başlayınca eşik sayımları sıfırlanır (kararlar ve olaylar DB'de kalır).
- ML modeli sitenin kendi trafiğiyle eğitilmelidir; başka bir sitenin modeli yüksek yanlış alarm verir. `anomaly-http` canlıda henüz `simulate` modunda.
- Giriş korumasında doğru giriş tespiti, nginx'in yolu çözme kuralını Agent'ta yeniden uygular; şüpheli yollarda (nokta parçası, `#`, kontrol karakteri) güven verilmez.
- Agent yalnız Ubuntu + ufw destekler.

**V2'ye kalanlar:** nginx'in parola kararını log'a yazdırıp kısmi güveni yalnız oradan türetmek, Replay'de kısmi güven, CAPTCHA, ML'de görülmemiş 3-gram sayısı sinyali ve denetimli model, bildirimler, metrikler, Agent'ın kendini güncellemesi.
