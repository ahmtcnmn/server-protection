package com.ahmtcnmn.manager.service.Simulation;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ahmtcnmn.engine.CompiledDetector;
import com.ahmtcnmn.engine.spec.ActionSpec;
import com.ahmtcnmn.manager.dto.Simulation.DtoSimulationSummary;
import com.ahmtcnmn.manager.repository.AlertRepository;
import com.ahmtcnmn.manager.service.Rules.RuleService;

import lombok.RequiredArgsConstructor;

/** Simülasyon sekmesi (Madde 8): simüle alert ve kararların kural bazında özeti. */
@Service
@RequiredArgsConstructor
public class SimulationService {

    private static final String PREFIX = "rule:";

    private final AlertRepository alertRepository;
    private final RuleService ruleService;

    @Value("${security.simulation-global:false}")
    private boolean simulationGlobal;

    @Transactional(readOnly = true)
    public DtoSimulationSummary summary(int days) {
        int d = Math.max(1, Math.min(days, 90));
        Instant since = Instant.now().minus(Duration.ofDays(d));

        // Kural setindeki modlar; simulate modundaki kurallar hiç alert üretmemiş olsa da listede görünür
        Map<String, String> modes = new HashMap<>();
        List<String> order = new ArrayList<>();
        RuleService.Loaded loaded = ruleService.current();
        if (loaded != null) {
            for (CompiledDetector det : loaded.rules().detectors()) {
                ActionSpec.Mode mode = det.spec().action().mode();
                modes.put(det.name(), mode.yamlName());
                if (mode == ActionSpec.Mode.SIMULATE) order.add(det.name());
            }
        }

        Map<String, Long> allowlisted = new HashMap<>();
        alertRepository.simulatedWithoutDecision(since).forEach(r -> allowlisted.put(strip(r.getScenario()), r.getCount()));

        Map<String, DtoSimulationSummary.Rule> rows = new LinkedHashMap<>();
        for (String name : order) {
            rows.put(name, new DtoSimulationSummary.Rule(name, modes.get(name), 0, 0, 0, 0, null));
        }
        for (AlertRepository.SimulatedScenarioRow r : alertRepository.simulatedSummary(since)) {
            String name = strip(r.getScenario());
            long allow = allowlisted.getOrDefault(name, 0L);
            rows.put(name, new DtoSimulationSummary.Rule(name, modes.get(name), r.getAlerts(), r.getAlerts() - allow,
                    allow, r.getIps(), r.getLastAt()));
        }
        List<DtoSimulationSummary.Rule> list = new ArrayList<>(rows.values());
        list.sort(Comparator.comparingLong(DtoSimulationSummary.Rule::alerts).reversed()
                .thenComparing(DtoSimulationSummary.Rule::rule));
        return new DtoSimulationSummary(simulationGlobal, d, list);
    }

    private static String strip(String scenario) {
        return scenario != null && scenario.startsWith(PREFIX) ? scenario.substring(PREFIX.length()) : scenario;
    }
}
