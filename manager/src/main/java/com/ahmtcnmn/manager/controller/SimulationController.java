package com.ahmtcnmn.manager.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ahmtcnmn.manager.dto.Simulation.DtoSimulationSummary;
import com.ahmtcnmn.manager.service.Simulation.SimulationService;

import lombok.RequiredArgsConstructor;

/** Panel (JWT): Simülasyon sekmesi (Madde 8). Simüle kararların listesi /api/decisions?simulated=true. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/simulation")
public class SimulationController {

    private final SimulationService simulationService;

    @GetMapping
    public DtoSimulationSummary summary(@RequestParam(defaultValue = "7") int days) {
        return simulationService.summary(days);
    }
}
