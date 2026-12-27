# Obsidian Sentinel — Lab ve Ölçüm Raporu

Başlangıç 22 Aralık 2026, son güncelleme 27 Aralık 2026 · Ahmet Can

## Özet

Madde 17.7, envanter → zafiyet eşleştirme → sanal yama zincirini gerçek bir sunucuda (VDS) ölçer. 19–22 Aralık 2026 arasında üç faz da tamamlandı: gerçek bir CVE’de bulgu, sanal yama, saldırı tespiti, ban ve güncelleme sonrası emeklilik uçtan uca ölçüldü. Lab sitesi sunum için yerinde bırakıldı (E kapanış adımı bekliyor).

- **Faz 1 (envanter ve eşleştirme):** Gerçek Ubuntu 22.04 envanteri (1651 öğe) 1761 OSV açığıyla eşleşti, 1815 bulgu üretildi. İlk gerçek veride Manager’ın belleği doldu; hata bulundu ve düzeltildi.
- **Faz 2 (POST gövdesi loglama):** İki sitede gövde loglaması açıldı. Kurulumda iki ciddi hata çıktı (Agent \~8 dk kör kaldı; URL SQLi tespiti kapandı); ikisi de düzeltildi ve regresyon testiyle korundu. Telefon testinde istekten engele \~5 sn.
- **Faz 3 hazırlık:** `lab.mtmadana.com` kuruldu, Basic Auth ile kapatıldı; Agent üç log dosyasını izliyor. Açıklı eklenti olarak **Ultimate Member 2.8.2 (CVE-2024-1071)** seçildi; açıklı ORDER BY satırının lab’da gerçekten çalıştığı doğrulandı (baseline ≈0,92 sn).
- **Faz 3 (sanal yama, uçtan uca):** Wordfence akışıyla UM 2.8.2 için P1 bulgusu (CVE-2024-1071) çıktı; sanal yama talep → taslak → test kapısı (20/20) → onay zinciriyle **P1 bildiriminden 4818 sn sonra** Agent’ta etkindi (sistem payı 17 sn). Telefondan testte yanlış alarm 0/10, yakalama 6/6, tespit <1 sn, **istekten ufw ban’ına ≈8 sn**. Eklenti 2.8.3’e güncellenince bulgu FIXED oldu ve yama **4 dk 6 sn** sonra kendiliğinden kaldırıldı. Sınır: log tabanlı yama ilk isteği durduramaz.
- **Ertelenen:** Eşleştirme doğruluğu (kesinlik/duyarlılık) ölçümü; VDS sürekli güncel olduğu için anlamlı örneklem yok, güncellenmemiş bir Ubuntu 22.04 gerekiyor.

Kod değişiklikleri commit’lendi: `5da84c6`, `a935c26`, `4b87127`, `43a8745`, `570e69e`, `8e799d7`.

## Test ortamı

Testler, gerçek iki siteyi (`mtmadana.com`, `api.mtmadana.com`) barındıran tek bir VDS’te ve Mac’teki Manager’la yapıldı. Manager Agent’a bağlanmaz; Agent ters SSH tüneli üzerinden Manager’a gelir.

| Bileşen | Ayrıntı |
| --- | --- |
| VDS | Ubuntu 22.04.5 LTS (jammy), amd64, \~2 GB RAM, aaPanel, ufw (gelen varsayılan: deny) |
| Web sunucusu | aaPanel nginx 1.24 (`/www/server/nginx`); `/etc/nginx` 1.18 Ubuntu’nun, aktif değil |
| Siteler | `mtmadana.com` → Next.js (127.0.0.1:3000), `api` → Node (127.0.0.1:3001), ikisi `proxy_pass`; `lab.mtmadana.com` → PHP 8.3 |
| Veritabanı | aaPanel MariaDB 10.11; 3306 dışarıdan kapalı (doğrulandı) |
| Agent | Java, systemd `sentinel-agent` (root), `SuccessExitStatus=143` + `enable`; üç nginx logu izliyor |
| Manager | Mac’te Spring Boot (HTTPS 8443), MySQL `manager`; VDS’e `ssh -R 8443` ters tüneli |
| DNS | hosting.com.tr (ns p3/p4); A kayıtları doğrudan VDS’e, proxy yok (nginx gerçek istemci IP’sini görür) |
| Saldırı testleri | Telefon (mobil veri) ya da VDS loopback (`127.0.0.1`, allowlist’te); Mac’ten yapılmaz (Mac IP’si banlanırsa tünel kopar) |

## Faz 1: Gerçek envanter ve zafiyet eşleştirme

Gerçek VDS envanteri uçtan uca eşleşti: 1651 öğe → 1761 OSV açığı → 1815 bulgu. İndirme \~7 dakika sürdü (8 paralel bağlantı), Manager belleği 80 MB’ın altında kaldı.

| Ölçü | Değer |
| --- | --- |
| Envanter | 1651 öğe: 972 dpkg paketi + 679 npm (`package-lock.json`, `web-roots=/www/wwwroot`) |
| İndirilen açık | 1761 (OSV) |
| Bulgu | 1815; düzeltmesi yayımlanmış 206, internete açık serviste 73 |
| Öncelik | P1 0 · P2 709 · P3 1106 (P1 yok → bildirim yok, tutarlı) |
| En çok bulgu | `linux` 1134 (134 düzeltmeli), `qemu` 92, `mariadb-10.6` 54 |

### Hata: Manager’ın belleği doldu

- **Belirti:** İlk gerçek envanterden sonra Manager yanıt vermedi; old gen %99,95 dolu, 246 full GC, 18 dakikanın 310 saniyesi GC’de.
- **Kök sebep:** `OsvSource.detailCache`, her OSV açığının JSON’unu tam tutuyordu. Ubuntu `linux` paketi için OSV 1000’den fazla açık döndürüyor; tek bir `UBUNTU-CVE` JSON’u \~700 KB. 1000 × 700 KB metin, JsonNode ağacında birkaç katına çıktı; heap 2 GB.
- **Neden testlerde görünmedi:** Lab testleri 10–20 paketle yapılmıştı.
- **Düzeltme (`5da84c6`):** Önbellekte yalnız paket başına “fixed” sürümleri tutuluyor; entity indirme anında oluşturuluyor. Aynı 700 KB’lık açıktan geriye neredeyse hiçbir şey kalmıyor. Test: `osvCacheKeepsOnlyFixedVersions`.
- **Önerilmeyen alternatifler:** `-Xmx` artırmak (sorunu erteler), `linux*` paketlerini hariç tutmak (en çok açığı olan paketi görmez).

### Doğruluk ölçümü denendi, ertelendi

VDS bu ölçüm için uygun çıkmadı: `unattended-upgrades` güvenlik güncellemelerini her sabah kuruyor.

| Kaynak | Bekleyen güvenlik güncellemesi |
| --- | --- |
| `apt-get -s dist-upgrade` (`-security`) | 0 (30 güncelleme var, hepsi `-updates`/nodesource) |
| `pro security-status` | Standart 0; esm-apps 1 (`python3-pip`, Pro bağlı değil) |
| Sentinel (düzeltmeli Ubuntu bulgusu) | Yalnız `linux` 5.15.0-176 |

- **Doğru tespit:** Kernel 5.15.0-208 kurulu ama sunucu yeniden başlatılmadığı için 176 çalışıyor (`reboot-required`). apt bunu güncelleme olarak göstermiyor; Sentinel gerçek riski gösteriyor. Kurulu 208’in düzeltmeli açığı 0.
- **Kaçırılan:** `python3-pip` ESM düzeltmesi (OSV Ubuntu verisinde `+esm` düzeltmeleri yok).
- **Yanlış alarm:** 0.
- **Karar (kullanıcı):** Örneklem 1–2 öğe; ≥ %95 kesinlik iddiası buradan kanıtlanamaz. Ölçüm, bilerek güncellenmemiş bir Ubuntu 22.04’te yapılacak. Mac’te depolama yetmediği için ertelendi (eski lab VM’i silinmişti). VDS’te paket eski sürüme düşürmek canlı site riski yüzünden seçilmedi.
- **Fikir (V1 sonrası):** Agent çalışan kernel’i (`uname -r`) ve `reboot-required` durumunu bildirsin; yeniden başlatma sonrası eski kernel paketleri yanlış alarm üretmesin.

## API key sızıntısı ve agent iptali

Repo’da açık duran Agent API key’i yenilendi ve eski agent iptal edildi; eski key artık 401 alıyor.

- **Bulgu:** Agent’ın API key’i `agent/src/main/resources/application.properties` içinde, `c28f96a` commit’inden (27 Eylül 2026) beri push’lu repoda duruyordu. Key’i bilen biri Manager’a Agent gibi sahte olay gönderip ban kararı ürettirebilirdi; Manager’ın yalnız tünel üzerinden localhost’ta erişilebilir olması riski küçülttü.
- **Seçenekler:** (1) key’i yenile + repo değerini boşalt, (2) yalnız değeri boşalt, (3) geçmişi de temizle (`git filter-repo`). **Seçilen: 1.** Eski key geçersiz olunca geçmişteki kopyası işe yaramaz; force push gereksiz.
- **Eksik özellik:** Panelde agent silme yoktu; key yenileme yeni bir agent kaydı (`MTM-AGENT`) açtı, aynı sunucunun bulguları iki agent altında çift sayıldı (1815 → 3631).
- **Karar: iptal (revoke), tamamen silme değil.** Silme, Ağustos’tan beri biriken saldırı geçmişini (35 event, 5 alert, 6 komut) yok ederdi; bir güvenlik ürününde denetim izi korunmalı.
- **Uygulama (`4b87127`):** `DELETE /api/agents/{id}` + panelde “Revoke”; `agents.revoked_at`. İptal edilen key 401 alır; agent liste, sayım, komut ve karar hedeflerinden çıkar; bulgu ve envanter silinir (yeniden üretilebilir durum); events/alerts/commands kalır; hostname’e `(revoked #id)` eki (aynı adla yeniden kayıt için). Test: `AgentRevokeTest` (5).
- **Doğrulama:** Panelden `test-1` iptal edildi → 1815 bulgu ve 2 snapshot silindi, geçmiş kaldı; eski key ile heartbeat **401**, yeni key **200**.

## Faz 2: POST gövdesi loglama

İki sitede POST gövdesi nginx loguna yazılıyor ve URL’deki SQLi tespiti bu biçimde de çalışıyor; telefon testinde istekten ufw engeline \~5 saniye geçti.

- **Neden gerekli:** Sanal yamalar form içindeki saldırıları hedefliyor; nginx’in varsayılan access log’u gövdeyi yazmıyor.
- **Karar (kullanıcı): iki site, gövdenin tamamı.** Seçenekler: hassas yollar hariç, yalnız api, lab alt alanını beklemek. Bilinen bedel: giriş formlarındaki parolalar log dosyasına ham yazılıyor (dosya izni 700, yalnız `www`/root okur). Agent Manager’a gönderirken maskeliyor (`SensitiveDataMasker`).
- **Yapılandırma:** `/www/server/panel/vhost/nginx/0_sentinel_log.conf` (`map` + `log_format sentinel_body escape=json`), vhost’larda `access_log … sentinel_body;`. İki site de `proxy_pass` olduğu için `$request_body` doluyor. Multipart gövdeler `-` yazılıyor.
- **Tuzak:** İlk `nginx -t` ve reload, Ubuntu’nun aktif olmayan nginx’ine (1.18) gitti. Siteleri aaPanel nginx’i (1.24) sunuyor: `/www/server/nginx/sbin/nginx -t -c /www/server/nginx/conf/nginx.conf && /etc/init.d/nginx reload`.

### Hata 1: Agent \~8 dakika kör kaldı

- **Kök sebep:** `escape=json` boş `$remote_user`’ı `-` yerine boş yazdı (`IP -  [tarih]`). Parser `user` alanında en az bir karakter bekliyordu; hiçbir parser satırı tanımadı. Agent eşleşmeyen satırları sessizce atlıyordu.
- **Düzeltme:** nginx’te `map $remote_user $sentinel_user { "" "-"; … }`; repo’da parser `user` alanı boş olabilir (`\S*`), gerçek nginx 1.24 satırlarıyla test örnekleri (`43a8745`).

### Hata 2: URL’deki SQLi tespiti kapandı

- **Kök sebep:** `LogEngine` satırı ilk eşleşen parser’la ayrıştırıyor (artık `nginx-access-body`), `CompiledDetector.appliesTo` ise parser adını birebir karşılaştırıyor. `sqli-strong` ve `sqli-comment` yalnız `[nginx-access]`’e bağlıydı.
- **Neden testler yakalamadı:** Kural testleri detector’ın kendi parser listesini kullanıyor; `nginx-access` regex’i satır sonunu sabitlemediği için gövdeli satırı da kabul ediyordu.
- **Düzeltme (`570e69e`):** İki detector `[nginx-access-body, nginx-access]`. `RulesDirectoryTest`’e Agent’ın gerçek parser sırasıyla iki regresyon testi; eski ayarla düştükleri doğrulandı. Kurallar heartbeat ile dağıtıldı (sürüm `e0339ff9`).

### Telefon testi (mobil veri)

| Adım | Zaman (UTC) | Sonuç |
| --- | --- | --- |
| İstek → event #336 | 17:15:45 | `sqli-strong`, alan `url`, parser `nginx-access-body` |
| Karar #6 | 17:15:45 | BAN, GLOBAL, 5 dk |
| Agent kararı çekti | 17:15:49 | decision stream |
| ufw engeli | 17:15:50 | 3 açık bağlantı kesildi |
| `IP_BLOCKED` event’i #337 | 17:15:50 | eşiğe girmedi |

Test adresi: `https://mtmadana.com/?id=1%20UNION%20SELECT%201`. Hiçbir detector gövdeye bakmıyor; gövde Faz 3’teki sanal yamalar için loglanıyor.

## Faz 3 hazırlığı: lab sitesi

`lab.mtmadana.com` aynı VDS’te ayrı bir site olarak kuruldu, Basic Auth ile dışarıya kapatıldı ve Agent tarafından izleniyor. Açıklı WordPress henüz kurulmadı.

- **Yer kararı (kullanıcı):** Aynı VDS, ayrı alt alan adı. Lab sitesi gerçek sitelerle aynı sunucuda ve aynı `www` kullanıcısıyla çalışıyor. Önlemler: Basic Auth, site başına `open_basedir` (`/www/wwwroot/lab.mtmadana.com/:/tmp/`, `.user.ini` değiştirilemez), etkisi sınırlı bir açık türü, ölçüm bitince siteyi silmek.
- **Altyapı kontrolü:** PHP 8.3 (fpm, `mysqli`/`pdo_mysql`/`curl`/`gd`/`intl`/`xml`/`zip`), MariaDB 10.11, \~1,1 GB boş RAM, 31 GB disk; ek kurulum gerekmedi.
- **Agent çoklu log (`8e799d7`):** Agent yalnız `mtmadana.com.log`’u izliyordu; saldırıların çoğunun geldiği `api.mtmadana.com.log` izlenmiyordu. `agent.log-file-path` artık virgüllü liste alıyor (`FileLogWatchers`, test 3). `/verify` (ayrı DB ve portlar) iki dosyadan iki SQLi event’i ve iki ban üretti. VDS’te loopback testiyle iki sitenin event’i (#338 api, #339 mtmadana) doğrulandı.

### Erişim kısıtı: Basic Auth (+ loopback istisnası)

| Ölçüt | Basic Auth | IP allowlist |
| --- | --- | --- |
| Mobil IP değişimi | Sorun yok | Her değişimde güncelleme; CGNAT’ta yabancılar da girer |
| Botlar | 401 | 403 |
| POST gövdesi | Parolasız istekte nginx gövdeyi okumaz; testler parolayla yapılmalı | Listede olmayan IP’nin gövdesi görünmez |
| WordPress’in kendi iç istekleri | Başarısız (istisna gerekir) | Sunucu IP’si listedeyse çalışır |
| Kurulum | aaPanel “Erişimi Sınırla → Şifreli erişim” | vhost’a elle `allow/deny` |

**Seçilen:** Basic Auth + nginx `satisfy any; allow 127.0.0.1; allow ::1; deny all;`. Doğrulama: dışarıdan parolasız ve yanlış parolayla **401** (`setup-config.php` dahil), VDS loopback’ten **200**. Bedeller: panelden şifreli erişim değiştirilirse elle eklenen satırlar kaybolur; `/.well-known` da auth arkasında kaldığı için 60. gündeki sertifika yenilemesi başarısız olur (lab daha önce silinecek).

### Sıralama: SSL → Basic Auth → WordPress

WordPress kurulumu Basic Auth’tan sonraya alındı. Sebep: Saldırganlar sertifika şeffaflığı (CT) loglarından yeni alan adlarını öğrenip kurulumu tamamlanmamış WordPress’i `/wp-admin/setup-config.php` üzerinden ele geçiriyor (WPSetup saldırısı; Wordfence 30–60 dakikalık bir pencere raporlamış). SSL Basic Auth’tan önce, çünkü Let’s Encrypt doğrulaması auth arkasında başarısız olur.

**Gözlem:** aaPanel siteyi oluştururken sertifikayı kendisi aldı (16:28 UTC). İlk **5 dakikada 28 farklı IP** siteyi ziyaret etti (Let’s Encrypt doğrulaması, tarayıcı taklidi botlar, ClaudeBot, ForestEngine). Keşif bugün de dakikalar içinde gerçekleşiyor.

### WordPress kurulumu (21 Aralık 2026)

WordPress WP-CLI ile kuruldu; kurulum sihirbazı hiç açılmadı. aaPanel’in tek tık kurulumu seçilmedi, çünkü siteyi yeniden oluşturup Basic Auth, `sentinel_body` ve open\_basedir ayarlarını silebilir ve otomatik güncellemeleri açık getirir.

| Öğe | Değer |
| --- | --- |
| WordPress | 7.2 (en\_US) |
| Eklenti | Ultimate Member 2.8.2, aktif, otomatik güncelleme kapalı |
| UM sayfaları | Members (sayfa) + üye dizini kaydı (`um_directory`) |
| `wp-config.php` | `AUTOMATIC_UPDATER_DISABLED`, `WP_AUTO_UPDATE_CORE false`, `DISALLOW_FILE_EDIT`, `DISABLE_WP_CRON` |
| WP-CLI | `/opt/sentinel-lab/wp-cli.phar` (sha512 doğrulandı), `www` kullanıcısıyla PHP 8.3 CLI |
| Erişim | Dışarıdan parolasız istek hâlâ 401 |

`DISABLE_WP_CRON`: WordPress’in kendine attığı istekler sunucunun genel IP’sinden çıktığı için Basic Auth’a takılır; lab’da zamanlanmış görev gerekmiyor.

## Açıklı eklenti seçimi

Lab’a **Ultimate Member 2.8.2** kurulacak: kimlik doğrulamasız SQL injection (**CVE-2024-1071**, CVSS 9.8, EPSS 0,894). Seçimin ölçütleri Manager’ın P1 kuralından ve sanal yamanın gövdeyi görme koşulundan geliyor.

### Ölçütler

1. **P1 olmalı:** Manager’da P1 = (CISA KEV’de ya da EPSS ≥ 0,5) ve internete açık. Web kökündeki her eklenti açık sayılıyor; belirleyici olan KEV ya da EPSS.
2. **Saldırı POST gövdesinde olmalı,** multipart olmamalı (multipart gövdeler `-` loglanıyor; başlık, çerez ve GET sanal yamanın gövde hedefinin dışında).
3. **Kimlik doğrulamasız** sömürülebilmeli.
4. **Ücretsiz** ve eski sürümü wordpress.org’dan indirilebilir olmalı; **düzeltilmiş sürümü** de olmalı (yamayı emekli etme adımı için).
5. **PHP 8.3’te çalışmalı** (sunucudaki tek PHP sürümü).
6. **Wordfence’te kayıtlı** olmalı (OSV WordPress eklentilerini kapsamıyor).
7. **Taklit saldırı güvenli** olmalı (aynı sunucuda gerçek siteler var).

### KEV yolu neden seçilmedi

CISA KEV kataloglu 1861 kayıt içinde (21 Aralık 2026) WordPress eklentisi yalnız üç: File Manager (CVE-2020-25213), Duplicator (CVE-2020-11738), Social Warfare (CVE-2019-9978). Diğer WordPress kayıtları çekirdekte ya da cPanel/WP2 gibi ürünlerde.

- **File Manager:** saldırı dosya yükleme (multipart); gövde loglanmıyor.
- **Duplicator, Social Warfare:** saldırı GET ile; gövdede değil.
- Üçü de 2019–2020 kodu; PHP 8.3’te çalışması beklenmez.

Bu yüzden P1’e **EPSS ≥ 0,5** yolundan gidildi.

### Adaylar ve neden elendiler

EPSS değerleri FIRST API’den 21 Aralık 2026’da alındı.

| Eklenti (sürüm) | CVE | EPSS | Sonuç | Neden |
| --- | --- | --- | --- | --- |
| **Ultimate Member (2.8.2)** | CVE-2024-1071 | 0,894 | **Seçildi** | Tüm ölçütler; aşağıda |
| Really Simple Security (9.1.1.1) | CVE-2024-10924 | 0,834 | Yedek | Gövde JSON (REST) ama 2FA’nın açık olması gerekiyor; etkisi doğrudan yönetici girişi |
| GiveWP (3.14.1) | CVE-2024-5932 | 0,772 | Elendi | Gövdede PHP nesne enjeksiyonu → RCE zinciri; gerçek sömürüsü paylaşılan sunucuda tehlikeli |
| Essential Addons for Elementor (5.7.1) | CVE-2023-32243 | 0,755 | Elendi | Elementor da gerekiyor (RAM); etkisi yönetici parolasını sıfırlamak |
| Backup Migration | CVE-2023-6553 | 0,986 | Elendi | Saldırı HTTP başlığında |
| WP-Automatic | CVE-2024-27956 | 0,938 | Elendi | Ücretli eklenti |
| WordPress File Upload | CVE-2024-9047 | 0,933 | Elendi | Saldırı GET ile |
| Bricks (tema) | CVE-2024-25600 | 0,911 | Elendi | Ücretli |
| WooPayments | CVE-2023-28121 | 0,874 | Elendi | Saldırı HTTP başlığında |
| OttoKit / SureTriggers | CVE-2025-3102 | 0,767 | Elendi | Saldırı HTTP başlığında |
| LiteSpeed Cache | CVE-2024-28000 | 0,690 | Elendi | Saldırı çerezde |

### Ultimate Member 2.8.2 neden seçildi

- **P1:** EPSS 0,894 (persentil 0,997) ≥ 0,5.
- **Gövdede:** Saldırı `admin-ajax.php` üye listesi isteğindeki `sorting` parametresinde; Wordfence’e göre `Member_Directory_Meta::ajax_get_members()` içinde, `sanitize_text_field()` SQL injection’a karşı koruma sağlamıyor.
- **Erişilebilir:** wordpress.org’da `2.8.2` ve düzeltilmiş `2.8.3` indirilebilir (21 Aralık 2026’da doğrulandı); güncel sürüm 2.14.3, \~200 bin aktif kurulum, en az PHP 7.0.
- **Gerçekçi:** Metasploit modülü ve herkese açık PoC var; Wordfence etkilenen aralığı 2.1.3–2.8.2 olarak veriyor.
- **Güvenli test:** Kör/zaman tabanlı SQLi. Taklit saldırıda `SLEEP` içeren zararsız bir yük gönderilir; çalışsa bile yalnız gecikme olur, veri değişmez.
- **Gösterim değeri:** Mevcut `sqli-strong`/`sqli-comment` kuralları yalnız URL’ye bakıyor; bu saldırı gövdede geldiği için sanal yama olmadan Sentinel onu görmüyor. Yamanın katkısı doğrudan ölçülebilir: önce kaçırılır, yama açılınca yakalanır.
- **Deney koşulu:** Açık, eklentide “Enable custom table for usermeta” seçeneği açıkken ve sitede bir üye dizini sayfası varken sömürülebiliyor; ikisi de lab kurulumunda açılacak ve doğruluk listesine yazılacak.

## Faz 3: açığın çalıştığının doğrulanması ve baseline

UM 2.8.2’nin açıklı satırı lab’da gerçekten çalışıyor: kimlik doğrulamasız bir dizin isteğinin `sorting` değeri SQL’in `ORDER BY` kısmına ulaşıyor. Bunu görmek için iki ön koşul ve bir yapılandırma hatası çözüldü (2026-12-22; testleri kullanıcı VDS’te çalıştırdı).

### Ön koşullar

| Adım | Sonuç |
| --- | --- |
| usermeta tablosu | UM 2.8.2’de ayar Misc sekmesinde, varsayılan açık geldi; `wp_um_metadata` vardı ama 0 satır |
| Üye dizini isteği (loopback) | `?page_id=9` 200; nonce sayfadan kimlik doğrulamasız alınıyor; dizin hash’i `ea167` = `substr(md5(7),10,5)`; `um_get_members` + `sorting=user_login` → `success:true`; lab logunda POST gövdesi tam |
| Test üyeleri | `lab_uye1-3` (subscriber, `account_status=approved`). 0 satırla ORDER BY’daki zaman tabanlı yük hiç çalışmaz, bu yüzden gerekli |
| usermeta senkronu | WP-CLI ile açılan üyeler `wp_um_metadata`’ya yazılmadı; Misc’te ayarı kapat/kaydet/aç/kaydet senkronu tetikledi (25 satır) |

Araç notu: `wp db query` aaPanel’in MySQL soketini bulamıyor; sorgular `wp eval` + `$wpdb` ile yapıldı.

### Hata: dizin 0 üye döndürüyordu

- **Belirti:** üyeler ve metadata hazırken dizin yine 0 üye döndü. Bu durumda saldırı yükü de `ORDER BY`’a hiç ulaşmazdı, yani D2 ölçümü anlamsız olurdu.
- **Teşhis:** dizin handler’ı WP-CLI `eval-file` ile misafir kullanıcı olarak çalıştırıldı, üretilen SQL `query` filtresiyle yakalandı.
- **Kök sebep:** UM `post_data()` dizin ayarlarını `get_post_custom` ile ham okuyor. `_um_roles` değeri `a:0:{}` string olarak geliyor; `!empty` doğru dönünce rol filtresi açılıyor ama rol listesi boş. `class-member-directory-meta.php:577-584` bu durumda SQL çalıştırmadan boş yanıt veriyor.
- **Düzeltme:** `wp post meta update 7 _um_roles '["subscriber"]' --format=json`. Sonrasında SQL `... ORDER BY u.user_login ASC LIMIT 0, 12`, 3 üye.
- **Açıklı satır:** `class-member-directory-meta.php:820` `ORDER BY u.{$sortby} {$order}`; `sorting` yalnız `sanitize_text_field`’dan geçiyor (tırnak ve parantez kalıyor).

### Baseline yanıt süresi

Normal dizin isteği (loopback, `sorting=user_login`, 5 tekrar) 0,82–0,97 sn sürdü; ilk istek ısınma sayılıp 2–5. isteklerin ortalaması **≈0,92 sn**. D2’deki zaman tabanlı yük satır başına 1 sn beklettiği için 3 üyeyle yanıtın ≈3 sn uzaması beklenir; sanal yama enforce’tayken bu fark kaybolmalı.

### A3: Wordfence anahtarı

Wordfence hesabı 2026-12-21’de açıldı ama Intelligence (araştırmacı) onayı gelmediği için API anahtarı alınamadı. Anahtarsız WordPress açığı kaynağı yok (`OsvSource` WordPress ekosistemlerini atlıyor) ve sanal yama talebi `vulnerabilityId` istiyor; bu yüzden C3 ve D1–D3 durdu. Kullanıcı kararı: onayı beklerken panel sayfalarına geçmek; bir haftadan uzun sürerse `WpscanSource` (ücretsiz 25 istek/gün, envanter dışarı gider) konuşulacak. Elle CVE kaydı önerilmedi. 2026-12-22’de alınan Wordfence lisans anahtarı v3 akışında reddedildi: HTTP 401, “Invalid API key supplied”. Eklenti (Premium) lisansı ile Intelligence API anahtarı ayrı kimlik bilgileri; akış için Intelligence anahtarı gerekiyor.

Aynı gün doğru Intelligence API anahtarı alındı ve akış Mac’ten doğrudan denendi (anahtar `read -s` ile girildi, hiçbir yere yazılmadı). `WordfenceSource`’un alan adları ilk kez gerçek veriyle karşılaştırıldı; kod değişikliği gerekmedi.

| Kontrol | Sonuç |
| --- | --- |
| HTTP / boyut | 200, 177 MB, 46.871 kayıt (informational olmayan 46.750; 50.168 yazılım girdisi, 54.313 sürüm aralığı) |
| Alan adları | Kodun okuduğu tüm alanlar var; `affected_versions` dizi değil sözlük, kodun döngüsü değerleri doğru okuyor |
| Tarih biçimi | `2026-11-04 00:00:00`; `parseInstant` bu biçimi destekliyor |
| CVE-2024-1071 | plugin `ultimate-member`, etkilenen 2.1.3–2.8.2 (ikisi dahil), düzeltilmiş 2.8.3 |
| Bellek | Akış `JsonNode` ağacı olarak heap’te ≈365 MB tutuyor (1 GB heap’le sığdı); zorunlu yenilemede kısa süre ≈730 MB |

### Hata: anahtarın istek sınırı tükendi (429)

- **Belirti:** Manager anahtarla açıldıktan sonra log’da “API key limit exceeded, try again later” (HTTP 429) tekrar tekrar göründü; Wordfence bulgusu oluşmadı.
- **Kök sebep:** eşleştirme akış yoksa indirmeyi deniyordu; hata alınca envanter “eşleşti” işaretlenmediği için her turda (≈2–3 dk, OSV eşleştirmesi 140–190 sn) 177 MB’lık akış yeniden isteniyordu. Ayrıca 6 saatlik senkron günlük sınırı atlıyordu ve akış yalnız bellekte tutulduğu için her Manager yeniden başlatması yeni indirme demekti.
- **Düzeltme:** akış diske yazılıyor ve 24 saatten yeniyse ağa çıkılmıyor (senkron ve yeniden başlatma dahil). İndirme başarısız olursa bekleme süresi başlıyor (429’da Retry-After ya da 6 saat, diğer hatalarda 30 dk). Beklemede eski dosya varsa onunla devam ediliyor; hiç veri yoksa kaynak geçici olarak kapalı sayılıyor, böylece Wordfence bulguları yanlışlıkla kapanmıyor.
- **Doğrulama:** 10 birim testi; uçtan uca testte Manager sahte bir Wordfence sunucusuna yönlendirildi. 429 senaryosunda 3 senkronda yalnız 1 istek gitti; 200 senaryosunda akış bir kez indirildi, yeniden başlatmada diskten okundu (toplam 1 istek).

### C3: P1 bulgusu ve koruma süresinin başlangıcı

Manager yeni Intelligence anahtarıyla (commit `562493c` sonrası) akışı tek seferde indirdi ve ilk eşleştirmede lab’daki Ultimate Member 2.8.2 için **P1 bulgusu ve bildirim 1 saniye içinde** oluştu. Bu an, D adımlarında ölçülecek koruma süresinin başlangıcıdır.

| Ölçüm | Değer |
| --- | --- |
| Akış indirildi | 2026-12-22 12:37:31 UTC; 50.168 açık kaydı, 19.028 yazılım |
| Eşleştirme | MTM-AGENT, 1657 yazılım, 1869 eşleşme (OSV + Wordfence), 177 sn |
| Bulgu | `ultimate-member` 2.8.2, yol `/www/wwwroot/lab.mtmadana.com`, düzeltilmiş 2.8.3 |
| Açık | CVE-2024-1071 (`WF-005fa621-…`), CVSS 9.8 critical, EPSS 0,894, KEV’de değil |
| Önceliklendirme | P1 (EPSS ≥ 0,5 yolu) |
| İlk görülme → bildirim | 12:38:01 → 12:38:02 UTC (panel bildirimi) |

Wordfence lab eklentisi için 38 bulgu üretti: 1 P1, 16 P2, 21 P3. EPSS ≥ 0,5 olan tek açık CVE-2024-1071; diğerleri P1 eşiğine girmedi, yani önceliklendirme amaçlanan açığı ayırdı. WordPress 7.2 çekirdeği için bulgu çıkmadı.

### D1: sanal yama talebi, taslak ve test kapısı

CVE-2024-1071 için sanal yama `vp-cve-2024-1071` test kapısını ilk denemede geçti (20/20 örnek). Taslak, Manager’ın talep paketinden Claude Code ile yazıldı (`AI_MANUAL`; `ApiDraftProvider` kapalı).

| Adım | Zaman (UTC) | P1’den beri | Sonuç |
| --- | --- | --- | --- |
| P1 bildirimi | 12:38:02 | 0 | C3 |
| Talep (REQUESTED, id 1) | 13:46:32 | 68 dk 30 sn | Paket 5 KB; sunucu adı, IP ve yol içermiyor |
| Taslak + test kapısı (TESTED) | 13:53:28 | 75 dk 26 sn | Şema ve ReDoS tamam, 20/20, uyarı yok, replay atlandı |
| Onay → MONITOR (dağıtım) | 13:58:03 | 80 dk 1 sn | Kapı yeniden geçti; kural ve testler `rules/` altına yazıldı |
| Agent kural setini aldı | 13:58:20 | **80 dk 18 sn (4818 sn)** | “3 parser, 4 detector, 1 sanal yama”, sürüm e0339ff9 → 7806089f |
| Agent’ta kural etkin | 14:00:27 | (ilk log satırında) | “vp-cve-2024-1071 açık: ultimate-member 2.8.2 hedef aralıkta”; normal istek 200, olay yok |

**Koruma başlama süresi** (P1 bildirimi → kural Agent’ta): 4818 sn. Bunun 68,5 dakikası bildirimden talebe kadar geçen insan süresi, ≈11,5 dakikası taslak ve onay, yalnız **17 saniyesi** sistemin dağıtım payı (onay → heartbeat). Agent `appliesTo` kararını kural yüklenince değil ilk log satırını işlerken verir; bu yüzden “açık” satırı ilk istekle (14:00:27) görüldü, koruma 13:58:20’den itibaren geçerlidir.

**Kural tasarımı:** açıklı satır `ORDER BY u.{$sortby}`; meşru `sorting` değeri her zaman bir sütun adıdır. Kural, POST gövdesinde (urlDecode sonrası) `sorting` değerinde harf, rakam ve `_` dışında karakter görünce eşleşir (izin listesi). İkinci desen, değere `%26` ile gizlenmiş `&` ardından gelen fonksiyon çağrısını yakalar. `appliesTo`: wordpress-plugin `ultimate-member` 2.1.3–2.8.2; `eventType: VIRTUAL_PATCH` (genel SQLi eşiğine girmez), ilk dağıtım monitor.

**Bilerek yapılan seçimler:**

- URL ve method koşulu yok: yol %-kodlaması ile bozuk bir %-kodlaması birlikte kullanılırsa `urlDecode` metni ham bırakıyor ve URL koşulu atlatılabiliyordu. Kural zaten yalnız açıklı sürüm kurulu sunucularda çalışıyor.
- Bozuk %-kodlaması gövdeyi ham bırakırsa `%` izin listesi dışında olduğu için yine yakalanıyor.

**Test örnekleri:** 10 saldırı (URL kodlu ve ham parantez, `+` boşluk, tek tırnak, `%26` ile gizleme, bozuk %-kodlaması, tekrarlanan parametre, büyük harf; ikisi gerçek lab satırından) ve 10 normal istek (gerçek lab isteği, `display_name`, `user_registered_desc`, boş değer, aramada parantez, `post_sorting`, başka eklentinin `orderby`’ı, gövdesiz GET, multipart).

**Yanlış alarm kontrolü sınırı:** replay çalıştırılmadı (`security.replay-dir` tanımlı değil). Gerekçe: VDS’teki sitelerin trafiği düşük ve son 7 günlük lab logu yalnız bizim testlerimizi içeriyor; kontrol test örnekleriyle yapıldı.

**Bilinen sınır:** multipart gövdeler (`"-"`) ve nginx tamponunu aşan gövdeler loglanmadığı için kural bu biçimde gönderilen saldırıyı göremez; bu gövde loglamasının sınırıdır.

**Ölçüm notu:** Manager’ın `protectionDelaySeconds` alanı açığın duyurusundan (2024-02-23) sayar ve lab’da ≈2,8 yıl gösterir. Bizim ölçümümüz P1 bildiriminden kuralın Agent’ta etkin olmasına kadar geçen süredir.

### D2: gerçek saldırıda yakalama ve engelleme

Testler telefondan mobil veriyle, lab’a geçici olarak konan `d2-test.html` sayfasıyla yapıldı. Sayfa dizin sayfasından nonce’u alır, seçilen `sorting` değeriyle admin-ajax’a POST atar ve HTTP kodu, süre ve üye sayısını gösterir. Yükler yeniden kodlanmasın diye gövde elle kurulur.

**D2a, normal trafik (monitor):** dizin sayfasında gezinme, arama ve arayüzden sıralama değişikliğinin ardından 10 normal istek gönderildi (`user_login` ×6, `display_name` ×2, `user_registered_desc` ×2; 14:41:55–14:42:12 UTC). Hepsi HTTP 200 ve 3 üye döndü. **VIRTUAL\_PATCH olayı 0, karar 0**: yanlış alarm yok. Telefondan normal yanıt süresi 1197–1432 ms, ortalama **≈1,36 sn**; loopback baseline’ından (0,92 sn) farkı mobil ağ ve TLS’ten geliyor ve D2b’de karşılaştırma bu değerle yapılır.

**D2b, taklit saldırı (monitor):** 5 yük birer kez gönderildi (14:50:03–14:50:27 UTC). **Yakalama 5/5**, ban 0 (monitor beklendiği gibi yalnız kayıt tuttu), yamanın `hits` sayacı 5. Yanıt süreleri açığın gerçekten tetiklendiğini gösteriyor: satır başına SLEEP(1) içeren yüklerde 3 üye için ≈+3 sn.

| Yük | Yanıt | Baseline’a göre | Olay | Eşleşen metin |
| --- | --- | --- | --- | --- |
| 1. URL kodlu, satır başına SLEEP(1) | 4351 ms, 3 üye | +3,0 sn | #468 | `&sorting=user_login,(SELECT SLEEP(1))` |
| 2. `+` boşluklu, iç içe SELECT | 2072 ms, 3 üye | +0,7 sn (tek SLEEP) | #469 | `&sorting=user_login AND (SELECT 1 FROM (SELECT SLEEP(1))x)` |
| 3. Tek tırnak | 1332 ms, **0 üye** | SQL hatası, sorgu bozuldu | #470 | `&sorting=user_login'` |
| 4. `%26` ile gizlenmiş `&` | 4100 ms, 3 üye | +2,7 sn | #471 | `&sorting=user_login&(SELECT SLEEP(1))=1` |
| 5. Büyük harf, DESC + SLEEP(1) | 4141 ms, 3 üye | +2,8 sn | #472 | `&sorting=USER_LOGIN DESC,SLEEP(1)` |

**Tespit gecikmesi:** her olayda nginx log zamanı ile Manager kayıt zamanı aynı saniyede; tespit 1 saniyenin altında (zaman damgaları saniye çözünürlüğünde). Monitor modunun bedeli görünür: beş isteğin hepsi veritabanına ulaştı.

**D2c, engelleme (enforce):** sanal yama engelleme moduna alındı ve telefondan tek bir saldırı isteği gönderildi. **Saldırı isteğinden ufw ban’ına ≈8 saniye**; ban saldırganın ilk isteğinden sonra geldi ve P1 bulgusu (id 3654) `VIRTUALLY_PATCHED` oldu.

| An (UTC) | Olay | Önceki adımdan |
| --- | --- | --- |
| 14:54:16 | Enforce (Manager, `POST /api/virtual-patches/1/enforce`) |  |
| 14:54:20 | Agent yeni kural setini aldı (sürüm 7806089f → a1ee13ea) | 4 sn |
| 14:54:41 | Saldırı isteği (nginx log zamanı; yük 1, URL kodlu SLEEP) |  |
| 14:54:42 | Agent tespit etti; Manager olay #473 ve ban kararı #10 (`rule:vp-cve-2024-1071`, 5 dk) | ≈1 sn |
| 14:54:49 | Agent ufw ile engelledi, açık bağlantı kesildi (1) | 7 sn (decision stream, 10 sn’lik döngü) |

**D2 özeti:** yanlış alarm 0/10, yakalama 6/6 (monitor 5 + enforce 1), tespit <1 sn, ban ≈8 sn, `sentinel:` yorumlu ufw kuralı 1.

**Sınır (dürüst not):** log tabanlı sanal yama ilk isteği durduramaz; istek PHP’ye ve veritabanına ulaşır, satır loga düşünce saldırgan banlanır. Zaman tabanlı kör SQLi ile veri sızdırmak yüzlerce ya da binlerce istek ister; ilk istekten ≈8 sn sonra gelen ban bunu fiilen engeller. Tek istekte zarar veren yüklere (ör. tek sorguda veri döndüren UNION) karşı satır içi (inline) bir WAF gerekir; bu proje kapsamı dışındadır.

### D3: güncelleme ve sanal yamanın emekliye ayrılması

Ultimate Member 2.8.3’e güncellendikten **4 dk 6 sn** sonra P1 bulgusu `FIXED` oldu ve sanal yama elle müdahale olmadan `RETIRED` durumuna geçti; kural ve test dosyaları `rules/` altından silindi.

| An (UTC) | Olay | Güncellemeden beri |
| --- | --- | --- |
| 15:02:13 | WP-CLI ile `plugin update ultimate-member --version=2.8.3` başladı (eklenti active, 2.8.3) | 0 |
| 15:03:38 | Agent yeni envanteri gönderdi (snapshot 7, 1657 yazılım; Agent yeniden başlatılarak saatlik bekleme atlandı) | 1 dk 25 sn |
| 15:06:18 | Eşleştirme bitti; bulgu 3654 `FIXED` | 4 dk 5 sn |
| 15:06:19 | Yama `RETIRED` (“envanterde düzeltilmiş sürüm görüldü”), dosyalar silindi, bildirim #5 | 4 dk 6 sn |

Sürenin ≈2 dk 40 sn’si Manager’ın OSV eşleştirmesi (1657 yazılım). Envanter normalde saatte bir toplandığı için gerçek kullanımda emeklilik en fazla ≈1 saat gecikir; yama bu sürede açık kalır ve zararsızdır.

Agent kaldırmayı 15:06:38’de, Manager’dan 19 sn sonraki ilk heartbeat’te aldı: “3 parser, 4 detector (sürüm a1ee13ea → e0339ff9)”. Sanal yama sayısı 0 olduğu için özet satırında yazılmıyor; e0339ff9, sanal yama eklenmeden önceki sürümdür, yani kural seti birebir lab öncesi haline döndü.

**Gözlem:** UM 2.8.3’te Wordfence’in 37 bulgusu açık kaldı (16 P2, 21 P3). 2.8.3 yalnız CVE-2024-1071’i düzeltiyor; diğer açıklar daha yeni sürümlerde kapatılmış. Sistem yalnız düzeltilen açığın bulgusunu kapattı.

## Gerçek trafikten gözlemler

Agent api logunu izlemeye başladıktan 12 dakika sonra ilk gerçek saldırganı banladı. Siteler Ağustos’tan beri sürekli taranıyor.

| Gözlem | Değer |
| --- | --- |
| Tarama istekleri (23 Ağu – 20 Ara 2026) | \~25 bin istek, \~1000 farklı IP (iki site) |
| `mtmadana.com` en sık yollar | `wp-admin` 4505 · `/.env` 2027 · `wp-includes` 1369 · `wlwmanifest.xml` 1277 · `xmlrpc.php` 255 |
| `api.mtmadana.com` en sık yollar | `/.env` 16594 · `wp-content` 1283 · `.git/` 667 · `php-cgi` 74 |
| İlk gerçek ban | Karar #7, 20 Ara 20:44 UTC, `sqli-strong`, GLOBAL 5 dk |
| Tarama dalgası | 21 Ara 12:31 UTC, tek IP, api’ye 902 istek (`/(X(A))/…%23…`, `sqli-comment`) |
| Lab sitesi keşfi | Sertifikadan sonraki ilk 5 dakikada 28 IP |

- **Taramalar engellenmiyor:** Bugünkü kurallar yalnız SQLi’ye bakıyor; `wp-login.php`, `/.env`, `.git/` gibi istekler 404 alıp geçiyor ve event üretmiyor. Siteler WordPress değil; bu istekler otomatik tarayıcılardan geliyor.
- **Kuyruk ve hız sınırı:** Manager kapalıyken Agent 37 kaydı H2 kuyruğunda biriktirdi. Manager açılınca ilk denemede 24/37 gönderildi, kalanı rate limit (429) yüzünden 30 sn sonra gönderildi; kayıp yok.
- **Bilinen sınır:** 902 isteklik dalga Manager kapalıyken geldi; 103 event kuyruktan ulaştı ama **ban oluşmadı**. Kuyruktan gelen event’ler tasarım gereği eşiğe girmiyor (mimari değişmez 3, feedback loop’u önlemek için). Bedeli: Manager kapalıyken gelen saldırgan sonradan banlanmıyor.

## Panel sayfaları (Madde 17 ve 4.5)

Lab boyunca Madde 17’nin bütün işlemleri script’lerle yapıldı, çünkü panelde karşılıkları yoktu. 2026-12-22’de dört yeni sayfa eklendi; lab’daki adımların hepsi artık panelden yapılabiliyor ve ölçümler panelde görünüyor.

| Sayfa | Ne gösterir | Ne yapılır |
| --- | --- | --- |
| Software (`/software`) | Agent başına envanter: OS, yazılım sayısı, internete açık paketler, son envanter zamanı, önceki envantere göre eklenen/kaldırılan/sürümü değişen yazılımlar | Ekosistem, ad/yol ve “yalnız açık” filtresi; agent’ın zafiyetlerine geçiş |
| Vulnerabilities (`/vulnerabilities`) | Önceliğe göre açık bulgu sayıları, sanal yamalı/kabul edilen/düzeltilmiş sayıları, son senkron ve kaynak durumu (OSV, Wordfence); bulgu detayı (CVSS, EPSS, KEV, öncelik nedeni, referanslar) | Durum sekmeleri ve filtreler, önerilen güncelleme komutunu kopyalama, riski kabul etme/geri alma, sanal yama talebi açma, elle senkron, CSV |
| Virtual Patches (`/virtual-patches`) | Yama listesi, durum, hits, zaman çizelgesi (her adımın bir öncekine göre süresi), talep → koruma ve duyuru → koruma süreleri, test kapısı raporu | Talep paketini görme/kopyalama, kural ve testleri yapıştırıp test kapısına gönderme, onay (monitor), engelleme, emeklilik, ret |
| Rules (`/rules`) | Kural sürümü, senkron agent sayısı, son yükleme hatası, detector’lar (koşullar, desenler, eylem, `appliesTo`) ve parser’lar | Kural klasörünü diskten yeniden yükleme |

Ayrıca Agents listesine kural senkron sütunu (“in sync” / “outdated”) eklendi; Events filtresindeki olay türleri artık sabit liste yerine kural setinden de geliyor, böylece `VIRTUAL_PATCH` olayları filtrelenebiliyor.

**Tasarım notları:**

- Kullanıcı rolü JWT’de taşınmadığı için onay, engelleme, ret ve emeklilik düğmeleri herkese görünür; yetkisi olmayan kullanıcıda Manager’ın hata mesajı gösterilir.
- Bulgu referansları dış kaynaklardan gelir; yalnız `http`/`https` adresler bağlantı olarak gösterilir. Otomatik güvenlik incelemesi, `javascript:` ile başlayan bir referansın panelde kod çalıştırabileceğini buldu ve bu kapatıldı.
- CSV, düz bağlantı `Authorization` başlığı taşımadığı için JWT ile indirilip tarayıcıya kaydettirilir.

**Doğrulama:** TypeScript derlemesi, oxlint (yeni uyarı yok) ve production build temiz. Zafiyetler, Sanal yamalar ve Rules sayfaları tarayıcıda gerçek verilerle kontrol edildi (örnek: `sqli-comment` için “block · 3 in 1m”).

## Karar gecikmesinin düşürülmesi: long-polling (Madde 16.5)

Lab’da istekten ban’a geçen ≈8 saniyenin 7’si Agent’ın kararları 10 saniyede bir çekmesinden geliyordu; TÜBİTAK sözü < 3 sn. Decision stream long-polling’e çevrildi ve uçtan uca testte **log satırından Agent’ın kararı almasına kadar 0,4–1 sn** ölçüldü.

**Nasıl çalışıyor:** Agent `?after=N&wait=25` ile sorar. Yeni karar yoksa Manager isteği en fazla 25 sn bekletir; o Agent’a uyan bir karar commit edilince yanıtı hemen döner, Agent da hemen yeniden sorar. Bağlantıyı yine Agent başlattığı için “Manager Agent’a bağlanmaz” mimari kuralı korunuyor; NAT arkasındaki sunuculara port açmak gerekmiyor. `wait` göndermeyen eski Agent sürümleri eskisi gibi hemen yanıt alır.

**Bilerek çözülen üç tuzak:**

- Agent’taki Spring zamanlayıcısı tek iş parçacıklı; 25 sn bekleyen istek heartbeat’i de bekletirdi. Long-poll ayrı bir iş parçacığına taşındı.
- Asenkron yanıtta Manager’ın rate limit ve API key interceptor’ları ikinci kez çalışıyordu (fazladan jeton ve DB sorgusu); asenkron dönüşte atlanıyor.
- “Değişiklik yok” kontrolü ile beklemeye geçiş arasında commit edilen karar kaçabilirdi; sıra “önce bekleyenlere kaydol, sonra veritabanına bak” yapıldı.

| Ölçüm (Mac, manager\_e2e + test Agent’ı) | Sonuç |
| --- | --- |
| `wait` olmadan istek (eski Agent uyumu) | HTTP 200, 95 ms |
| `wait=3`, değişiklik yokken | ≈3,9 sn sonra boş yanıt |
| Log satırı → Agent kararı aldı (3 deneme) | 419 / 987 / 982 ms; ufw komutu aynı saniyede |
| 30 sn boşta | 429 ve bağlantı hatası 0 |

Testte Mac’te ufw bulunmadığı için yalnız test Agent’ına çağrıları kaydeden sahte bir `sudo` verildi. Gerçek ölçüm, yeni Agent sürümü VDS’e yüklendikten sonra lab’daki engelleme testi (D2c) tekrarlanarak yapılacak; önceki değer ≈8 sn.

### VDS ölçümü: D2c tekrarı (2026-12-24)

Gerçek VDS’te istekten ufw ban’ına kadar geçen süre **≈8 sn’den ≈1 sn’ye** düştü; <3 sn hedefi tuttu. Mac’te Manager `d06ff4d` koduyla, VDS’te Agent aynı koddan alınan jar’la (`wait=25`) çalıştı.

| Adım (UTC, 2026-12-24) | Zaman |
| --- | --- |
| Telefondan (mobil veri) tek istek, nginx log satırı | 07:08:33 |
| Agent tespit (`sqli-strong`, `UNION SELECT`) | 07:08:33 |
| Event Manager’a iletildi; Manager ban kararı #11 (1 olay, 5 dk) | 07:08:34 |
| Agent kararı aldı, ufw ile engelledi, açık bağlantı kesildi (2) | 07:08:34 |

| Ölçüm | Önce (D2c, 2026-12-22, 10 sn polling) | Sonra (long-polling) |
| --- | --- | --- |
| İstek → ufw ban | ≈8 sn (14:54:41 → 14:54:49) | ≈1 sn (07:08:33 → 07:08:34) |

**Yük farkı:** CVE-2024-1071 sanal yaması D3’te emekli olduğu için tekrar, ilk istekte ban veren genel `sqli-strong` kuralıyla yapıldı (Basic Auth 401 döndü, satır yine loglandı). Tespitten sonraki zincir (Manager kararı → decision stream → Agent → ufw) aynı; 16.5’in değiştirdiği kısım bu zincir. Log zamanları saniye çözünürlüğünde olduğundan ≈1 sn gerçekte 0–2 sn aralığıdır.

## Agent bellek kullanımı (Madde 16.6)

Agent kararlı durumda ≈250–270 MiB kullanıyor (ayarsız ≈282 MiB). Bu değer yeterli kabul edildi ve madde kapandı. JVM ayarları ve Tomcat’in kapatılması belleği yalnız biraz düşürdü. Kesin kazanç, açık portun kapanması ve thread sayısının 44’ten 31’e inmesi. Ölçümler 2026-12-24’te VDS’te alındı.

| Ölçüm | Ayarsız (`java -jar`) | Deneme 1: `-Xmx128m` + SerialGC (\~30 dk) | Deneme 2: + Tomcat kapalı (\~10 dk) | Deneme 2 (\~1 saat, bir saldırıdan sonra) |
| --- | --- | --- | --- | --- |
| cgroup MemoryCurrent | ≈282 MiB | ≈251 MiB | ≈223 MiB | ≈262 MiB |
| RSS | ≈297 MB | ≈277 MB | ≈239 MB | ≈279 MB |
| cgroup anon | — | ≈248 MiB | ≈210 MiB | ≈248 MiB |
| Heap committed / dolu | — | ≈69 / 39 MB | ≈62 / 27 MB | ≈62 / 40 MB |
| Metaspace committed | — | ≈90 MB | ≈84 MB | ≈88 MB |
| Code cache | — | ≈20 MB | ≈15 MB | ≈21 MB |
| Thread | — | 44 | 33 | 31 |
| Dinlenen port | 8091 | 8091 | yok | yok |

- **Deneme 1:** systemd drop-in (`sentinel-agent.service.d/jvm.conf`) ile `-Xms32m -Xmx128m -XX:+UseSerialGC`, metaspace üst sınırı 128 MB, code cache 48 MB, `-Xss512k`. Kullanıcı kararı: heap 128–256 MB aralığında kalır, daha düşüğü Agent’ı yük altında boğabilir.
- **Deneme 2:** Agent’ın hiç HTTP uç noktası olmadığı halde web bağımlılığı yüzünden 8091’de Tomcat çalışıyordu. `web-application-type=none` ile kapatıldı, `keep-alive` ile JVM ayakta tutuldu, `MALLOC_ARENA_MAX=2` ile malloc arenaları sınırlandı. Ayar Agent’ın `application.properties` dosyasına da kalıcı olarak yazıldı.
- **Ölçüm dersi:** 10. dakikadaki ölçüm ısınmamış JVM’i gösteriyordu. Sonradan JIT derlemesi ve ilk kez çalışan kod yolları (saldırı, ban, ufw) belleği ≈40 MiB artırdı. Karşılaştırmalar aynı protokolle yapılmalı: yeniden başlatma, 60 dk bekleme, bir saldırı, sonra ölçüm.
- **Saldırı→ban süresi** iki denemede de ≈1 sn kaldı; Tomcat’i kapatmak zinciri bozmadı.
- **Ertelenenler:** Native belleğin dökümü (NMT), H2 kuyruğunda JPA yerine JDBC (metaspace’in büyük kısmı Hibernate ve Spring Data sınıfları olarak tahmin ediliyor) ve GraalVM native image. CrowdSec + bouncer ≈166 MB ile fark ≈90 MiB.

## SQLi bağımsız değerlendirme seti (Madde 16.3)

Mevcut SQLi kuralları, kurallar yazılırken görülmemiş açık verilerde tek istekte SQLi’nin %32’sini yakalıyor. Normal trafikte hiç yanlış alarm vermiyor. Ölçüm 2026-12-24’te, repodaki `eval/` aracıyla yapıldı. Araç, Agent’ın motorunu ve kurallarını aynen kullanıyor.

| Veri | Lisans | Kullanım |
| --- | --- | --- |
| HttpParamsDataset | MIT | 10.852 SQLi (sqlmap), 19.304 normal değer, 911 başka saldırı |
| CSIC 2010 normalTrafficTest | MIT (4TU paketi) | Gerçekçi normal istek yolları |
| CSIC 2010 anomalousTrafficTest | MIT (4TU paketi) | Türü etiketsiz saldırılar, yalnız bilgi için |

Set sabit tohumla %30 dev ve %70 test olarak bölündü. Kural düzeltmeleri (16.1) yalnız dev bölümüne bakılarak yapılacak; test bölümü en sonda bir kez ölçülecek. CSIC’in eğitim dosyası Madde 11’deki ML eğitimine ayrıldı.

| Bölüm ve mod | TP | FP | FN | Precision | Recall | F1 |
| --- | --- | --- | --- | --- | --- | --- |
| Dev, anında (tek istekte ban: sqli-strong) | 1.054 | 0 | 2.202 | 1,000 | 0,324 | 0,489 |
| Dev, eşikli (sqli-comment dahil) | 2.202 | 0 | 1.054 | 1,000 | 0,676 | 0,807 |
| Task 2 seti, eşikli | 21 | 5 | 9 | 0,81 | 0,70 | 0,75 |

- Task 2 satırı, Task 2’de ayrı bir araçla bulunan sonuçla birebir aynı; araç tutarlı.
- Tek istekte kaçan SQLi’lerin %62’si UNION’sız SELECT veya CASE WHEN içeriyor. %44’ü tırnaksız tautology (`and 4595=4595`), %37’si fonksiyon imzası (`elt(`, `chr(`, `cast(`), %24’ü zaman tabanlı fonksiyon (`pg_sleep`, `benchmark`). Bir örnek birden fazla gruba girebilir.
- Sınırlar: SQLi örneklerinin hepsi sqlmap üretimi. Normal trafik tek bir uygulamadan geliyor, bu yüzden yanlış alarm ölçümü zayıf. Task 2’nin elle yazılmış zor örneklerinde eşikli modda 30 normal istekten 5’i alarm veriyor.

## SQLi kural düzeltmeleri (Madde 16.1 ve 16.2)

Yeni kurallar, kilitli test bölümünde tek istekte yakalanan SQLi oranını %34’ten %88’e çıkardı (F1 0,512 → 0,934). Normal trafikte yanlış alarm yine sıfır. Test bölümü 2026-12-24’te, kurallar son haline geldikten sonra bir kez ölçüldü.

| Ölçüm | Başlangıç | 16.1 sonrası |
| --- | --- | --- |
| Test, anında (tek istekte ban): P / R / F1 | 1,000 / 0,344 / 0,512 | 1,000 / 0,877 / 0,934 |
| Test, eşikli: P / R / F1 | 1,000 / 0,686 / 0,814 | 1,000 / 0,988 / 0,994 |
| Test, normalde yanlış alarm (16.893 istek) | 0 | 0 |
| Task 2 seti, anında F1 | 0,51 | 0,78 |
| Task 2 seti, eşikli: TP / FP (30 + 30) | 21 / 5 | 27 / 2 |
| VDS gerçek trafik (4 ay, 104.473 istek): SQLi olarak işaretlenen | 1.135 URL | 9 URL (hepsi kendi testlerimiz ve bir bozuk istek) |

Kural yapısı iki katmana ayrıldı (kullanıcı kararı):

- **sqli-strong (tek istekte ban):** kesin imzalar. Mevcut desenlere 9 yeni desen eklendi: `WHERE 5=5`, yığılmış sorgu (`;SELECT`), `CASE WHEN`, zaman fonksiyonları (`pg_sleep`, `benchmark`, `WAITFOR DELAY`), hata fonksiyonları (`updatexml`, `extractvalue`), `CHR()||` birleştirme, meta tablolar (`information_schema`), `ORDER BY 3`, `@@version`.
- **sqli-medium (60 sn’de 2 istek, yeni):** doğal metinde de geçebilen desenler. Tırnaksız tautology (`or 5=5`), alt sorgu (`(select`) ve düz `sleep(` bu kurala taşındı. Arama kutusuna “python sleep() function” yazan bir kullanıcı artık tek istekte banlanmıyor.
- **sqli-comment (60 sn’de 3):** yorum işareti artık yalnız tırnak, sayı ya da `)` ardından sayılıyor (`1--`, `1'#`). Next.js font dosyası (`…3ckkpi--x2os1.woff2`), `C#` araması ve slug’daki çift tire yanlış alarmları kalktı.
- **Çift URL-encoding:** üç kural da isteği iki kez çözüyor; `%2520UNION%2520SELECT` gibi yükler yakalanıyor.
- **16.2:** `\bsleep` deseni `pg_sleep(`’i kaçırıyordu, çünkü `_` kelime sınırı oluşturmuyor. `pg_sleep` artık sqli-strong’da.

VDS loglarında ortaya çıkan bulgular:

- Eski yorum kuralının yakaladığı \~1.125 isteğin neredeyse hiçbiri SQLi değildi. Çoğu NEMESIIS adlı .NET kod enjeksiyonu tarayıcısıydı (Exchange, Citrix, RDWeb yolları); geri kalanı Vite, Struts OGNL, komut enjeksiyonu ve path traversal denemeleri. 22 Aralık’taki iki ban (#8, #9) NEMESIIS’e yanlış etiketle verilmişti.
- Yeni yorum kuralı bu taramaları artık yakalamıyor. Bunlar için ayrı bir scan-rce kuralı yazıldı (aşağıda).
- Font yanlış alarmı hiç ban üretmemiş, ama aynı ziyaretçi 60 sn içinde iki sayfa açsaydı banlanacaktı.

Sınırlar: Test ve dev bölümleri aynı üreticiden (sqlmap) geliyor, sonuçlar “sqlmap’e karşı” okunmalı. Kalan kaçanlar MSSQL’e özgü `iif(` ve `;if(...) select` kalıpları.

### RCE ve dosya okuma taramaları: scan-rce

Yeni `scan-rce` kuralı, VDS’in 4 aylık trafiğinde \~7.900 saldırı isteğini tek istekte banlayacak şekilde yakalıyor; aralarında normal istek yok. Kullanıcı kararıyla izleme dönemi beklenmeden ban moduyla açıldı. Ban kararı olay türüne değil kuralın eylemine göre verildiği için kodda değişiklik gerekmedi.

| Tarama | Farklı URL |
| --- | --- |
| pearcmd ile dosya dahil edip kod çalıştırma (`../../../usr/share/php/pearcmd`) | 5.639 |
| NEMESIIS .NET kod enjeksiyonu (Exchange, Citrix, RDWeb) | 1.110 |
| Vite geliştirme sunucusu dosya erişimi (`/@fs/`, `.env`) | 124 |
| php-cgi argüman enjeksiyonu (`allow_url_include`) | 13 |
| Log4Shell ve Struts OGNL | 9 |
| GPON router ve komut enjeksiyonu (`$(wget …)`) | 2 |

Path traversal deseninin ilk sürümü engine’in ReDoS kontrolünce reddedildi (4 KB’lık `../../…` girdisinde çok yavaştı); geri izleme gerektirmeyen bir biçimle değiştirildi.

## Replay modu (Madde 9)

Agent artık eski bir log dosyasını çevrimdışı oynatıp canlı sistemin vereceği banları simüle edebiliyor: `java -jar agent.jar --replay access.log`. Bu modda Spring hiç başlamıyor; Manager’a bağlanmak ya da ufw çalıştırmak yapı gereği mümkün değil. Kod 2026-12-25’te tamamlandı.

- **Ortak karar kodu:** Eşik sayımı engine’deki `ThresholdCounter` sınıfına taşındı. Canlı Manager ve Replay aynı sınıfı kullanıyor, bu yüzden aynı kararı veriyor. Manager’daki sayım MySQL sorgusu yerine bellekte yapılıyor; Manager yeniden başlarken açık pencerelerdeki sayımlar sıfırlanıyor.
- **Zaman:** Log satırındaki zaman kullanılıyor. Banlanan IP’nin sonraki istekleri “engellenirdi” diye ayrıca sayılıyor.
- **Tutarlılık:** Dev seti (10.496 satır) Replay’den geçirildiğinde sonuç `eval/` aracıyla birebir aynı çıktı (anında F1 0,940, eşikli F1 0,996). Süre JVM açılışı dahil 1,3 sn.
- **Uçtan uca test:** Ayrı bir test veritabanıyla açılan Manager’da yorum kuralı 2. istekte değil 3. istekte, orta kural 2. istekte, kesin ve RCE kuralları ilk istekte ban verdi. Banlı IP’nin tekrar saldırısı yeni karar üretmedi, allowlist’teki IP banlanmadı.
- **Gerçek gün karşılaştırması:** 24 Aralık’ın gerçek VDS logu (655 satır), o günün kurallarıyla Replay’den geçirildi. Canlıdaki 4 kararın 4’ü de aynı kural ve aynı dakikayla çıktı. Replay’in 3 fazla banı, Manager’ın kapalı ya da erişilemez olduğu anlara denk geliyor; o anlarda olaylar kuyruğa alındığı için canlıda ban üretilmemişti. Yani Replay, “Manager açık olsaydı canlı sistem ne yapardı” sorusunu doğru cevaplıyor. Madde 9 bu karşılaştırmayla kapandı.

## Simülasyon modu (Madde 8)

Bir kural artık canlı trafikte çalışıp kimi banlayacağını kaydedebiliyor, ama banı uygulamıyor: `action.mode: simulate`. Bu kararlar veritabanına “simüle” olarak yazılıyor, Agent’a hiç gitmiyor ve ufw değişmiyor. Yeni bir kural önce bu modda denenip yanlış alarm görülmezse ban moduna alınıyor. Madde 11’deki ML kuralının “öğrenme dönemi” de bu modla çalışacak. 2026-12-25’te tamamlandı.

- **Global gözlem modu:** Manager’da tek bir ayarla (`security.simulation-global`) tüm kurallar simülasyona alınabiliyor; yeni kurulumda ya da sunumda canlı ban riski olmadan göstermek için. Panelden elle verilen banlar etkilenmiyor.
- **Panel:** Yeni Simulation sekmesi kural başına eşik aşımı, simüle ban, farklı IP ve allowlist’e takılan sayısını gösteriyor. Blocks sayfası yalnız gerçekten uygulanan banları gösteriyor.
- **Uçtan uca test:** Simülasyon modundaki bir test kuralı eşikte simüle karar üretti ve süresi dolmadan tekrar karar açmadı; Agent’a hiçbir karar gitmedi. Aynı IP’ye gerçek bir kural tetiklenince gerçek ban yine verildi. Global modda ban kuralı da yalnız simüle karar üretti.
- **Uyumluluk:** Sunucudaki eski Agent bu yeni modu tanımıyor; bir kural simülasyona alınmadan önce sunucuya yeni Agent yüklenmeli.

## Tarama tespiti ve leaky bucket (Madde 5a)

İki yeni kural, VDS’in 4 aylık trafiğinde tarayıcılara 287 ban veriyor; gerçek Googlebot ve Bingbot hiç banlanmıyor. Ölçüm 2026-12-25’te Replay ile yapıldı (105.328 satır, ban süresi 1 saat).

| Kural | Ne yakalar | Mod | 4 ayda ban |
| --- | --- | --- | --- |
| scan-sensitive-files | `.env`, `.git/`, anahtar ve yedek dosyası arayan istekler (5 dk’da 2) | block | 199 |
| http-404-scan | Kısa sürede 15’ten fazla farklı var olmayan yolu (404) deneyen IP | simulate | 88 |

- **Kova Agent’ta:** Her 404 Manager’a olay olarak gitmiyor. Agent IP başına bir kova tutuyor; kova taşınca tek bir özet olay gidiyor (“16 farklı url / 3 sn”). Aynı URL’nin tekrarı sayılmıyor. 200 bin sahte IP ile yapılan testte bellekteki kova sayısı 50 bin sınırında kaldı (CrowdSec bu yükte 2 GB VM’de çökmüştü).
- **Sahte Googlebot:** Kendini Googlebot olarak tanıtan ama Google’ın tarama aralığında olmayan 32 IP’nin 12’si `/.env` arıyordu ve banlandı. Gerçek Googlebot (97 IP) ve Bingbot (96 IP) hiç banlanmadı. Bu yüzden kurallarda User-Agent’a göre bot muafiyeti yok.
- **Ayar:** İlk Replay’de bir banı, Next.js’in eski sürüm dosyalarına gelen 404’ler tetikledi. Site yeniden yayınlandığında sayfası açık kalan gerçek bir ziyaretçi de aynı durumu yaşayabileceği için `/_next/` ve statik dosyalar kuraldan hariç tutuldu.
- **Etki:** Banlanan tarayıcılar ban süresince 55 bin isteği daha gönderecekti; bu, 4 aylık trafiğin yarısı. En yoğunu tek bir IP’den 13 bin istekle PHP pearcmd açığını arayan bir tarayıcıydı.
- **Sıradaki:** Yeni Agent sunucuya yüklenince `http-404-scan` canlıda simülasyon modunda izlenecek, sorun görülmezse ban moduna alınacak.

## Anomali tespiti: ML (Madde 11)

Regex kurallarına Isolation Forest modeli eklenince CSIC 2010 test bölümünde saldırı yakalama %11,3’ten %28,7’ye çıkıyor; yanlış alarm oranı %0,96. Ölçüm 2026-12-25’te Agent’ın Replay moduyla yapıldı; eşik yalnız eğitim verisinden seçildi, test bölümü bir kez ölçüldü.

| Yöntem (CSIC test, 42.745 istek) | Yakalama | Yanlış alarm | Precision | F1 |
| --- | --- | --- | --- | --- |
| Yalnız regex | %11,3 | %0,00 | 1,000 | 0,203 |
| Regex + ML (eşik %1) | %28,7 | %0,96 | 0,954 | 0,441 |

- **Model:** Isolation Forest yalnız normal trafikle eğitiliyor (CSIC’in ayrı eğitim dosyası, 36 bin istek); yani sunucunun normalini öğrenip ona benzemeyen isteği işaretliyor. Girdi, isteğin 20 sayısal özelliği: uzunluklar, parametre sayısı, karakter oranları, tırnak ve parantez sayıları, entropi, metod, uzantı. POST gövdesi de dahil.
- **Çalıştırma:** Model Python’da eğitilip ONNX biçimine aktarılıyor, Agent’ta onnxruntime ile çalışıyor. Python ile Java’nın aynı isteğe aynı özellikleri ve aynı skoru ürettiği 200 satırlık bir altın testle doğrulanıyor.
- **Dağıtım:** Model dosyası kurallar gibi Manager’dan Agent’a gidiyor. Manager modeli çalıştırmadan doğruluyor: boyut, SHA-256 özeti, özellik sürümü.
- **Skor tek başına ban sebebi değil:** Canlıda ML tespiti kovaya giriyor; aynı IP’den kısa sürede birkaç anormal istek gerekiyor. İlk dönem simülasyon modunda çalışacak.
- **Kalibrasyon:** Eğitimde “%1 yanlış alarm” diye seçilen eşik dev bölümünde %0,93, testte %0,96 verdi; sonuç bağımsız veride de tutuyor.
- **Neden regex düşük:** CSIC’in saldırıları çok çeşitli (parametre kurcalama, XSS, buffer overflow, CRLF). Regex kuralları ise SQLi ve taramaya odaklı.
- **Sıradaki:** Canlı model VDS’in kendi normal trafiğiyle eğitilecek (CSIC başka bir uygulama) ve simülasyonla devreye alınacak.

### Model v2: site profili ve birleşik skor

Modele sitenin “dilini” öğreten bir profil eklenince, test bölümünde yakalama %28,7’den %50,1’e çıktı, yanlış alarm %0,96’dan %0,31’e indi. Ölçüm 2026-12-26’da yapıldı; eşik yine yalnız eğitim verisinden seçildi ve test bölümü bir kez ölçüldü.

| CSIC test (42.745 istek) | Yakalama | Yanlış alarm | Precision | F1 |
| --- | --- | --- | --- | --- |
| Yalnız regex | %11,3 | %0,00 | 1,000 | 0,203 |
| Regex + ML v1 (yalnız Isolation Forest) | %28,7 | %0,96 | 0,954 | 0,441 |
| Regex + ML v2 (site profili + birleşik skor) | %50,1 | %0,31 | 0,991 | 0,665 |

- **Site profili:** Normal trafikten öğreniliyor. İçinde sitenin karakter üçlüleri (3-gram) ve her yol ile parametre için normal değer uzunluğu var. En güçlü yeni sinyal, istekte daha önce hiç görülmemiş karakter üçlülerinin oranı.
- **Birleşik skor:** Dört sinyal (Isolation Forest, n-gram olasılığı, görülmemiş 3-gram oranı, uzunluk sapması) ayrı ayrı standartlaştırılıp en yükseği alınıyor. Sinyalleri tek modele vermek güçlü olanları zayıflattığı için bu yol seçildi. Alarmda hangi sinyalin belirleyici olduğu da yazılıyor.
- **Gerçek trafik kontrolü:** VDS’in son 30 günlük temiz trafiğinde v2’nin yanlış alarm oranı %0,26; v1 ile aynı.
- **Reddedilen sinyal:** Bilinmeyen yol ve bilinmeyen parametre gibi bayraklar CSIC’te sıfır yanlış alarm veriyordu, ama gerçek sitede %2,4 yanlış alarm verdi (yeni sayfalar, yoldaki kimlikler). CSIC yapay bir veri seti olduğu için bu sinyaller ban kararında kullanılmıyor.
- **Aynılık:** Python ile Java’nın aynı isteğe aynı dört sinyali ve aynı birleşik skoru ürettiği 200 satırlık altın testle doğrulanıyor.

#### v1 → v2: sonuçlar neden iyileşti

1. **İçerik sinyali eklendi.** v1’in 20 feature’ı isteğin şeklini ölçüyordu (uzunluk, karakter sayısı). 3-gram sinyalleri sitenin “dilini” öğreniyor: `UNION`, `<script`, `../` gibi parçalar normal trafikte hiç geçmediği için uzunluk normal olsa bile göze batıyor.
2. **Parametre bazında beklenti oluştu.** “`id` hep 1–4 karakter” bilgisi, `id`’ye uzun bir değer gelince yakalanmayı sağlıyor.
3. **Sinyaller sulandırılmadan birleştirildi.** Deneyde yeni feature’ları Isolation Forest’a eklemek AUC’yi 0,815’ten 0,913’e çıkardı, ama %1 yanlış alarmda yakalama yalnız %21’den %30’a çıktı. Ayrı z-skorların en yükseğini almak çok daha iyi sonuç verdi.
4. **Yanlış alarm kaynakları temizlendi.** Yol şablonlama (`/vehicles/8` → `/vehicles/{x}`) eklendi, profil bayrakları ban sinyalinden çıkarıldı ve eşik gerçek trafikte doğrulanan p99,9’a çekildi.
5. **Ölçüm dürüst tutuldu.** Profil ve eşik ayrı veri yarılarından öğrenildi; eşik yalnız eğitimden seçildi, test bir kez ölçüldü. Dev ile test sonuçlarının yakınlığı (%49,7 / %50,1) aşırı uyum olmadığını gösteriyor.

#### ML çalışmasında yapılan hatalar ve düzeltmeler

| Hata | Kök sebep | Düzeltme |
| --- | --- | --- |
| Maskeleme parola alanındaki saldırıları da gizledi (etiketleme %96) | Değer düz `<redacted>` oluyordu | Şekil özeti (`len`, `has=quote,sql`): %98,5 |
| JSON, multipart ve kodlanmış değerler maskeden kaçıyordu | Yalnız form formatı; temizleme decode’dan önce | Tüm formatlar, önce decode, tanınmayan format tamamen maskelenir |
| http-404-scan’den `?x=.css` ile kaçılabiliyordu | Hariç tutma sorgu kısmına da bakıyordu | Desen yola sabitlendi, `..` engellendi, test eklendi |
| Profil bayrakları CSIC’te %0 yanlış alarm verdi | CSIC yapay veri; gerçekte %2,4 | Ban sinyalinden çıkarıldı |
| Yeni feature’ları IF’e eklemek az kazanç verdi | Güçlü sinyaller sulandı | Ayrı sinyaller + z-skor max |
| Kimlikli yollar yanlış alarm üretti | `/vehicles/8` ile `/vehicles/9` farklı yol sayıldı | Yol şablonlama |
| VDS deneyinde veri sızıntısı | Profil ve eşik aynı veriden | Eğitim ikiye bölündü |
| IDE dil sunucusu derleme çıktısını bozdu | Java LSP `target/`’a JDK 27 sınıfları yazıyordu | Derlemeden önce kapatma + sınıf sürümü kontrolü |

Ayrıntılı rapor yerelde: `ml/RAPOR_Madde11_ML.md` (kopyası `Tasks/Madde11_ML/`).

## Giriş koruması (Madde 18)

Lab sitesi 27 Aralık 2026’dan beri elle kurulmuş Basic Auth yerine panelden yönetilen giriş korumasıyla korunuyor; VDS’te yanlış parola ×3 ban, doğru girişte kısmi güven ve kapat/aç testleri geçti. İş beş adımda yapıldı: 18a kural, 18b kısmi güven, 18c Manager ayarları ve panel, 18d Agent’ın nginx’e uygulaması, 18e VDS kurulumu ve test.

| Adım | Ne yapıldı | Commit |
| --- | --- | --- |
| 18a | `login-bruteforce` (401 + kullanıcı adı dolu, 10 dk’da 3 → ban) ve `login-probe-anon` (kullanıcı adı `-` ile deneme, 10 dk’da 10) | `8ba53b5` |
| 18b | `action.skipTrusted`: kısmi güvenilir IP’yi yalnız işaretli “yumuşak” kurallar (tarama, giriş denemesi, anomali) banlamaz; SQLi, `scan-rce`, sanal yama yine banlar. `trusted_ip` tablosu, panelde Partial trust | 18b commit’i |
| 18c | Site, kullanıcı, sabit IP tabloları; parola yalnız SHA-512 crypt (`$6$`) hash’i; global deneme hakkı; olaylarda kullanıcı adı maskeleme (`a***`); Login Protection sayfası | 18c commit’i |
| 18d | Agent ayarı çeker, nginx dosyalarını yazar, `nginx -t` geçmezse eski dosyaları geri koyar; korunan yolda doğru giriş → kısmi güven | bekliyor |
| 18e | VDS kurulumu, lab’da B3 yerine yönetilen koruma, telefon testi | — |

**Bulunan eski açık (18a):** nginx `$remote_user`’ı, sitede Basic Auth olmasa da istekteki `Authorization` başlığından doldurur. Parser’lar bu alanı boşluksuz bekliyordu; kullanıcı adı `a b` olan bir başlık satırı hiçbir parser’a uydurmuyor, SQLi dahil isteği Agent’a görünmez yapıyordu. Parser kullanıcı adını artık gerçek zaman damgasına kadar okuyor.

**nginx tasarımı:** RoadMap’teki plan `location` + `satisfy any; allow; deny all` idi. Bu iki sebeple reddedildi: `wp-login.php` için ayrı `location` aaPanel’in PHP kuralını ezer (PHP çalışmaz, dosya kaynak olarak inebilir) ve server seviyesinde `deny all` bütün siteyi 403 yapar. Seçilen yapı:

- http seviyesinde tek dosya (`0_sentinel_login.conf`): `geo` ile sabit IP’ler, `map "$fixed:$uri"` ile korunan yolda `"Restricted"`, değilse `off`; `admin-ajax.php` her zaman `off`.
- Site başına server parçası: `auth_basic $sentinel_login_<site>;` + htpasswd; korunan yola düz HTTP ile gelen istek parola sorulmadan `https://$server_name`’e 301.
- Parça aaPanel’in her sitede zaten include ettiği `extension/<site>/*.conf` klasörüne yazılıyor; vhost dosyasına dokunulmuyor (aaPanel site ayarını kaydedince vhost’u yeniden yazabiliyor).

**Neden kısmi güven, tam allowlist değil:** CGNAT’ta aynı IP’yi paylaşan saldırgan ve çalınmış parola ihtimali. Lab test verisinde site sahibi 72 saniyede 5 yanlış deneme yapmıştı (kullanıcı adını hatırlamaya çalışırken); eşik 3 olduğu için Unblock gerekir, doğru girişten sonraki tarama/deneme kurallarından ise muaf olur.

### Güvenlik incelemesi bulguları

Otomatik güvenlik incelemesi 18a ve 18d kodunda beş açık buldu; hepsi düzeltildi ve her biri için test eklendi. Dördü aynı kökten geliyor: Agent, nginx’in yolu nasıl çözdüğünü Java’da taklit ediyor ve bir istekte nginx parola sormazken Agent “korunan yolda doğru giriş” sanıp sahte `Authorization` başlığına kısmi güven verebiliyordu.

| Bulgu | Önem | Düzeltme |
| --- | --- | --- |
| `login-bruteforce`’ta favicon muafiyeti: tüm site korunuyorsa parola `/favicon.ico` üzerinden sayılmadan denenebiliyordu | Orta | Muafiyet kaldırıldı |
| Nokta parçalı yol (`/wp-admin/../index.php`, `%2e%2e`) ve 3xx yanıt kanıt sayılıyordu; 3xx parola kontrolünden önce de üretilebiliyor (aaPanel HTTPS yönlendirmesi) | Yüksek | Nokta parçalı yol korunan sayılmaz; yalnız 2xx doğru giriş |
| htpasswd herkese okunur (0644) kalabiliyordu, geçici dosya varsayılan izinle yazılıyordu | Orta | 0640 root:www, geçici dosya içerikten önce 0600; grup ayarlanamazsa yazma başarısız ve geri alma; `htpasswd-group` zorunlu |
| nginx yolu `#`’ta keser (`/wp-admin/..#x` → `/`) | Orta | `#` içeren ya da `/` ile başlamayan url korunan sayılmaz |
| Java’da `$` satır sonu karakterinden (`\r`, `\u0085`, `\u2028`) önce de eşleşir, nginx PCRE’de eşleşmez (`/wp-admin%0d`) | Orta | Kontrol ve ASCII dışı karakterli yol korunan sayılmaz; Java deseninde `\z` |

**V2 notu:** güveni Java’da yeniden yorumlamak yerine nginx’in kendi kararını (map değeri) ayrı bir log alanına yazdırıp yalnız oradan türetmek asıl çözüm. Ayrıca koruma gerçekten devrede değilse (include yok) Agent hiç güven üretmiyor.

### VDS kurulumu ve lab testi (18e)

Kurulum vhost dosyasına dokunmadan yapıldı. Ön keşifte görülenler: nginx 1.24, worker `www`, http seviyesinde `vhost/nginx/*.conf` include’u ve her sitede `extension/<site>/*.conf` include’u. Adımlar sırasıyla:

1. Yeni Agent jar’ı (eskisi `agent.jar.old`). Giriş koruması varsayılan olarak kapalı geldiği için nginx’e dokunulmadı.
2. Agent ayarına `agent.login-protection.*` eklendi (yedek `.bak-18e`). Agent boş bir http dosyası yazdı; gerçek nginx’le ilk `nginx -t` geçti.
3. Manager yeniden başlatıldı, 18c tabloları oluştu.
4. Panelden lab sitesi eklendi: WordPress şablonu + `/` (tüm site), sabit IP `127.0.0.1` ve `::1`. htpasswd izni `-rw-r----- root www` olarak doğrulandı.
5. Lab’ın elle kurulmuş Basic Auth’u (B3, `location ~* ^/*`) bizim korumayı ezdiği için `lab.conf.disabled-sentinel` adıyla devre dışı bırakıldı.

**Olay:** İlk denemede B3, `/` yolu henüz eklenmeden kaldırıldı. Lab’ın ana sayfası birkaç dakika parolasız açık kaldı (dışarıdan 200 ile doğrulandı). B3 hemen geri kondu; `/` eklenip doğrulandıktan sonra yeniden kaldırıldı. Sebep, doğrulama komutu ile kalıcı komutun aynı mesajda verilmesiydi. Bundan sonra kalıcı adım, doğrulama çıktısı geldikten sonra ayrı mesajda veriliyor.

| Test | Sonuç |
| --- | --- |
| Dışarıdan `/`, `/?page_id=9`, `/wp-login.php`, `/wp-admin/`, `/wp-admin/../index.php` | 401 |
| `/wp-admin/admin-ajax.php` | 400 (açık, WordPress’in yanıtı) |
| `http://…/` | 301 → https |
| Telefon (mobil veri), yanlış parola ×3 | 3. denemede ban, ufw ≈1 sn; Unblock çalıştı |
| Doğru giriş | Agent `Doğru giriş … kısmi güven`; panelde Partial trust, kaynak Login |
| Güvenilir IP ile başka tarayıcıdan yanlış ×3 | Ban yok (`skipTrusted`) |
| Güvenilir IP’den SQLi (401 alsa da) | `sqli-strong` ile ban |
| Agent log’unda kullanıcı adı | `a***`, `h***` |
| Panelden Disable → Enable | `/` ve `/wp-login.php` 200 (parola kalktı) → yeniden 401 |

Hatalı ayarın siteyi düşürmediği yerelde sahte nginx ile denendi: `nginx -t` hatasında eski dosyalar geri kondu ve panelde ERROR göründü. Testler: engine 260, Manager 46, Agent 29. Geri alma: B3 dosyasını eski adına taşı + nginx reload; Agent ayarını `.bak-18e`’den geri koy; `0_sentinel_login.conf` dosyasını sil.

## Bilinen sınırlar ve açık işler

Faz 3’ün ölçüm adımları (C2–E) sırada; aşağıdaki sınırlar raporda açıkça yazılmalı.

### Bilinen sınırlar

- Manager kapalıyken gelen saldırgan sonradan banlanmıyor (kuyruktan gelen event’ler eşiğe girmiyor).
- Agent eşleşmeyen satırları yalnız debug seviyesinde logluyor; Faz 2’deki 8 dakikalık körlük bu yüzden sessiz geçti.
- OSV’nin Ubuntu verisinde ESM (`+esm`) düzeltmeleri yok; Ubuntu Pro bağlı olmayan sunucuda ESM açıkları kaçırılıyor.
- Agent çalışan kernel’i bildirmiyor; yeniden başlatma sonrası kurulu kalan eski kernel paketleri yanlış alarm üretecek.
- aaPanel panelden site ayarı değişince vhost’u yeniden yazabilir; `sentinel_body` ve Basic Auth istisnası sessizce kaybolur.
- Tarama istekleri (`/.env`, `wp-login.php`, `.git/`) event üretmiyor.

### Açık işler

- [x] UM ayarı: usermeta tablosu açık, üye dizini 3 üye döndürüyor, açıklı ORDER BY satırına ulaşılıyor (C2, 2026-12-22)
- [x] A3: Wordfence Intelligence API key (Manager’a ortam değişkeniyle); akış Manager’a yüklendi (2026-12-22, 50.168 kayıt; indirme seyreltmesi 562493c)
- [x] C3: envanter → P1 bulgusu → bildirim; koruma süresinin başlangıcı 2026-12-22 12:38:01 UTC
- [x] D1: talep paketi → sanal yama taslağı → test kapısı → onay (monitor); koruma başlama süresi 4818 sn, sistem payı 17 sn
- [x] D2: normal trafik (yanlış alarm) → taklit saldırı (telefon, parolayla) → enforce → yakalama oranı, koruma süresi; baseline ≈0,92 sn ile karşılaştır
- [x] D3: eklentiyi 2.8.3’e güncelle → bulgu FIXED → yama kendiliğinden emekli
- [ ] E: ölçümleri kaydet, test üyelerini ve lab sitesini sil, WP-CLI’yi kaldır, `ban-duration`’ı 1h’ye döndür, VDS’i yeniden başlat
- [ ] Ertelenen: güncellenmemiş Ubuntu 22.04’te eşleştirme kesinlik/duyarlılık ölçümü (hedef ≥ %95)
- [ ] Faz 3 sonrası öneri: tarama kuralı önce monitor modunda; eşikli ban mimari değişmez 3’ü değiştirir, veriyle karar
- [ ] Sonra araştırılacak: Telegram bildirimi (bugünkü `WebhookNotifier` genel JSON gönderiyor)

## Kaynaklar

Veri kaynakları 21 Aralık 2026 itibarıyla sorgulandı; arama sonuçlarından alınan bilgiler sayfa açılarak ayrıca doğrulanmalı.

**Veri kaynakları (doğrudan sorgulandı)**

- [CISA Known Exploited Vulnerabilities kataloğu (JSON)](https://www.cisa.gov/sites/default/files/feeds/known_exploited_vulnerabilities.json)
- [FIRST EPSS API](https://api.first.org/data/v1/epss)
- [WordPress.org Plugins API: ultimate-member](https://api.wordpress.org/plugins/info/1.2/?action=plugin_information&request%5Bslug%5D=ultimate-member)
- [Ultimate Member 2.8.2 indirme](https://downloads.wordpress.org/plugin/ultimate-member.2.8.2.zip) · [2.8.3 indirme](https://downloads.wordpress.org/plugin/ultimate-member.2.8.3.zip)

**CVE-2024-1071 (Ultimate Member)**

- [Wordfence: Ultimate Member 2.1.3–2.8.2 Unauthenticated SQL Injection](https://www.wordfence.com/threat-intel/vulnerabilities/wordpress-plugins/ultimate-member/ultimate-member-user-profile-registration-login-member-directory-content-restriction-membership-plugin-213-282-unauthenticated-sql-injection)
- [Wordfence blog: $2,063 Bounty Awarded for Unauthenticated SQL Injection in Ultimate Member](https://www.wordfence.com/blog/2024/02/2063-bounty-awarded-for-unauthenticated-sql-injection-vulnerability-patched-in-ultimate-member-wordpress-plugin/)
- [NVD: CVE-2024-1071](https://nvd.nist.gov/vuln/detail/CVE-2024-1071)
- [OSV: CVE-2024-1071](https://osv.dev/vulnerability/CVE-2024-1071)
- [Rapid7: wp\_ultimate\_member\_sorting\_sqli (Metasploit)](https://www.rapid7.com/db/vulnerabilities/auxiliary/scanner/http/wp_ultimate_member_sorting_sqli/)
- [SentinelOne: CVE-2024-1071](https://www.sentinelone.com/vulnerability-database/cve-2024-1071/)

**WordPress tehdit ortamı**

- [Patchstack: State of WordPress Security in 2026](https://patchstack.com/whitepaper/state-of-wordpress-security-in-2026/) (2025’te 11.334 yeni açık; %91 eklenti, %9 tema, çekirdekte 6; açıkların %46’sı duyurulduğunda yamasızdı)
- [Wordfence: The WPSetup Attack](https://www.wordfence.com/blog/2017/07/wpsetup-attack/)
- [Wordfence: Hackers Find Fresh WordPress Sites Within 30 Minutes](https://www.wordfence.com/blog/2017/07/hackers-find-wordpress-within-30-mins/)
- [PortSwigger: WordPress sites getting hacked within seconds of TLS certificates being issued](https://portswigger.net/daily-swig/wordpress-sites-getting-hacked-within-seconds-of-tls-certificates-being-issued)
- [Feisty Duck: Certificate Transparency data is used to compromise WordPress before installation](https://www.feistyduck.com/newsletter/issue_89_certificate_transparency_data_is_used_to_compromise_wordpress_before_installation)

**Proje içi**

- Yol haritası: `RoadMap/V1_Yapilacaklar_ve_Kararlar.md`, Madde 17.7 “İlerleme” notu
- Commit’ler: `5da84c6` (OSV önbelleği), `a935c26` (API key repo’dan), `4b87127` (agent iptali), `43a8745` (parser boş kullanıcı), `570e69e` (SQLi kuralları gövdeli biçime), `8e799d7` (Agent çoklu log)
