package com.ahmtcnmn.manager.dto.TrustedIp;

import java.time.Instant;

import com.ahmtcnmn.manager.model.TrustedIp;

public record DtoTrustedIpResponse(
    Long id,
    String ip,
    String source,
    String reason,
    String createdBy,
    Instant createdAt,
    Instant expiresAt
) {
    public static DtoTrustedIpResponse from(TrustedIp t) {
        return new DtoTrustedIpResponse(t.getId(), t.getIp(), t.getSource().name(), t.getReason(), t.getCreatedBy(),
                t.getCreatedAt(), t.getExpiresAt());
    }
}
