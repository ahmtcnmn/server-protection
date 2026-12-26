package com.ahmtcnmn.manager.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.ahmtcnmn.manager.Libs.ColorLogger;
import com.ahmtcnmn.manager.model.TrustedIp;
import com.ahmtcnmn.manager.repository.TrustedIpRepository;

import lombok.RequiredArgsConstructor;

/**
 * Kısmi güvenilir IP'lerin bellekteki kopyası (Madde 18b): eşik her aşıldığında DB'ye gidilmesin.
 * Ekleme/silmede TrustedIpService yeniler; süresi dolanlar dakikada bir silinir. Süresi dolmuş ama henüz silinmemiş
 * kayıt güvenilir sayılmaz.
 */
@Component
@RequiredArgsConstructor
public class TrustedIpCache {

    private final TrustedIpRepository trustedIpRepository;

    private volatile Map<String, Instant> expiresByIp = Map.of();

    @EventListener(ApplicationReadyEvent.class)
    public void load() {
        refresh();
    }

    public void refresh() {
        expiresByIp = trustedIpRepository.findAll().stream()
                .collect(Collectors.toUnmodifiableMap(TrustedIp::getIp, TrustedIp::getExpiresAt, (a, b) -> a.isAfter(b) ? a : b));
    }

    /** IP şu an kısmi güvenilir mi? (tam eşitlik: kayıtlar tek IP, aralık yok) */
    public boolean isTrusted(String ip, Instant now) {
        if (ip == null) return false;
        Instant until = expiresByIp.get(ip.trim());
        return until != null && until.isAfter(now);
    }

    @Scheduled(fixedRate = 60000)
    @Transactional
    public void removeExpired() {
        List<TrustedIp> expired = trustedIpRepository.findByExpiresAtBefore(Instant.now());
        if (expired.isEmpty()) return;
        trustedIpRepository.deleteAll(expired);
        expired.forEach(t -> ColorLogger.info("Kısmi güven süresi doldu: " + t.getIp()));
        refresh();
    }
}
