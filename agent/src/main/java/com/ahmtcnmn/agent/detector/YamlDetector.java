package com.ahmtcnmn.agent.detector;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.ahmtcnmn.agent.detector.Interface.Detector;
import com.ahmtcnmn.agent.inventory.InventoryService;
import com.ahmtcnmn.agent.service.RuleService;
import com.ahmtcnmn.engine.CompiledDetector;
import com.ahmtcnmn.engine.Detection;
import com.ahmtcnmn.engine.ParsedLine;
import com.ahmtcnmn.engine.RuleSet;

import lombok.RequiredArgsConstructor;

/**
 * rules/detectors ve rules/virtual-patches kurallarını çalıştırır: satırın parser'ına bağlı her kural ayrı ayrı denenir.
 * appliesTo yazılmış kural (sanal yama) yalnız envanterde hedeflenen yazılım varsa çalışır.
 */
@Component
@RequiredArgsConstructor
public class YamlDetector implements Detector {

    private final RuleService ruleService;
    private final InventoryService inventoryService;

    @Override
    public List<Detection> detect(ParsedLine line) {
        List<Detection> result = new ArrayList<>();
        RuleSet rules = ruleService.rules();
        for (CompiledDetector d : rules.detectors()) {
            if (d.appliesTo(line.parser()) && inventoryService.isActive(rules, d)) {
                d.detect(line).ifPresent(result::add);
            }
        }
        return result;
    }
}
