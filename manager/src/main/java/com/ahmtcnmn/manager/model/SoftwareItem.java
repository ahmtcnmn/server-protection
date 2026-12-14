package com.ahmtcnmn.manager.model;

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
 * Envanterdeki bir yazılım. ecosystem: YAML adı (ubuntu, wordpress-plugin, npm...). sourceName: Debian/Ubuntu kaynak paketi.
 * path: WordPress kökü ya da lockfile; exposed: internetten erişilebilir.
 */
@Entity
@Table(name = "software_items", indexes = @Index(name = "idx_software_snapshot", columnList = "snapshot_id"))
@Getter
@Setter
@NoArgsConstructor
public class SoftwareItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "snapshot_id", nullable = false)
    private InventorySnapshot snapshot;

    @Column(nullable = false, length = 32)
    private String ecosystem;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(name = "source_name", length = 128)
    private String sourceName;

    @Column(nullable = false, length = 128)
    private String version;

    @Column(length = 512)
    private String path;

    @Column(nullable = false)
    private boolean exposed;
}
