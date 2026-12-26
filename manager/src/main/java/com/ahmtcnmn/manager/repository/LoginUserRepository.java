package com.ahmtcnmn.manager.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ahmtcnmn.manager.model.LoginUser;

public interface LoginUserRepository extends JpaRepository<LoginUser, Long> {

    List<LoginUser> findBySiteIdOrderByUsernameAsc(Long siteId);

    boolean existsBySiteIdAndUsername(Long siteId, String username);

    Optional<LoginUser> findByIdAndSiteId(Long id, Long siteId);

    void deleteBySiteId(Long siteId);
}
