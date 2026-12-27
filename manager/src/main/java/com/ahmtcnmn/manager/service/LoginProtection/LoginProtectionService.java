package com.ahmtcnmn.manager.service.LoginProtection;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ahmtcnmn.manager.Libs.ColorLogger;
import com.ahmtcnmn.manager.Libs.IpValues;
import com.ahmtcnmn.manager.Libs.Sha512Crypt;
import com.ahmtcnmn.manager.common.exception.MessageType;
import com.ahmtcnmn.manager.common.exceptionController.AgentNotFoundException;
import com.ahmtcnmn.manager.common.exceptionController.DuplicateResourceException;
import com.ahmtcnmn.manager.common.exceptionController.ResourceNotFoundException;
import com.ahmtcnmn.manager.common.exceptionController.ValidationException;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginConfig;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginStatus;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginSuccess;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginFixedIpRequest;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginSiteRequest;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginSiteResponse;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginUserRequest;
import com.ahmtcnmn.manager.model.Agent;
import com.ahmtcnmn.manager.model.LoginFixedIp;
import com.ahmtcnmn.manager.model.LoginSite;
import com.ahmtcnmn.manager.model.LoginUser;
import com.ahmtcnmn.manager.repository.AgentRepository;
import com.ahmtcnmn.manager.repository.LoginFixedIpRepository;
import com.ahmtcnmn.manager.repository.LoginSiteRepository;
import com.ahmtcnmn.manager.repository.LoginUserRepository;
import com.ahmtcnmn.manager.model.TrustedIp;
import com.ahmtcnmn.manager.service.TrustedIpService;

import lombok.RequiredArgsConstructor;

/**
 * Giriş koruması ayarları (Madde 18c). Bu alanlar 18d'de Agent'ın sabit şablonla yazacağı nginx parçasına ve htpasswd
 * dosyasına girer: Manager ele geçirilse bile keyfi nginx ayarı yazdırılamasın diye her alan burada dar bir karakter
 * kümesiyle doğrulanır (Agent da aynı kontrolü ayrıca yapacak).
 */
@Service
@RequiredArgsConstructor
public class LoginProtectionService {

    /** WordPress şablonu. /wp-admin/admin-ajax.php sitenin açık kısmı da kullandığı için her zaman hariç. */
    public static final List<String> WORDPRESS_PATHS = List.of("/wp-login.php", "/wp-admin/");
    public static final String ALWAYS_EXCLUDED = "/wp-admin/admin-ajax.php";

    private static final Pattern SERVER_NAME =
            Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$");
    // nginx location'a girecek: boşluk, ; { } " ' $ \ # ve kontrol karakteri yok
    private static final Pattern PATH = Pattern.compile("^/[A-Za-z0-9._~/-]{0,200}$");
    // ':' htpasswd ayırıcısı; boşluk ve '-' log'da 'kullanıcı yok' ile karışır (18a)
    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9._@]([A-Za-z0-9._@-]{0,31})$");
    static final int MIN_PASSWORD = 10;
    static final int MAX_PASSWORD = 128;

    private final LoginSiteRepository siteRepository;
    private final LoginUserRepository userRepository;
    private final LoginFixedIpRepository fixedIpRepository;
    private final AgentRepository agentRepository;
    private final LoginProtectionStatusStore statusStore;
    private final TrustedIpService trustedIpService;

    // ---------------------------------------------------------------- site

    @Transactional(readOnly = true)
    public List<DtoLoginSiteResponse> list() {
        return siteRepository.findAllByOrderByServerNameAsc().stream().map(this::toResponse).toList();
    }

    @Transactional
    public DtoLoginSiteResponse create(DtoLoginSiteRequest r, String by) {
        Agent agent = agentRepository.findById(r.agentId())
                .orElseThrow(() -> new AgentNotFoundException(MessageType.AGENT_NOT_FOUND, "Agent ID: " + r.agentId()));
        String serverName = validateServerName(r.serverName());
        if (siteRepository.existsByAgentIdAndServerName(agent.getId(), serverName)) {
            throw new DuplicateResourceException(MessageType.LOGIN_SITE_EXISTS, serverName + " bu Agent'ta zaten var");
        }
        LoginSite s = new LoginSite();
        s.setAgent(agent);
        s.setServerName(serverName);
        s.setCreatedAt(Instant.now());
        apply(s, r);
        // Yeni site kullanıcısız olduğu için kapalı başlar: açılınca herkes kilitlenmesin
        if (s.isEnabled()) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION,
                    "Site kapalı eklenir; önce kullanıcı ya da sabit IP ekleyip sonra açın");
        }
        siteRepository.save(s);
        ColorLogger.info("Giriş koruması sitesi eklendi: " + serverName + " (" + agent.getHostname() + ", " + by + ")");
        return toResponse(s);
    }

    @Transactional
    public DtoLoginSiteResponse update(Long id, DtoLoginSiteRequest r, String by) {
        LoginSite s = site(id);
        if (!s.getAgent().getId().equals(r.agentId()) || !s.getServerName().equals(validateServerName(r.serverName()))) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION,
                    "Agent ve server_name değiştirilemez; siteyi silip yeniden ekleyin");
        }
        apply(s, r);
        if (s.isEnabled() && userRepository.findBySiteIdOrderByUsernameAsc(id).isEmpty()
                && fixedIpRepository.findBySiteIdOrderByValueAsc(id).isEmpty()) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION,
                    "Kullanıcı ya da sabit IP olmadan koruma açılamaz (herkes kilitlenir)");
        }
        siteRepository.save(s);
        ColorLogger.info("Giriş koruması güncellendi: " + s.getServerName() + (s.isEnabled() ? " (açık)" : " (kapalı)") + " (" + by + ")");
        return toResponse(s);
    }

    @Transactional
    public void delete(Long id, String by) {
        LoginSite s = site(id);
        userRepository.deleteBySiteId(id);
        fixedIpRepository.deleteBySiteId(id);
        siteRepository.delete(s);
        ColorLogger.info("Giriş koruması sitesi silindi: " + s.getServerName() + " (" + by + ")");
    }

    private void apply(LoginSite s, DtoLoginSiteRequest r) {
        s.setEnabled(Boolean.TRUE.equals(r.enabled()));
        s.setWordpressTemplate(r.wordpressTemplate() == null || r.wordpressTemplate());
        List<String> extra = validatePaths(r.extraPaths());
        if (!s.isWordpressTemplate() && extra.isEmpty()) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION, "En az bir korunan yol gerekli (şablon ya da elle)");
        }
        s.setExtraPaths(extra.isEmpty() ? null : String.join("\n", extra));
        int remember = r.rememberDays() == null ? 1 : r.rememberDays();
        if (remember != 1 && remember != 7) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION, "Beni hatırla süresi 1 ya da 7 gün olmalı");
        }
        s.setRememberDays(remember);
        s.setUpdatedAt(Instant.now());
    }

    // ---------------------------------------------------------------- kullanıcı

    @Transactional
    public DtoLoginSiteResponse addUser(Long siteId, DtoLoginUserRequest r, String by) {
        LoginSite s = site(siteId);
        String username = validateUsername(r.username());
        if (userRepository.existsBySiteIdAndUsername(siteId, username)) {
            throw new DuplicateResourceException(MessageType.LOGIN_USER_EXISTS, username + " bu sitede zaten var");
        }
        LoginUser u = new LoginUser();
        u.setSite(s);
        u.setUsername(username);
        u.setPasswordHash(Sha512Crypt.hash(validatePassword(r.password())));
        u.setCreatedAt(Instant.now());
        u.setPasswordChangedAt(u.getCreatedAt());
        userRepository.save(u);
        touch(s);
        ColorLogger.info("Giriş koruması kullanıcısı eklendi: " + username + " @ " + s.getServerName() + " (" + by + ")");
        return toResponse(s);
    }

    @Transactional
    public DtoLoginSiteResponse changePassword(Long siteId, Long userId, String password, String by) {
        LoginSite s = site(siteId);
        LoginUser u = userRepository.findByIdAndSiteId(userId, siteId)
                .orElseThrow(() -> new ResourceNotFoundException(MessageType.LOGIN_USER_NOT_FOUND, "Kullanıcı ID: " + userId));
        u.setPasswordHash(Sha512Crypt.hash(validatePassword(password)));
        u.setPasswordChangedAt(Instant.now());
        userRepository.save(u);
        touch(s);
        ColorLogger.info("Giriş koruması parolası değişti: " + u.getUsername() + " @ " + s.getServerName() + " (" + by + ")");
        return toResponse(s);
    }

    @Transactional
    public DtoLoginSiteResponse removeUser(Long siteId, Long userId, String by) {
        LoginSite s = site(siteId);
        LoginUser u = userRepository.findByIdAndSiteId(userId, siteId)
                .orElseThrow(() -> new ResourceNotFoundException(MessageType.LOGIN_USER_NOT_FOUND, "Kullanıcı ID: " + userId));
        if (s.isEnabled() && userRepository.findBySiteIdOrderByUsernameAsc(siteId).size() == 1
                && fixedIpRepository.findBySiteIdOrderByValueAsc(siteId).isEmpty()) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION,
                    "Koruma açıkken son kullanıcı silinemez (herkes kilitlenir); önce korumayı kapatın");
        }
        userRepository.delete(u);
        touch(s);
        ColorLogger.info("Giriş koruması kullanıcısı silindi: " + u.getUsername() + " @ " + s.getServerName() + " (" + by + ")");
        return toResponse(s);
    }

    // ---------------------------------------------------------------- sabit IP

    @Transactional
    public DtoLoginSiteResponse addFixedIp(Long siteId, DtoLoginFixedIpRequest r, String by) {
        LoginSite s = site(siteId);
        String value;
        try {
            value = IpValues.validate(r.value());
        } catch (IllegalArgumentException e) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION, e.getMessage());
        }
        if (fixedIpRepository.existsBySiteIdAndValue(siteId, value)) {
            throw new DuplicateResourceException(MessageType.LOGIN_FIXED_IP_EXISTS, value + " bu sitede zaten var");
        }
        LoginFixedIp f = new LoginFixedIp();
        f.setSite(s);
        f.setValue(value);
        f.setReason(r.reason() == null || r.reason().isBlank() ? null : r.reason().trim());
        f.setCreatedAt(Instant.now());
        fixedIpRepository.save(f);
        touch(s);
        ColorLogger.info("Giriş koruması sabit IP eklendi: " + value + " @ " + s.getServerName() + " (" + by + ")");
        return toResponse(s);
    }

    @Transactional
    public DtoLoginSiteResponse removeFixedIp(Long siteId, Long fixedIpId, String by) {
        LoginSite s = site(siteId);
        LoginFixedIp f = fixedIpRepository.findByIdAndSiteId(fixedIpId, siteId)
                .orElseThrow(() -> new ResourceNotFoundException(MessageType.LOGIN_FIXED_IP_NOT_FOUND, "Sabit IP ID: " + fixedIpId));
        if (s.isEnabled() && userRepository.findBySiteIdOrderByUsernameAsc(siteId).isEmpty()
                && fixedIpRepository.findBySiteIdOrderByValueAsc(siteId).size() == 1) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION,
                    "Koruma açıkken kullanıcı yokken son sabit IP silinemez (herkes kilitlenir)");
        }
        fixedIpRepository.delete(f);
        touch(s);
        ColorLogger.info("Giriş koruması sabit IP silindi: " + f.getValue() + " @ " + s.getServerName() + " (" + by + ")");
        return toResponse(s);
    }

    // ---------------------------------------------------------------- Agent (Madde 18d)

    /** Bu Agent'ın siteleri, Agent'ın uygulayacağı biçimde; sürüm içerikten hesaplanır (aynı içerik → aynı sürüm). */
    @Transactional(readOnly = true)
    public DtoAgentLoginConfig agentConfig(Long agentId) {
        List<DtoAgentLoginConfig.Site> sites = siteRepository.findByAgentId(agentId).stream()
                .sorted(java.util.Comparator.comparing(LoginSite::getServerName))
                .map(s -> new DtoAgentLoginConfig.Site(s.getServerName(), s.isEnabled(), protectedPaths(s),
                        userRepository.findBySiteIdOrderByUsernameAsc(s.getId()).stream()
                                .map(u -> new DtoAgentLoginConfig.User(u.getUsername(), u.getPasswordHash())).toList(),
                        fixedIpRepository.findBySiteIdOrderByValueAsc(s.getId()).stream().map(LoginFixedIp::getValue).toList(),
                        s.getRememberDays()))
                .toList();
        return new DtoAgentLoginConfig(version(sites), sites);
    }

    public void recordStatus(Agent agent, DtoAgentLoginStatus status) {
        LoginProtectionStatusStore.Status previous = statusStore.get(agent.getId());
        statusStore.put(agent.getId(), status);
        boolean changed = previous == null || !java.util.Objects.equals(previous.error(), status.error())
                || !java.util.Objects.equals(previous.appliedVersion(), status.appliedVersion());
        if (changed) {
            if (status.error() != null) {
                ColorLogger.warn("Giriş koruması " + agent.getHostname() + " Agent'ında uygulanamadı: " + status.error());
            } else {
                ColorLogger.info("Giriş koruması " + agent.getHostname() + " Agent'ında uygulandı (sürüm "
                        + cut(status.appliedVersion()) + ")");
            }
        }
    }

    /**
     * Agent korunan yolda doğru giriş gördü: IP kısmi güvenilir olur (siteye ayarlı süre). Site bu Agent'ın ve açık
     * olmalı; Agent başkasının sitesi için güven üretemez.
     */
    @Transactional
    public boolean loginSucceeded(Agent agent, DtoAgentLoginSuccess r) {
        String serverName;
        String ip;
        try {
            serverName = validateServerName(r.serverName());
            ip = TrustedIpService.validateSingleIp(r.ip());
        } catch (ValidationException e) {
            return false;
        }
        LoginSite site = siteRepository.findByAgentId(agent.getId()).stream()
                .filter(s -> s.getServerName().equals(serverName) && s.isEnabled()).findFirst().orElse(null);
        if (site == null) {
            return false;
        }
        trustedIpService.trust(ip, Duration.ofDays(site.getRememberDays()), TrustedIp.Source.LOGIN,
                "Doğru giriş: " + serverName, "agent:" + agent.getHostname());
        return true;
    }

    static String version(List<DtoAgentLoginConfig.Site> sites) {
        StringBuilder sb = new StringBuilder("v1");
        for (DtoAgentLoginConfig.Site s : sites) {
            sb.append('\n').append(s.serverName()).append('|').append(s.enabled()).append('|').append(s.rememberDays())
                    .append('|').append(String.join(",", s.paths())).append('|').append(String.join(",", s.fixedIps()));
            for (DtoAgentLoginConfig.User u : s.users()) sb.append('|').append(u.username()).append(':').append(u.passwordHash());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String cut(String v) {
        return v == null ? "yok" : v.substring(0, Math.min(8, v.length()));
    }

    // ---------------------------------------------------------------- doğrulama (testte doğrudan çağrılır)

    static String validateServerName(String value) {
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (v.endsWith(".")) v = v.substring(0, v.length() - 1);
        if (!SERVER_NAME.matcher(v).matches()) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION, "Geçersiz server_name (ör. lab.example.com): " + value);
        }
        return v;
    }

    static List<String> validatePaths(List<String> paths) {
        if (paths == null) return List.of();
        Set<String> result = new LinkedHashSet<>();
        for (String p : paths) {
            String v = p == null ? "" : p.trim();
            if (v.isEmpty()) continue;
            if (!PATH.matcher(v).matches() || v.contains("..") || v.contains("//")) {
                throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION,
                        "Geçersiz yol (/ ile başlar; harf, rakam, . _ ~ - / içerir; .. ve // olmaz): " + p);
            }
            if (v.equalsIgnoreCase(ALWAYS_EXCLUDED)) {
                throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION,
                        ALWAYS_EXCLUDED + " korunamaz: sitenin açık kısmı da kullanır");
            }
            result.add(v);
        }
        if (result.size() > 20) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION, "En fazla 20 yol");
        }
        return List.copyOf(result);
    }

    static String validateUsername(String value) {
        String v = value == null ? "" : value.trim();
        if (!USERNAME.matcher(v).matches()) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION,
                    "Kullanıcı adı 1–32 karakter; harf, rakam, . _ @ - (boşluk ve : olmaz, - ile başlamaz)");
        }
        return v;
    }

    static String validatePassword(String value) {
        if (value == null || value.length() < MIN_PASSWORD || value.length() > MAX_PASSWORD) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION,
                    "Parola " + MIN_PASSWORD + "–" + MAX_PASSWORD + " karakter olmalı");
        }
        if (value.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
            throw new ValidationException(MessageType.INVALID_LOGIN_PROTECTION, "Parola kontrol karakteri içeremez");
        }
        return value;
    }

    /** nginx'e yazılacak son yol listesi: şablon + elle eklenenler (tekrarsız). */
    public static List<String> protectedPaths(LoginSite s) {
        Set<String> paths = new LinkedHashSet<>();
        if (s.isWordpressTemplate()) paths.addAll(WORDPRESS_PATHS);
        if (s.getExtraPaths() != null) paths.addAll(List.of(s.getExtraPaths().split("\n")));
        return List.copyOf(paths);
    }

    // ---------------------------------------------------------------- yardımcılar

    private LoginSite site(Long id) {
        return siteRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(MessageType.LOGIN_SITE_NOT_FOUND, "Site ID: " + id));
    }

    private void touch(LoginSite s) {
        s.setUpdatedAt(Instant.now());
        siteRepository.save(s);
    }

    private DtoLoginSiteResponse toResponse(LoginSite s) {
        List<DtoLoginSiteResponse.User> users = s.getId() == null ? List.of()
                : userRepository.findBySiteIdOrderByUsernameAsc(s.getId()).stream()
                        .map(u -> new DtoLoginSiteResponse.User(u.getId(), u.getUsername(), u.getCreatedAt(), u.getPasswordChangedAt()))
                        .toList();
        List<DtoLoginSiteResponse.FixedIp> ips = s.getId() == null ? List.of()
                : fixedIpRepository.findBySiteIdOrderByValueAsc(s.getId()).stream()
                        .map(f -> new DtoLoginSiteResponse.FixedIp(f.getId(), f.getValue(), f.getReason(), f.getCreatedAt()))
                        .toList();
        List<String> extra = s.getExtraPaths() == null ? List.of() : new ArrayList<>(List.of(s.getExtraPaths().split("\n")));
        String[] state = applyState(s);
        return new DtoLoginSiteResponse(s.getId(), s.getAgent().getId(), s.getAgent().getHostname(), s.getServerName(),
                s.isEnabled(), s.isWordpressTemplate(), extra, protectedPaths(s), s.getRememberDays(), users, ips,
                s.getCreatedAt(), s.getUpdatedAt(), state[0], state[1]);
    }

    private String[] applyState(LoginSite s) {
        if (s.getId() == null) return new String[]{"UNKNOWN", null};
        LoginProtectionStatusStore.Status st = statusStore.get(s.getAgent().getId());
        if (st == null) return new String[]{"UNKNOWN", "Agent henüz durum bildirmedi"};
        String current = agentConfig(s.getAgent().getId()).version();
        if (current.equals(st.attemptedVersion()) && st.error() != null) return new String[]{"ERROR", st.error()};
        if (!current.equals(st.appliedVersion())) return new String[]{"PENDING", "Agent sıradaki heartbeat'te uygulayacak"};
        if (st.missingInclude().contains(s.getServerName())) {
            return new String[]{"NO_INCLUDE", "nginx vhost'unda include satırı yok: koruma devrede değil"};
        }
        return new String[]{"APPLIED", null};
    }
}
