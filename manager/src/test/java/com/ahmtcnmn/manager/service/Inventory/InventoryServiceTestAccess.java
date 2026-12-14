package com.ahmtcnmn.manager.service.Inventory;

import java.time.Instant;
import java.util.List;

import com.ahmtcnmn.manager.dto.Inventory.DtoInventoryResponse;

/** Testlerin paket içi yardımcılara erişimi. */
public final class InventoryServiceTestAccess {

    private InventoryServiceTestAccess() {}

    public static DtoInventoryResponse.Changes diff(List<DtoInventoryResponse.Item> before, List<DtoInventoryResponse.Item> after, Instant at) {
        return InventoryService.diff(before, after, at);
    }
}
