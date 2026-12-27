package com.ahmtcnmn.manager.dto.LoginProtection;

import java.time.Instant;
import java.util.List;

/** Parola hash'i bu yanıtta yoktur. protectedPaths: şablon + elle eklenenler (nginx'e yazılacak son liste). */
public record DtoLoginSiteResponse(
    Long id,
    Long agentId,
    String agentHostname,
    String serverName,
    boolean enabled,
    boolean wordpressTemplate,
    List<String> extraPaths,
    List<String> protectedPaths,
    int rememberDays,
    List<User> users,
    List<FixedIp> fixedIps,
    Instant createdAt,
    Instant updatedAt,
    // Agent'taki durum (Madde 18d): UNKNOWN, PENDING, APPLIED, NO_INCLUDE, ERROR
    String applyState,
    String applyMessage
) {
    public record User(Long id, String username, Instant createdAt, Instant passwordChangedAt) {}

    public record FixedIp(Long id, String value, String reason, Instant createdAt) {}
}
