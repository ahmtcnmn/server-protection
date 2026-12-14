package com.ahmtcnmn.manager.service.VirtualPatch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ahmtcnmn.engine.CompiledDetector;
import com.ahmtcnmn.engine.RuleLoader;
import com.ahmtcnmn.engine.RuleSet;
import com.ahmtcnmn.engine.RuleTestRunner;
import com.ahmtcnmn.manager.Libs.ColorLogger;
import com.ahmtcnmn.manager.common.exception.MessageType;
import com.ahmtcnmn.manager.common.exceptionController.ForbiddenException;
import com.ahmtcnmn.manager.common.exceptionController.ResourceNotFoundException;
import com.ahmtcnmn.manager.common.exceptionController.ValidationException;
import com.ahmtcnmn.manager.dto.VirtualPatch.DtoVirtualPatch;
import com.ahmtcnmn.manager.model.VirtualPatch;
import com.ahmtcnmn.manager.model.VirtualPatchStatus;
import com.ahmtcnmn.manager.model.Vulnerability;
import com.ahmtcnmn.manager.repository.EventsRepository;
import com.ahmtcnmn.manager.repository.FindingRepository;
import com.ahmtcnmn.manager.repository.VirtualPatchRepository;
import com.ahmtcnmn.manager.repository.VulnerabilityRepository;
import com.ahmtcnmn.manager.service.Notification.NotificationService;
import com.ahmtcnmn.manager.service.Rules.RuleService;
import com.ahmtcnmn.manager.service.Vulnerability.ExploitSignals;
import com.ahmtcnmn.manager.service.Vulnerability.FindingService;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sanal yama yaşam döngüsü (Madde 17.6): REQUESTED → DRAFT → TESTED → (onay) MONITOR → ENFORCE → RETIRED / REJECTED.
 *
 * Test kapısı (geçmeden onaya gidilemez): kural, çalışan setin üstüne eklenip engine ile doğrulanır (şema, appliesTo/meta
 * zorunluluğu, ReDoS); test dosyası RuleTestRunner ile çalışır (match yakalanmalı, noMatch yakalanmamalı); security.replay-dir
 * altındaki son 7 günlük gerçek loglar kuraldan geçirilir ve yakalanan satırlar yanlış alarm adayı olarak raporlanır
 * (engellemez, onaylayan görür).
 *
 * Dağıtım: onaylı YAML rules/virtual-patches/&lt;ad&gt;.yaml, testleri rules/tests/virtual-patches/&lt;ad&gt;.yaml olarak yazılır ve
 * kural seti yeniden yüklenir; Agent'lar heartbeat'le alır ve appliesTo'yu kendi envanterlerine göre değerlendirir. İlk dağıtım
 * her zaman monitor modundadır; engellemeye (block) yalnız ADMIN geçirir. Düzeltilmiş sürüm envanterde görülünce (zafiyetin
 * aktif bulgusu kalmayınca) yama kendiliğinden emekliye ayrılır ve dosyası silinir.
 */
@Service
public class VirtualPatchService {

    private static final Set<VirtualPatchStatus> CLOSED = EnumSet.of(VirtualPatchStatus.RETIRED, VirtualPatchStatus.REJECTED);
    private static final Set<VirtualPatchStatus> DEPLOYED = EnumSet.of(VirtualPatchStatus.MONITOR, VirtualPatchStatus.ENFORCE);
    private static final Pattern NAME = Pattern.compile("(?m)^name:\\s*['\"]?([a-z0-9][a-z0-9-]{0,63})['\"]?\\s*$");
    // action satırındaki mode: tek satırlık { mode: monitor, ... } ya da alt satırdaki "  mode: monitor"
    private static final Pattern MODE = Pattern.compile("(?m)(\\bmode:\\s*)(monitor|block)\\b");
    private static final Duration REPLAY_WINDOW = Duration.ofDays(7);
    private static final int REPLAY_MAX_LINES = 500_000;
    private static final int REPLAY_SAMPLES = 5;
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final VirtualPatchRepository patchRepository;
    private final VulnerabilityRepository vulnerabilityRepository;
    private final FindingRepository findingRepository;
    private final EventsRepository eventsRepository;
    private final FindingService findingService;
    private final RuleService ruleService;
    private final NotificationService notificationService;
    private final ApiDraftProvider apiDraftProvider;
    private final Path replayDir;

    public VirtualPatchService(VirtualPatchRepository patchRepository, VulnerabilityRepository vulnerabilityRepository,
            FindingRepository findingRepository, EventsRepository eventsRepository, FindingService findingService,
            RuleService ruleService, NotificationService notificationService, ApiDraftProvider apiDraftProvider,
            @Value("${security.replay-dir:}") String replayDir) {
        this.patchRepository = patchRepository;
        this.vulnerabilityRepository = vulnerabilityRepository;
        this.findingRepository = findingRepository;
        this.eventsRepository = eventsRepository;
        this.findingService = findingService;
        this.ruleService = ruleService;
        this.notificationService = notificationService;
        this.apiDraftProvider = apiDraftProvider;
        this.replayDir = replayDir == null || replayDir.isBlank() ? null : Path.of(replayDir).toAbsolutePath().normalize();
    }

    // ---------------------------------------------------------------- okuma

    @Transactional(readOnly = true)
    public List<DtoVirtualPatch> list() {
        return patchRepository.findAllByOrderByIdDesc().stream().map(this::dto).toList();
    }

    @Transactional(readOnly = true)
    public DtoVirtualPatch get(Long id) {
        return dto(load(id));
    }

    @Transactional(readOnly = true)
    public String requestPackage(Long id) {
        VirtualPatch p = load(id);
        return RequestPackageBuilder.build(p.getVulnerability(), findingRepository.findByVulnerabilityId(p.getVulnerability().getId()));
    }

    public boolean apiDraftAvailable() {
        return apiDraftProvider.available();
    }

    // ---------------------------------------------------------------- yaşam döngüsü

    @Transactional
    public DtoVirtualPatch request(String vulnerabilityId, String user) {
        Vulnerability v = vulnerabilityRepository.findById(vulnerabilityId)
                .orElseThrow(() -> new ResourceNotFoundException(MessageType.VULNERABILITY_NOT_FOUND, "Zafiyet " + vulnerabilityId + " yok"));
        if (patchRepository.existsByVulnerabilityIdAndStatusNotIn(vulnerabilityId, CLOSED)) {
            throw new ValidationException(MessageType.VIRTUAL_PATCH_STATE_CONFLICT, vulnerabilityId + " için açık bir sanal yama süreci zaten var");
        }
        VirtualPatch p = new VirtualPatch();
        p.setVulnerability(v);
        p.setRuleName(RequestPackageBuilder.ruleName(v));
        p.setStatus(VirtualPatchStatus.REQUESTED);
        p.setRequestedBy(user);
        p.setRequestedAt(Instant.now());
        p.setAnnouncedAt(v.getPublishedAt());
        patchRepository.save(p);
        ColorLogger.info("Sanal yama talep edildi: " + v.getId() + " → " + p.getRuleName() + " (" + user + ")");
        return dto(p);
    }

    /** Taslağı kaydeder ve test kapısını çalıştırır: geçerse TESTED, geçmezse DRAFT (rapor her iki durumda da yazılır). */
    @Transactional
    public DtoVirtualPatch submitDraft(Long id, String yaml, String testsYaml, String createdBy, String user) {
        VirtualPatch p = load(id);
        requireStatus(p, VirtualPatchStatus.REQUESTED, VirtualPatchStatus.DRAFT, VirtualPatchStatus.TESTED);
        String name = ruleNameOf(yaml);
        if (patchRepository.existsByRuleNameAndIdNotAndStatusNotIn(name, p.getId(), CLOSED)) {
            throw new ValidationException(MessageType.INVALID_VIRTUAL_PATCH, name + " adı başka bir sanal yamada kullanılıyor");
        }
        p.setRuleName(name);
        p.setYaml(normalize(yaml));
        p.setTestsYaml(normalize(testsYaml));
        p.setCreatedBy(createdBy == null ? "MANUAL" : createdBy);
        p.setDraftedAt(Instant.now());
        Map<String, Object> report = gate(p);
        boolean passed = Boolean.TRUE.equals(report.get("passed"));
        p.setTestReport(JSON.writeValueAsString(report));
        p.setStatus(passed ? VirtualPatchStatus.TESTED : VirtualPatchStatus.DRAFT);
        p.setTestedAt(passed ? Instant.now() : null);
        patchRepository.save(p);
        ColorLogger.info("Sanal yama taslağı " + (passed ? "test kapısını geçti: " : "test kapısında kaldı: ") + name + " (" + user + ")");
        return dto(p);
    }

    /** Talep paketini LLM'e gönderir; dönen taslak submitDraft ile aynı kapıdan geçer (createdBy AI_API). */
    public DtoVirtualPatch generateDraft(Long id, String user) {
        String pkg = requestPackage(id);
        PatchDraftProvider.Draft draft;
        try {
            draft = apiDraftProvider.draft(pkg);
        } catch (RuntimeException e) {
            throw new ValidationException(MessageType.INVALID_VIRTUAL_PATCH, "Taslak üretilemedi: " + e.getMessage());
        }
        return submitDraft(id, draft.yaml(), draft.testsYaml(), "AI_API", user);
    }

    /** ADMIN onayı: test kapısı yeniden çalışır (kural seti bu arada değişmiş olabilir), geçerse monitor modunda dağıtılır. */
    @Transactional
    public DtoVirtualPatch approve(Long id, String user, boolean admin) {
        requireAdmin(admin);
        VirtualPatch p = load(id);
        requireStatus(p, VirtualPatchStatus.TESTED);
        Map<String, Object> report = gate(p);
        p.setTestReport(JSON.writeValueAsString(report));
        if (!Boolean.TRUE.equals(report.get("passed"))) {
            p.setStatus(VirtualPatchStatus.DRAFT);
            patchRepository.save(p);
            throw new ValidationException(MessageType.INVALID_VIRTUAL_PATCH, "Test kapısı onay anında geçmedi; rapora bakın");
        }
        p.setApprovedBy(user);
        p.setApprovedAt(Instant.now());
        p.setStatus(VirtualPatchStatus.APPROVED);
        deploy(p, "monitor");
        p.setStatus(VirtualPatchStatus.MONITOR);
        p.setDeployedAt(Instant.now());
        patchRepository.save(p);
        notificationService.send("VIRTUAL_PATCH", "Sanal yama izleme modunda: " + p.getRuleName(),
                p.getVulnerability().getId() + " için sanal yama onaylandı (" + user + ") ve Agent'lara dağıtıldı. Engelleme yok, yalnız kayıt.");
        return dto(p);
    }

    /** Monitor'daki yamayı engellemeye (block) geçirir; zafiyetin açık bulguları VIRTUALLY_PATCHED olur. */
    @Transactional
    public DtoVirtualPatch enforce(Long id, String user, boolean admin) {
        requireAdmin(admin);
        VirtualPatch p = load(id);
        requireStatus(p, VirtualPatchStatus.MONITOR);
        deploy(p, "block");
        p.setStatus(VirtualPatchStatus.ENFORCE);
        p.setEnforcedAt(Instant.now());
        patchRepository.save(p);
        int n = findingService.markVirtuallyPatched(p.getVulnerability().getId(), true);
        notificationService.send("VIRTUAL_PATCH", "Sanal yama engelliyor: " + p.getRuleName(),
                p.getVulnerability().getId() + " için sanal yama engelleme moduna alındı (" + user + "). " + n + " bulgu sanal yamalı.");
        return dto(p);
    }

    @Transactional
    public DtoVirtualPatch reject(Long id, String reason, String user, boolean admin) {
        requireAdmin(admin);
        VirtualPatch p = load(id);
        if (CLOSED.contains(p.getStatus())) {
            throw new ValidationException(MessageType.VIRTUAL_PATCH_STATE_CONFLICT, "Yama zaten " + p.getStatus());
        }
        undeploy(p);
        p.setStatus(VirtualPatchStatus.REJECTED);
        p.setRejectReason(reason);
        p.setRetiredAt(Instant.now());
        patchRepository.save(p);
        ColorLogger.info("Sanal yama reddedildi: " + p.getRuleName() + " (" + user + "): " + reason);
        return dto(p);
    }

    @Transactional
    public DtoVirtualPatch retire(Long id, String user, boolean admin) {
        requireAdmin(admin);
        VirtualPatch p = load(id);
        requireStatus(p, VirtualPatchStatus.MONITOR, VirtualPatchStatus.ENFORCE);
        retireNow(p, "elle (" + user + ")");
        return dto(p);
    }

    /** Eşleştirmeden sonra çağrılır: aktif bulgusu kalmayan (güncelleme yapılmış) zafiyetlerin dağıtılmış yamalarını kaldırır. */
    @Transactional
    public void retireFixed() {
        for (VirtualPatch p : patchRepository.findByStatusIn(DEPLOYED)) {
            long active = findingRepository.countByVulnerabilityIdAndStatusIn(p.getVulnerability().getId(), FindingService.ACTIVE);
            if (active == 0) {
                retireNow(p, "envanterde düzeltilmiş sürüm görüldü");
            }
        }
    }

    private void retireNow(VirtualPatch p, String why) {
        undeploy(p);
        p.setStatus(VirtualPatchStatus.RETIRED);
        p.setRetiredAt(Instant.now());
        patchRepository.save(p);
        notificationService.send("VIRTUAL_PATCH", "Sanal yama kaldırıldı: " + p.getRuleName(), p.getVulnerability().getId() + ": " + why);
    }

    // ---------------------------------------------------------------- test kapısı

    /** Raporu döner: passed, schema {ok, error}, tests (RuleTestRunner raporu), replay {files, lines, hits, samples}, warnings. */
    Map<String, Object> gate(VirtualPatch p) {
        Map<String, Object> report = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        report.put("at", Instant.now().toString());
        RuleService.Loaded loaded = ruleService.current();
        Map<String, String> files = new HashMap<>(loaded == null ? Map.of() : loaded.files());
        String path = RuleLoader.VIRTUAL_PATCHES_DIR + p.getRuleName() + ".yaml";
        files.put(path, p.getYaml());
        RuleSet set;
        try {
            set = RuleLoader.fromFiles(files);
            report.put("schema", Map.of("ok", true));
        } catch (RuntimeException e) {
            report.put("schema", Map.of("ok", false, "error", e.getMessage()));
            report.put("passed", false);
            report.put("warnings", warnings);
            return report;
        }
        CompiledDetector d = set.detectors().stream().filter(x -> x.name().equals(p.getRuleName())).findFirst().orElseThrow();
        List<String> cves = ExploitSignals.cves(p.getVulnerability().getAliases(), p.getVulnerability().getId());
        if (!cves.isEmpty() && d.spec().meta().cve().stream().noneMatch(cves::contains)) {
            warnings.add("meta.cve zafiyetin CVE'lerini içermiyor (" + String.join(", ", cves) + ")");
        }
        if (d.spec().action().mode().name().equals("BLOCK")) {
            warnings.add("action.mode block yazılmış; ilk dağıtım yine monitor yapılır");
        }
        RuleTestRunner.Report tests = RuleTestRunner.run(set, "tests/" + path, p.getTestsYaml());
        report.put("tests", tests);
        if (tests.detector() != null && !tests.detector().equals(p.getRuleName())) {
            warnings.add("test dosyasındaki detector adı (" + tests.detector() + ") kural adından farklı");
        }
        report.put("replay", replay(set, p.getRuleName()));
        report.put("warnings", warnings);
        report.put("passed", tests.passed() && p.getRuleName().equals(tests.detector()));
        return report;
    }

    /** security.replay-dir altındaki son 7 günde değişmiş *.log dosyaları (gerçek trafik). Klasör yoksa atlanır. */
    private Map<String, Object> replay(RuleSet set, String ruleName) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (replayDir == null || !Files.isDirectory(replayDir)) {
            r.put("skipped", "security.replay-dir tanımlı değil ya da klasör yok");
            return r;
        }
        Instant since = Instant.now().minus(REPLAY_WINDOW);
        List<String> lines = new ArrayList<>();
        int fileCount = 0;
        try (Stream<Path> s = Files.list(replayDir)) {
            for (Path f : s.filter(x -> x.getFileName().toString().matches(".*\\.log(\\.\\d+)?$")).sorted().toList()) {
                if (Files.getLastModifiedTime(f).toInstant().isBefore(since)) continue;
                fileCount++;
                try (Stream<String> ls = Files.lines(f, StandardCharsets.UTF_8)) {
                    ls.limit(REPLAY_MAX_LINES - lines.size()).forEach(lines::add);
                } catch (java.io.UncheckedIOException e) {
                    // ikili/bozuk satırlı dosya: okunabildiği kadar
                }
                if (lines.size() >= REPLAY_MAX_LINES) break;
            }
        } catch (IOException e) {
            r.put("skipped", "okunamadı: " + e.getMessage());
            return r;
        }
        List<String> hits = RuleTestRunner.replay(set, ruleName, lines);
        r.put("files", fileCount);
        r.put("lines", lines.size());
        r.put("hits", hits.size());
        r.put("samples", hits.stream().limit(REPLAY_SAMPLES).map(l -> l.length() > 300 ? l.substring(0, 300) + "…" : l).toList());
        return r;
    }

    // ---------------------------------------------------------------- dosyalar

    private void deploy(VirtualPatch p, String mode) {
        String yaml = withMode(p.getYaml(), mode);
        p.setYaml(yaml);
        Path rules = ruleService.rulesDir();
        write(rules.resolve(RuleLoader.VIRTUAL_PATCHES_DIR + p.getRuleName() + ".yaml"), yaml);
        write(rules.resolve("tests/virtual-patches/" + p.getRuleName() + ".yaml"), p.getTestsYaml());
        String error = ruleService.reload();
        if (error != null) {
            throw new ValidationException(MessageType.INVALID_RULES, "Kural seti yüklenemedi, yama dağıtılmadı: " + error);
        }
        ColorLogger.success("Sanal yama dağıtıldı (" + mode + "): " + p.getRuleName() + " — Agent'lar sıradaki heartbeat'te alacak");
    }

    private void undeploy(VirtualPatch p) {
        if (p.getRuleName() == null) return;
        boolean wasEnforced = p.getStatus() == VirtualPatchStatus.ENFORCE;
        Path rules = ruleService.rulesDir();
        try {
            boolean removed = Files.deleteIfExists(rules.resolve(RuleLoader.VIRTUAL_PATCHES_DIR + p.getRuleName() + ".yaml"));
            Files.deleteIfExists(rules.resolve("tests/virtual-patches/" + p.getRuleName() + ".yaml"));
            if (removed) ruleService.reload();
        } catch (IOException e) {
            throw new IllegalStateException("Sanal yama dosyası silinemedi: " + e.getMessage(), e);
        }
        if (wasEnforced) {
            findingService.markVirtuallyPatched(p.getVulnerability().getId(), false);
        }
    }

    private static void write(Path target, String content) {
        try {
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling("." + target.getFileName() + ".tmp");
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new IllegalStateException(target + " yazılamadı: " + e.getMessage(), e);
        }
    }

    /** action.mode değerini değiştirir; şemada mode yalnız action içinde geçer. */
    static String withMode(String yaml, String mode) {
        Matcher m = MODE.matcher(yaml);
        if (!m.find()) throw new ValidationException(MessageType.INVALID_VIRTUAL_PATCH, "YAML'da action.mode bulunamadı");
        if (m.find()) throw new ValidationException(MessageType.INVALID_VIRTUAL_PATCH, "YAML'da birden fazla mode: satırı var");
        return MODE.matcher(yaml).replaceFirst("$1" + mode);
    }

    // ---------------------------------------------------------------- yardımcılar

    private static String ruleNameOf(String yaml) {
        Matcher m = NAME.matcher(yaml);
        if (!m.find()) {
            throw new ValidationException(MessageType.INVALID_VIRTUAL_PATCH, "YAML'da 'name: <ad>' satırı yok (küçük harf, rakam, tire)");
        }
        return m.group(1);
    }

    private static String normalize(String s) {
        String t = s.replace("\r\n", "\n");
        return t.endsWith("\n") ? t : t + "\n";
    }

    private VirtualPatch load(Long id) {
        return patchRepository.findWithVulnerabilityById(id)
                .orElseThrow(() -> new ResourceNotFoundException(MessageType.VIRTUAL_PATCH_NOT_FOUND, "Sanal yama " + id + " yok"));
    }

    private static void requireStatus(VirtualPatch p, VirtualPatchStatus... allowed) {
        for (VirtualPatchStatus s : allowed) {
            if (p.getStatus() == s) return;
        }
        throw new ValidationException(MessageType.VIRTUAL_PATCH_STATE_CONFLICT,
                "Bu işlem " + List.of(allowed) + " durumunda yapılabilir; yama şu an " + p.getStatus());
    }

    private static void requireAdmin(boolean admin) {
        if (!admin) throw new ForbiddenException(MessageType.ACCESS_DENIED, "Sanal yama onayı ve modu yalnız ADMIN içindir");
    }

    private DtoVirtualPatch dto(VirtualPatch p) {
        return DtoVirtualPatch.from(p, p.getRuleName() == null ? 0 : eventsRepository.countByRule(p.getRuleName()));
    }
}
