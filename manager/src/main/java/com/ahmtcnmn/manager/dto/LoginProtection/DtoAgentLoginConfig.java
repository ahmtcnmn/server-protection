package com.ahmtcnmn.manager.dto.LoginProtection;

import java.util.List;

/**
 * Agent'ın uygulayacağı giriş koruması ayarı (GET /api/agent/login-protection; Madde 18d). Yalnız bu Agent'ın siteleri.
 * Kapalı siteler de gelir (Agent onların nginx parçasını boşaltır). passwordHash yalnız $6$ biçiminde.
 * version: içeriğin SHA-256'sı; heartbeat'te Agent'ın uyguladığıyla karşılaştırılır.
 */
public record DtoAgentLoginConfig(String version, List<Site> sites) {

    public record Site(String serverName, boolean enabled, List<String> paths, List<User> users, List<String> fixedIps,
                       int rememberDays) {}

    public record User(String username, String passwordHash) {}
}
