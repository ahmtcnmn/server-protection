package com.ahmtcnmn.manager.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ahmtcnmn.manager.model.LoginFixedIp;

public interface LoginFixedIpRepository extends JpaRepository<LoginFixedIp, Long> {

    List<LoginFixedIp> findBySiteIdOrderByValueAsc(Long siteId);

    boolean existsBySiteIdAndValue(Long siteId, String value);

    Optional<LoginFixedIp> findByIdAndSiteId(Long id, Long siteId);

    void deleteBySiteId(Long siteId);
}
