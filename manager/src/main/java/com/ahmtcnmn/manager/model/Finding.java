package com.ahmtcnmn.manager.model;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Bir Agent'taki bir yazılımın bir zafiyetten etkilenmesi (Madde 17.4). Aynı (agent, zafiyet, ekosistem, paket, yol)
 * için tek kayıt: eşleştirme her turda günceller, envanterde artık etkilenen sürüm yoksa FIXED yapar.
 * packageName: zafiyet verisinin kullandığı ad (Ubuntu'da kaynak paket). binaries: o kaynak paketten kurulu ikili paketler
 * (önerilen apt komutu için). fixedVersion: düzeltilmiş ilk sürüm (bilinmiyorsa null).
 */
@Entity
@Table(name = "findings",
        uniqueConstraints = @UniqueConstraint(name = "uk_finding", columnNames = {"agent_id", "vulnerability_id", "ecosystem", "package_name", "path_key"}),
        indexes = {@Index(name = "idx_finding_status", columnList = "status, priority")})
@Getter
@Setter
@NoArgsConstructor
public class Finding {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "agent_id", nullable = false)
    private Agent agent;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vulnerability_id", nullable = false)
    private Vulnerability vulnerability;

    @Column(nullable = false, length = 32)
    private String ecosystem;

    @Column(name = "package_name", nullable = false, length = 128)
    private String packageName;

    @Column(length = 512)
    private String binaries;

    @Column(name = "installed_version", nullable = false, length = 128)
    private String installedVersion;

    @Column(name = "fixed_version", length = 128)
    private String fixedVersion;

    // Benzersizlik için boş olmayan yol ("" = yolu olmayan dpkg paketi)
    @Column(name = "path_key", nullable = false, length = 255)
    private String pathKey;

    @Column(nullable = false)
    private boolean exposed;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4)
    private FindingPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FindingStatus status;

    @Column(name = "first_seen", nullable = false)
    private Instant firstSeen;

    @Column(name = "last_seen", nullable = false)
    private Instant lastSeen;

    @Column(name = "closed_at")
    private Instant closedAt;

    // P1 bildirimi gönderildi (tekrar gönderilmesin)
    @Column(name = "notified_at")
    private Instant notifiedAt;
}
