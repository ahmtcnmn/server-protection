package com.ahmtcnmn.manager.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ahmtcnmn.manager.model.SoftwareItem;

public interface SoftwareItemRepository extends JpaRepository<SoftwareItem, Long> {

    List<SoftwareItem> findBySnapshotIdOrderByEcosystemAscNameAsc(Long snapshotId);

    @Modifying
    @Query("delete from SoftwareItem s where s.snapshot.id in :ids")
    int deleteBySnapshotIds(@Param("ids") Collection<Long> ids);
}
