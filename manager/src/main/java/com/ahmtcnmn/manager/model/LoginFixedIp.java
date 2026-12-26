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

/** Korunan yollara parolasız giren sabit IP/CIDR (Madde 18c; nginx "satisfy any; allow <ip>"). */
@Entity
@Table(name = "login_fixed_ip", uniqueConstraints = @UniqueConstraint(columnNames = {"site_id", "ip_value"}))
@Getter
@Setter
@NoArgsConstructor
public class LoginFixedIp {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "site_id", nullable = false)
    private LoginSite site;

    @Column(name = "ip_value", nullable = false, length = 64)
    private String value;

    private String reason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
