import { apiClient } from './client';
import type { VirtualPatch } from '../types';

export function listVirtualPatches() {
  return apiClient.get<VirtualPatch[]>('/virtual-patches').then((r) => r.data);
}

export function getVirtualPatchCapabilities() {
  return apiClient.get<{ apiDraft: boolean }>('/virtual-patches/capabilities').then((r) => r.data);
}

/** Bir zafiyet için süreç başlatır (REQUESTED). Aynı zafiyette açık süreç varsa 409/400 döner. */
export function requestVirtualPatch(vulnerabilityId: string) {
  return apiClient.post<VirtualPatch>('/virtual-patches', { vulnerabilityId }).then((r) => r.data);
}

/** Asistana verilecek talep paketi (Markdown; sunucu adı, IP ve yol içermez). */
export function getRequestPackage(id: number) {
  return apiClient
    .get<string>(`/virtual-patches/${id}/request-package`, { responseType: 'text', transformResponse: (d) => d })
    .then((r) => r.data);
}

/** Taslağı kaydeder ve test kapısını çalıştırır: geçerse TESTED, geçmezse DRAFT. */
export function submitDraft(id: number, yaml: string, testsYaml: string, createdBy: 'MANUAL' | 'AI_MANUAL') {
  return apiClient.put<VirtualPatch>(`/virtual-patches/${id}/draft`, { yaml, testsYaml, createdBy }).then((r) => r.data);
}

export function generateDraft(id: number) {
  return apiClient.post<VirtualPatch>(`/virtual-patches/${id}/draft/generate`).then((r) => r.data);
}

export function approveVirtualPatch(id: number) {
  return apiClient.post<VirtualPatch>(`/virtual-patches/${id}/approve`).then((r) => r.data);
}

export function enforceVirtualPatch(id: number) {
  return apiClient.post<VirtualPatch>(`/virtual-patches/${id}/enforce`).then((r) => r.data);
}

export function rejectVirtualPatch(id: number, reason: string) {
  return apiClient.post<VirtualPatch>(`/virtual-patches/${id}/reject`, { reason }).then((r) => r.data);
}

export function retireVirtualPatch(id: number) {
  return apiClient.post<VirtualPatch>(`/virtual-patches/${id}/retire`).then((r) => r.data);
}
