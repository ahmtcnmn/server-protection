package com.ahmtcnmn.manager.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ahmtcnmn.manager.Libs.ColorLogger;
import com.ahmtcnmn.manager.Libs.IpValues;
import com.ahmtcnmn.manager.common.exception.MessageType;
import com.ahmtcnmn.manager.common.exceptionController.ResourceNotFoundException;
import com.ahmtcnmn.manager.common.exceptionController.ValidationException;
import com.ahmtcnmn.manager.dto.TrustedIp.DtoTrustedIpRequest;
import com.ahmtcnmn.manager.dto.TrustedIp.DtoTrustedIpResponse;
import com.ahmtcnmn.manager.model.TrustedIp;
import com.ahmtcnmn.manager.repository.TrustedIpRepository;

import lombok.RequiredArgsConstructor;

/**
 * Kısmi güven yönetimi (Madde 18b). Aynı IP yeniden güvenilirse kayıt yenilenir, süre uzar (kısalmaz).
 * Mevcut banları kaldırmaz: kısmi güven yalnız bundan sonraki yumuşak kural kararlarını etkiler; ban panelden Unblock ile kalkar.
 */
@Service
@RequiredArgsConstructor
public class TrustedIpService {

    static final Duration DEFAULT_DURATION = Duration.ofHours(24);
    static final Duration MAX_DURATION = Duration.ofDays(7);

    private final TrustedIpRepository trustedIpRepository;
    private final TrustedIpCache trustedIpCache;

    @Transactional(readOnly = true)
    public List<DtoTrustedIpResponse> list() {
        Instant now = Instant.now();
        return trustedIpRepository.findAllByOrderByExpiresAtDesc().stream()
                .filter(t -> t.getExpiresAt().isAfter(now))
                .map(DtoTrustedIpResponse::from)
                .toList();
    }

    @Transactional
    public DtoTrustedIpResponse addManual(DtoTrustedIpRequest request, String username) {
        String ip = validateSingleIp(request.ip());
        Duration duration = request.durationHours() == null ? DEFAULT_DURATION : Duration.ofHours(request.durationHours());
        String reason = request.reason() == null || request.reason().isBlank() ? null : request.reason().trim();
        return DtoTrustedIpResponse.from(trust(ip, duration, TrustedIp.Source.MANUAL, reason, username));
    }

    /** Panel ve (18d'de) doğru giriş için ortak yol. */
    @Transactional
    public TrustedIp trust(String ip, Duration duration, TrustedIp.Source source, String reason, String by) {
        if (duration.isNegative() || duration.isZero() || duration.compareTo(MAX_DURATION) > 0) {
            throw new ValidationException(MessageType.INVALID_TRUSTED_IP, "Süre 0 ile 7 gün arasında olmalı");
        }
        Instant now = Instant.now();
        Instant until = now.plus(duration);
        TrustedIp t = trustedIpRepository.findByIp(ip).orElseGet(TrustedIp::new);
        boolean extended = t.getId() != null;
        if (!extended || t.getExpiresAt().isBefore(until)) {
            t.setExpiresAt(until);
        }
        t.setIp(ip);
        t.setSource(source);
        t.setReason(reason);
        t.setCreatedBy(by);
        t.setCreatedAt(now);
        trustedIpRepository.save(t);
        trustedIpCache.refresh();
        ColorLogger.info("Kısmi güven " + (extended ? "yenilendi: " : "verildi: ") + ip + " (" + source + ", " + by
                + ", bitiş " + t.getExpiresAt() + ")");
        return t;
    }

    @Transactional
    public void remove(Long id, String username) {
        TrustedIp t = trustedIpRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(MessageType.TRUSTED_IP_NOT_FOUND, "Güvenilir IP ID: " + id));
        trustedIpRepository.delete(t);
        trustedIpCache.refresh();
        ColorLogger.info("Kısmi güven kaldırıldı: " + t.getIp() + " (" + username + ")");
    }

    /** Yalnız tek IP: aralığa (CIDR) kısmi güven verilmez, CGNAT'ta tüm aralık güvenilmiş olurdu. */
    public static String validateSingleIp(String value) {
        String ip;
        try {
            ip = IpValues.validate(value);
        } catch (IllegalArgumentException e) {
            throw new ValidationException(MessageType.INVALID_TRUSTED_IP, e.getMessage());
        }
        if (ip.contains("/")) {
            throw new ValidationException(MessageType.INVALID_TRUSTED_IP, "Kısmi güven yalnız tek IP'ye verilir, aralık (CIDR) olmaz");
        }
        return ip;
    }
}
