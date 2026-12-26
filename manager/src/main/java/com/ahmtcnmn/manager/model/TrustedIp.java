package com.ahmtcnmn.manager.model;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Kısmi güvenilir IP (Madde 18b). Allowlist DEĞİL: yalnız action.skipTrusted: true olan kurallar (tarama, giriş
 * denemesi, anomali) bu IP için karar üretmez; SQLi, scan-rce ve sanal yamalar yine banlar (CGNAT'ta aynı IP'yi
 * paylaşan saldırgan, çalınmış parola). Her zaman süreli; tek IP (aralık yok).
 * source: MANUAL panelden, LOGIN Agent'ın koruduğu yolda doğru giriş (Madde 18d).
 */
@Entity
@Table(name = "trusted_ip")
@Getter
@Setter
@NoArgsConstructor
public class TrustedIp {

    public enum Source { MANUAL, LOGIN }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ip", nullable = false, unique = true, length = 64)
    private String ip;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Source source;

    private String reason;

    @Column(name = "created_by", nullable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}
