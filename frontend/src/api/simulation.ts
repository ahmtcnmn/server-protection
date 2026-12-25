import { apiClient } from './client';
import type { SimulationSummary } from '../types';

/** Simülasyon sekmesi (Madde 8): son `days` günde kural bazında simüle alert ve kararlar. */
export function getSimulationSummary(days: number) {
  return apiClient.get<SimulationSummary>('/simulation', { params: { days } }).then((r) => r.data);
}
