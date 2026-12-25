package com.ahmtcnmn.manager.repository;

import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ahmtcnmn.manager.model.Alert;

public interface AlertRepository extends JpaRepository<Alert, Long> {

    /** Simülasyon sekmesi (Madde 8): senaryo başına simüle alert sayısı, farklı IP, son zaman. */
    interface SimulatedScenarioRow {
        String getScenario();
        long getAlerts();
        long getIps();
        Instant getLastAt();
    }

    /** Senaryo başına sayı. */
    interface ScenarioCount {
        String getScenario();
        long getCount();
    }

    @Query("""
        select a.scenario as scenario, count(a) as alerts, count(distinct a.sourceIp) as ips, max(a.stoppedAt) as lastAt
        from Alert a
        where a.simulated = true and a.stoppedAt >= :since
        group by a.scenario
        """)
    List<SimulatedScenarioRow> simulatedSummary(@Param("since") Instant since);

    // Kararı olmayan simüle alert = allowlist yüzünden ban verilmedi
    @Query("""
        select a.scenario as scenario, count(a) as count
        from Alert a
        where a.simulated = true and a.stoppedAt >= :since
          and not exists (select d.id from Decision d where d.alert = a)
        group by a.scenario
        """)
    List<ScenarioCount> simulatedWithoutDecision(@Param("since") Instant since);
}
