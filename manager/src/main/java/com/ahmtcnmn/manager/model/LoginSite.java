package com.ahmtcnmn.manager.model;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Giriş koruması açılacak site (Madde 18c): bir Agent'ın sunucusundaki nginx server_name'i.
 * Korunan yollar = WordPress şablonu (wordpressTemplate) + extraPaths (satır satır); /wp-admin/admin-ajax.php her zaman
 * hariçtir. Agent bu ayardan sabit şablonla nginx parçası ve htpasswd dosyası yazar (Madde 18d).
 */
@Entity
@Table(name = "login_site", uniqueConstraints = @UniqueConstraint(columnNames = {"agent_id", "server_name"}))
@Getter
@Setter
@NoArgsConstructor
public class LoginSite {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "agent_id", nullable = false)
    private Agent agent;

    @Column(name = "server_name", nullable = false, length = 253)
    private String serverName;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "wordpress_template", nullable = false)
    private boolean wordpressTemplate;

    // Elle eklenen yollar, satır başına bir yol (doğrulanmış: /, harf, rakam, . _ ~ - /)
    @Column(name = "extra_paths", length = 4096)
    private String extraPaths;

    // Doğru girişten sonra kısmi güven süresi (1 ya da 7 gün; Madde 18b/18d)
    @Column(name = "remember_days", nullable = false)
    private int rememberDays;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
