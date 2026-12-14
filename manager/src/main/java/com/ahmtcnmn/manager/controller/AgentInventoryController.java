package com.ahmtcnmn.manager.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ahmtcnmn.engine.inventory.Inventory;
import com.ahmtcnmn.manager.common.RestBaseController;
import com.ahmtcnmn.manager.common.exception.MessageType;
import com.ahmtcnmn.manager.common.exceptionController.RootEntity;
import com.ahmtcnmn.manager.common.exceptionController.UnauthorizedException;
import com.ahmtcnmn.manager.model.Agent;
import com.ahmtcnmn.manager.service.Inventory.InventoryService;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/** Agent: yazılım envanterini gönderir (X-API-KEY). Heartbeat'te hash farkı görülünce ya da envanter değişince çağrılır. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/agent/inventory")
public class AgentInventoryController extends RestBaseController {

    private final InventoryService inventoryService;

    @PostMapping
    public RootEntity<String> receive(@RequestBody Inventory inventory, HttpServletRequest request) {
        Agent agent = (Agent) request.getAttribute("authenticatedAgent");
        if (agent == null) {
            throw new UnauthorizedException(MessageType.INVALID_API_KEY, "Agent doğrulanamadı");
        }
        return ok(inventoryService.receive(agent, inventory));
    }
}
