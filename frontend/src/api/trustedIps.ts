import { apiClient } from './client';
import type { TrustedIp } from '../types';

export function listTrustedIps() {
  return apiClient.get<TrustedIp[]>('/trusted-ips').then((r) => r.data);
}

export interface CreateTrustedIpRequest {
  ip: string;
  // 1–168; boş → 24 saat
  durationHours?: number;
  reason?: string;
}

export function createTrustedIp(body: CreateTrustedIpRequest) {
  return apiClient.post<TrustedIp>('/trusted-ips', body).then((r) => r.data);
}

export function deleteTrustedIp(id: number) {
  return apiClient.delete(`/trusted-ips/${id}`);
}
