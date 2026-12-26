import { apiClient } from './client';
import type { LoginSite } from '../types';

const BASE = '/login-protection';

export function getLoginSettings() {
  return apiClient.get<{ maxAttempts: number }>(`${BASE}/settings`).then((r) => r.data);
}

export function updateLoginSettings(maxAttempts: number) {
  return apiClient.put<{ maxAttempts: number }>(`${BASE}/settings`, { maxAttempts }).then((r) => r.data);
}

export function listLoginSites() {
  return apiClient.get<LoginSite[]>(`${BASE}/sites`).then((r) => r.data);
}

export interface LoginSiteRequest {
  agentId: number;
  serverName: string;
  enabled: boolean;
  wordpressTemplate: boolean;
  extraPaths: string[];
  rememberDays: number;
}

export function createLoginSite(body: LoginSiteRequest) {
  return apiClient.post<LoginSite>(`${BASE}/sites`, body).then((r) => r.data);
}

export function updateLoginSite(id: number, body: LoginSiteRequest) {
  return apiClient.put<LoginSite>(`${BASE}/sites/${id}`, body).then((r) => r.data);
}

export function deleteLoginSite(id: number) {
  return apiClient.delete(`${BASE}/sites/${id}`);
}

// Parola yalnız bu istekte gider; Manager hash'ler, bir daha hiçbir yerde görünmez
export function addLoginUser(siteId: number, username: string, password: string) {
  return apiClient.post<LoginSite>(`${BASE}/sites/${siteId}/users`, { username, password }).then((r) => r.data);
}

export function changeLoginPassword(siteId: number, userId: number, password: string) {
  return apiClient.put<LoginSite>(`${BASE}/sites/${siteId}/users/${userId}/password`, { password }).then((r) => r.data);
}

export function deleteLoginUser(siteId: number, userId: number) {
  return apiClient.delete<LoginSite>(`${BASE}/sites/${siteId}/users/${userId}`).then((r) => r.data);
}

export function addLoginFixedIp(siteId: number, value: string, reason?: string) {
  return apiClient.post<LoginSite>(`${BASE}/sites/${siteId}/fixed-ips`, { value, reason }).then((r) => r.data);
}

export function deleteLoginFixedIp(siteId: number, fixedIpId: number) {
  return apiClient.delete<LoginSite>(`${BASE}/sites/${siteId}/fixed-ips/${fixedIpId}`).then((r) => r.data);
}
