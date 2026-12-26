package com.ahmtcnmn.manager.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Giriş korumasının global ayarı (tek satır, id = 1; Madde 18c kullanıcı kararı: deneme hakkı global).
 * maxAttempts login-bruteforce kuralının eşiği olarak kullanılır (pencere kuralın kendi window'u).
 */
@Entity
@Table(name = "login_settings")
@Getter
@Setter
@NoArgsConstructor
public class LoginSettings {

    public static final long ID = 1L;

    @Id
    private Long id;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;
}
