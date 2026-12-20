package com.ahmtcnmn.manager.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ahmtcnmn.manager.model.Finding;
import com.ahmtcnmn.manager.model.FindingStatus;

public interface FindingRepository extends JpaRepository<Finding, Long>, JpaSpecificationExecutor<Finding> {

    @EntityGraph(attributePaths = "vulnerability")
    List<Finding> findByAgentId(Long agentId);

    @EntityGraph(attributePaths = {"vulnerability", "agent"})
    List<Finding> findByStatusIn(Collection<FindingStatus> statuses);

    @EntityGraph(attributePaths = {"vulnerability", "agent"})
    List<Finding> findByVulnerabilityId(String vulnerabilityId);

    long countByVulnerabilityIdAndStatusIn(String vulnerabilityId, Collection<FindingStatus> statuses);

    @Modifying
    @Query("delete from Finding f where f.agent.id = :agentId")
    int deleteByAgentId(@Param("agentId") Long agentId);
}
