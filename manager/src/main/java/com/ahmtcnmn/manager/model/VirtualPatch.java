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
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Bir zafiyet için sanal yama (Madde 17.6). ruleName: YAML'daki name (dosya rules/virtual-patches/&lt;ruleName&gt;.yaml).
 * testReport: son test kapısı sonucu (JSON). Zaman damgaları TÜBİTAK H4 ölçütü için: koruma başlama süresi = duyuru (announcedAt)
 * → monitor'da dağıtım (deployedAt); engelleme başlama süresi = duyuru → enforcedAt.
 * createdBy: MANUAL / AI_MANUAL (kullanıcı asistana yazdırıp yapıştırdı) / AI_API (Manager LLM'den aldı).
 */
@Entity
@Table(name = "virtual_patches")
@Getter
@Setter
@NoArgsConstructor
public class VirtualPatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vulnerability_id", nullable = false)
    private Vulnerability vulnerability;

    @Column(name = "rule_name", length = 64)
    private String ruleName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private VirtualPatchStatus status;

    @Column(columnDefinition = "TEXT")
    private String yaml;

    @Column(name = "tests_yaml", columnDefinition = "TEXT")
    private String testsYaml;

    @Column(name = "test_report", columnDefinition = "TEXT")
    private String testReport;

    @Column(name = "created_by", length = 16)
    private String createdBy;

    @Column(name = "requested_by", length = 64)
    private String requestedBy;

    @Column(name = "approved_by", length = 64)
    private String approvedBy;

    @Column(name = "reject_reason", length = 512)
    private String rejectReason;

    @Column(name = "announced_at")
    private Instant announcedAt;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "drafted_at")
    private Instant draftedAt;

    @Column(name = "tested_at")
    private Instant testedAt;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "deployed_at")
    private Instant deployedAt;

    @Column(name = "enforced_at")
    private Instant enforcedAt;

    @Column(name = "retired_at")
    private Instant retiredAt;
}
