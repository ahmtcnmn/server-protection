package com.ahmtcnmn.manager.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.ahmtcnmn.manager.model.VirtualPatch;
import com.ahmtcnmn.manager.model.VirtualPatchStatus;

public interface VirtualPatchRepository extends JpaRepository<VirtualPatch, Long> {

    @EntityGraph(attributePaths = "vulnerability")
    List<VirtualPatch> findAllByOrderByIdDesc();

    @EntityGraph(attributePaths = "vulnerability")
    List<VirtualPatch> findByStatusIn(Collection<VirtualPatchStatus> statuses);

    @EntityGraph(attributePaths = "vulnerability")
    Optional<VirtualPatch> findWithVulnerabilityById(Long id);

    boolean existsByVulnerabilityIdAndStatusNotIn(String vulnerabilityId, Collection<VirtualPatchStatus> statuses);

    boolean existsByRuleNameAndIdNotAndStatusNotIn(String ruleName, Long id, Collection<VirtualPatchStatus> statuses);
}
