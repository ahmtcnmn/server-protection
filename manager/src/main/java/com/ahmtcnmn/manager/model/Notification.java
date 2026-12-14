package com.ahmtcnmn.manager.model;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Kuruma giden bildirim (Madde 17.5): P1 bulgu anında (FINDING_P1), açık bulguların günlük özeti (DAILY_SUMMARY),
 * sanal yama olayları (VIRTUAL_PATCH). channels: gönderildiği kanallar (log, webhook); delivered: en az bir dış kanal başarılı.
 */
@Entity
@Table(name = "notifications")
@Getter
@Setter
@NoArgsConstructor
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 24)
    private String type;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String body;

    @Column(length = 64)
    private String channels;

    @Column(nullable = false)
    private boolean delivered;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
