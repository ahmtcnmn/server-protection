package com.ahmtcnmn.agent.Dto.LoginProtection;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Manager'dan gelen giriş koruması ayarı (GET /api/agent/login-protection; Madde 18d). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DtoAgentLoginConfig(String version, List<Site> sites) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Site(String serverName, boolean enabled, List<String> paths, List<User> users, List<String> fixedIps,
                       int rememberDays) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record User(String username, String passwordHash) {}
}
