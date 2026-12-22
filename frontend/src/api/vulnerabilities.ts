import { apiClient } from './client';
import type { Finding, FindingPriority, FindingStatus, Page, VulnerabilitySummary } from '../types';

export interface ListFindingsParams {
  agentId?: number;
  status?: FindingStatus;
  priority?: FindingPriority;
  q?: string;
  page?: number;
  size?: number;
}

export function listFindings(params: ListFindingsParams) {
  return apiClient.get<Page<Finding>>('/vulnerabilities/findings', { params }).then((r) => r.data);
}

export function getVulnerabilitySummary() {
  return apiClient.get<VulnerabilitySummary>('/vulnerabilities/summary').then((r) => r.data);
}

/** Yalnız OPEN ↔ ACCEPTED_RISK; FIXED ve VIRTUALLY_PATCHED sistemce verilir. */
export function setFindingStatus(id: number, status: 'OPEN' | 'ACCEPTED_RISK') {
  return apiClient.patch<Finding>(`/vulnerabilities/findings/${id}`, { status }).then((r) => r.data);
}

/** Kaynakları yeniler ve envanterleri yeniden eşleştirir; arka planda çalışır, birkaç dakika sürebilir. */
export function startVulnerabilitySync() {
  return apiClient.post<{ started: boolean }>('/vulnerabilities/sync').then((r) => r.data);
}

/** CSV'yi JWT ile indirir (düz bağlantı Authorization başlığı taşımaz) ve tarayıcıya kaydettirir. */
export async function downloadFindingsCsv(params: { agentId?: number; status?: FindingStatus }) {
  const r = await apiClient.get<Blob>('/vulnerabilities/findings/export', { params, responseType: 'blob' });
  const url = URL.createObjectURL(r.data);
  const a = document.createElement('a');
  a.href = url;
  a.download = `zafiyetler-${new Date().toISOString().slice(0, 10)}.csv`;
  a.click();
  URL.revokeObjectURL(url);
}
