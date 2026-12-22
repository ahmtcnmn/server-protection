import { apiClient } from './client';
import type { RulesStatus } from '../types';

export function getRulesStatus() {
  return apiClient.get<RulesStatus>('/rules').then((r) => r.data);
}

/** rules/ klasörünü hemen yeniden yükler; hatalı kural varsa Manager çalışan seti korur ve hatayı döner. */
export function reloadRules() {
  return apiClient.post<RulesStatus>('/rules/reload').then((r) => r.data);
}
