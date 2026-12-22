import { apiClient } from './client';
import type { InventoryResponse } from '../types';

/** Agent'ın son envanteri ve önceki snapshot'a göre değişiklikler. */
export function getInventory(agentId: number) {
  return apiClient.get<InventoryResponse>('/inventory', { params: { agentId } }).then((r) => r.data);
}
