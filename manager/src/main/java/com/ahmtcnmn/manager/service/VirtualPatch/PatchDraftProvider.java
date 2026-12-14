package com.ahmtcnmn.manager.service.VirtualPatch;

/**
 * Sanal yama taslağı üreticisi (Madde 17.6). İki yol aynı talep paketini kullanır:
 * - Elle (test dönemi): panel talep paketini gösterir, kullanıcı kendi asistanına verir, YAML'ı ve testleri panele yapıştırır
 *   (PUT /api/virtual-patches/{id}/draft, createdBy AI_MANUAL ya da MANUAL).
 * - API (son sürüm): bu arayüzün uygulaması paketi bir LLM'e gönderir (POST /api/virtual-patches/{id}/draft/generate, AI_API).
 */
public interface PatchDraftProvider {

    record Draft(String yaml, String testsYaml) {}

    String name();

    /** Yapılandırılmış mı (ör. API anahtarı var mı). */
    boolean available();

    Draft draft(String requestPackage);
}
