package com.ahmtcnmn.manager.service.LoginProtection;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginStatus;

/**
 * Agent'ların son uygulama durumu (bellekte; Manager yeniden başlayınca Agent bir sonraki denemede yeniden bildirir).
 * Şema değişikliği gerektirmesin diye DB'ye yazılmaz.
 */
@Component
public class LoginProtectionStatusStore {

    public record Status(String appliedVersion, String attemptedVersion, String error, List<String> missingInclude, Instant at) {}

    private final Map<Long, Status> byAgent = new ConcurrentHashMap<>();

    public void put(Long agentId, DtoAgentLoginStatus s) {
        byAgent.put(agentId, new Status(s.appliedVersion(), s.attemptedVersion(), s.error(),
                s.missingInclude() == null ? List.of() : List.copyOf(s.missingInclude()), Instant.now()));
    }

    public Status get(Long agentId) {
        return byAgent.get(agentId);
    }
}
