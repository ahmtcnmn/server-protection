package com.ahmtcnmn.manager.model;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Bir Agent'ın bir andaki yazılım envanteri (Madde 17.3). Yazılımlar software_items'ta (snapshot_id ile; tek yönlü ilişki).
 * Agent başına son 30 snapshot tutulur. matchedAt: zafiyet eşleştirmesi yapıldı (null → sırada).
 */
@Entity
@Table(name = "inventory_snapshots", indexes = @Index(name = "idx_inventory_agent", columnList = "agent_id, received_at"))
@Getter
@Setter
@NoArgsConstructor
public class InventorySnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "agent_id", nullable = false)
    private Agent agent;

    @Column(nullable = false, length = 64)
    private String hash;

    // /etc/os-release (ID, VERSION_ID, VERSION_CODENAME, PRETTY_NAME); Linux dışında boş
    @Column(name = "os_id", length = 32)
    private String osId;

    @Column(name = "os_version_id", length = 32)
    private String osVersionId;

    @Column(name = "os_codename", length = 32)
    private String osCodename;

    @Column(name = "os_pretty_name", length = 128)
    private String osPrettyName;

    @Column(name = "item_count", nullable = false)
    private int itemCount;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "matched_at")
    private Instant matchedAt;
}
