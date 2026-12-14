package com.ahmtcnmn.manager.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.ahmtcnmn.manager.model.InventorySnapshot;

public interface InventorySnapshotRepository extends JpaRepository<InventorySnapshot, Long> {

    /** En yeniden eskiye. */
    List<InventorySnapshot> findByAgentIdOrderByReceivedAtDescIdDesc(Long agentId);

    @EntityGraph(attributePaths = "agent")
    Optional<InventorySnapshot> findFirstByAgentIdOrderByReceivedAtDescIdDesc(Long agentId);

    @EntityGraph(attributePaths = "agent")
    List<InventorySnapshot> findByMatchedAtIsNull();

    @Query("select distinct s.agent.id from InventorySnapshot s")
    List<Long> findAgentIds();
}
