package com.ahmtcnmn.manager.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ahmtcnmn.manager.model.TrustedIp;

public interface TrustedIpRepository extends JpaRepository<TrustedIp, Long> {

    List<TrustedIp> findAllByOrderByExpiresAtDesc();

    Optional<TrustedIp> findByIp(String ip);

    List<TrustedIp> findByExpiresAtBefore(Instant now);
}
