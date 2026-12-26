package com.ahmtcnmn.manager.service.LoginProtection;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.ahmtcnmn.manager.model.LoginSettings;
import com.ahmtcnmn.manager.repository.LoginSettingsRepository;

import lombok.RequiredArgsConstructor;

/**
 * Global deneme hakkının bellekteki kopyası (her olayda DB'ye gidilmesin). Satır yoksa varsayılan 3
 * (Madde 18 kararı). login-bruteforce kuralının YAML'daki eşiği yerine bu değer kullanılır.
 */
@Component
@RequiredArgsConstructor
public class LoginSettingsCache {

    public static final int DEFAULT_MAX_ATTEMPTS = 3;
    /** Eşiği panelden ayarlanan kural (kuralın adı; tespit mantığı YAML'da kalır). */
    public static final String LOGIN_RULE = "login-bruteforce";

    private final LoginSettingsRepository repository;

    private volatile int maxAttempts = DEFAULT_MAX_ATTEMPTS;

    @EventListener(ApplicationReadyEvent.class)
    public void load() {
        maxAttempts = repository.findById(LoginSettings.ID).map(LoginSettings::getMaxAttempts).orElse(DEFAULT_MAX_ATTEMPTS);
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    /** Kuralın eşiği: login-bruteforce için panel ayarı, diğerleri için kuralın kendi eşiği. */
    public int thresholdFor(String rule, int ruleThreshold) {
        return LOGIN_RULE.equals(rule) ? maxAttempts : ruleThreshold;
    }

    @Transactional
    public int update(int value) {
        LoginSettings s = repository.findById(LoginSettings.ID).orElseGet(() -> {
            LoginSettings n = new LoginSettings();
            n.setId(LoginSettings.ID);
            return n;
        });
        s.setMaxAttempts(value);
        repository.save(s);
        maxAttempts = value;
        return value;
    }
}
