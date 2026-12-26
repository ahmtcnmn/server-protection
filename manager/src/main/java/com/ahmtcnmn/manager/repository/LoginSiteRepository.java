package com.ahmtcnmn.manager.repository;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.ahmtcnmn.manager.model.LoginSite;

public interface LoginSiteRepository extends JpaRepository<LoginSite, Long> {

    @EntityGraph(attributePaths = "agent")
    List<LoginSite> findAllByOrderByServerNameAsc();

    boolean existsByAgentIdAndServerName(Long agentId, String serverName);

    List<LoginSite> findByAgentId(Long agentId);
}
