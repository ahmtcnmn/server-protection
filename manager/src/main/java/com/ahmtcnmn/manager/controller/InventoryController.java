package com.ahmtcnmn.manager.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ahmtcnmn.manager.dto.Inventory.DtoInventoryResponse;
import com.ahmtcnmn.manager.service.Inventory.InventoryService;

import lombok.RequiredArgsConstructor;

/** Panel (JWT): bir Agent'ın son yazılım envanteri ve önceki envantere göre değişiklikler. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/inventory")
public class InventoryController {

    private final InventoryService inventoryService;

    @GetMapping
    public DtoInventoryResponse latest(@RequestParam Long agentId) {
        return inventoryService.latest(agentId);
    }
}
